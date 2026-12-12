package uk.co.jwgardenservices.crm.voice

import android.content.Context
import io.github.jan.supabase.auth.auth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import uk.co.jwgardenservices.crm.core.AppConfig
import uk.co.jwgardenservices.crm.data.remote.SupabaseProvider
import uk.co.jwgardenservices.crm.data.repository.ServiceLocator
import java.util.concurrent.TimeUnit

@Serializable
data class ChatContact(
    val name: String = "",
    val email: String? = null,
    val phone: String? = null,
    /** What they wrote, shown above the drafted reply. */
    val message: String = "",
)

/**
 * Something Secretary prepared in the chat, shown as a card under its message.
 * One shape for every kind so it round-trips through JSON; [type] says which
 * fields matter.
 */
@Serializable
data class ChatAction(
    val type: String,
    // enquiry_reply
    val draft: EnquiryDraft? = null,
    val contact: ChatContact? = null,
    // quote_nudge
    val quoteId: String? = null,
    val number: String? = null,
    val name: String? = null,
    val email: String? = null,
    val subject: String? = null,
    // quote_nudge and text_back
    val phone: String? = null,
    val body: String? = null,
    // text_back
    val callKey: String? = null,
    val who: String? = null,
    // email_reply (an Outlook email)
    val emailId: String? = null,
    val original: String? = null,
    // social_posts
    val platform: String? = null,
    val posts: List<SocialPost> = emptyList(),
    // open
    val screen: String? = null,
    val label: String? = null,
    /** Set on the phone once the owner has sent or used it. */
    val done: Boolean = false,
)

@Serializable
data class ChatMessage(
    val role: String,
    val content: String,
    val actions: List<ChatAction> = emptyList(),
    val at: Long = System.currentTimeMillis(),
) {
    val fromUser: Boolean get() = role == "user"
}

/**
 * The chat behind the floating button.
 *
 * Each turn goes to the `secretary-chat` Edge Function with the conversation
 * and what only the phone knows (missed calls, the text-back wording). Drafts
 * in the answer are filed straight into the Inbox and Social stores, and
 * sending a card records it in the Chase list, so the chat and the Secretary
 * page always show the same state. The conversation is saved with the other
 * drafts so it carries on after the app is closed.
 */
object SecretaryChat {

    private const val KEEP = 40

    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .callTimeout(95, TimeUnit.SECONDS)
        .build()

    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    @Serializable
    private data class Turn(val role: String, val content: String)

    @Serializable
    private data class DeviceCall(
        val key: String,
        val who: String,
        val number: String,
        val minutesAgo: Long,
        val count: Int,
        val isClient: Boolean,
    )

    @Serializable
    private data class Device(val missedCalls: List<DeviceCall>, val textBackTemplate: String)

    @Serializable
    private data class ChatRequest(val messages: List<Turn>, val device: Device)

    @Serializable
    private data class ChatResponse(val reply: String = "", val actions: List<ChatAction> = emptyList())

    @Serializable
    private data class ErrorBody(val error: String? = null)

    internal fun restore(messages: List<ChatMessage>) {
        if (_messages.value.isEmpty()) _messages.value = messages.takeLast(KEEP)
    }

    internal fun clearMemory() {
        _messages.value = emptyList()
    }

    fun clear() {
        _messages.value = emptyList()
        SecretaryStore.saveChat(emptyList())
    }

    /** Send one message and wait for Secretary's answer. Errors become a reply bubble. */
    suspend fun send(context: Context, text: String, businessName: String?) {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || _busy.value) return
        _messages.update { (it + ChatMessage("user", trimmed)).takeLast(KEEP) }
        _busy.value = true
        val answer = runCatching { ask(context, businessName) }
        _busy.value = false
        val reply = answer.getOrElse { failure ->
            val message = if (failure is java.io.IOException) {
                "I couldn't reach the internet just now. Try again when you have signal."
            } else {
                failure.message ?: "Something went wrong. Try again."
            }
            ChatResponse(reply = message)
        }
        file(reply.actions)
        _messages.update { (it + ChatMessage("assistant", reply.reply, reply.actions)).takeLast(KEEP) }
        SecretaryStore.saveChat(_messages.value)
    }

    /** Mark a card as used, so it shows as done in the chat and is not offered again. */
    fun markDone(message: ChatMessage, actionIndex: Int) {
        _messages.update { list ->
            list.map { candidate ->
                if (candidate.at != message.at || candidate.role != message.role) return@map candidate
                candidate.copy(
                    actions = candidate.actions.mapIndexed { index, action ->
                        if (index == actionIndex) action.copy(done = true) else action
                    },
                )
            }
        }
        SecretaryStore.saveChat(_messages.value)
    }

    /** Drafts land in the same places the Secretary page reads from. */
    private fun file(actions: List<ChatAction>) {
        actions.forEach { action ->
            when (action.type) {
                "enquiry_reply" -> action.draft?.let { InboxDrafts.put(it) }
                "social_posts" -> SocialPlatform.entries.firstOrNull { it.id == action.platform }?.let { platform ->
                    if (action.posts.isNotEmpty()) SocialDrafts.put(platform, action.posts)
                }
            }
        }
    }

    private suspend fun ask(context: Context, businessName: String?): ChatResponse = withContext(Dispatchers.IO) {
        val token = SupabaseProvider.client.auth.currentSessionOrNull()?.accessToken
            ?: error("Sign in again to chat with Secretary.")
        val payload = ChatRequest(
            messages = _messages.value.takeLast(20).map { Turn(it.role, it.content) },
            device = Device(missedCalls = missedCalls(context), textBackTemplate = MissedCalls.template(context, businessName)),
        )
        val request = Request.Builder()
            .url("${AppConfig.supabaseUrl}/functions/v1/secretary-chat")
            .header("Authorization", "Bearer $token")
            .header("apikey", AppConfig.supabaseKey)
            .post(json.encodeToString(payload).toRequestBody(JSON))
            .build()
        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val reason = runCatching { json.decodeFromString<ErrorBody>(text).error }.getOrNull()
                error(reason ?: "Secretary couldn't answer (HTTP ${response.code}).")
            }
            json.decodeFromString<ChatResponse>(text)
        }
    }

    private suspend fun missedCalls(context: Context): List<DeviceCall> {
        val handled = SecretaryStore.missedCalls.value
        val calls = MissedCalls.recent(context).filter { it.key !in handled }
        if (calls.isEmpty()) return emptyList()
        val clients = withTimeoutOrNull(2_000) {
            runCatching { ServiceLocator.crmRepository.observeClients().first() }.getOrNull()
        }.orEmpty()
        val now = System.currentTimeMillis()
        return calls.take(15).map { call ->
            val match = MissedCalls.clientFor(call.number, clients)
            DeviceCall(
                key = call.key,
                who = match?.name ?: "Unknown caller",
                number = call.number,
                minutesAgo = (now - call.at) / 60_000,
                count = call.count,
                isClient = match != null,
            )
        }
    }

    private val JSON = "application/json; charset=utf-8".toMediaType()
}

package uk.co.jwgardenservices.crm.voice

import uk.co.jwgardenservices.crm.ui.common.serverProblem
import io.github.jan.supabase.auth.auth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import uk.co.jwgardenservices.crm.core.AppConfig
import uk.co.jwgardenservices.crm.data.remote.SupabaseProvider
import java.util.concurrent.TimeUnit

/** One email as Secretary has it: who, what, and where it has been filed. */
@Serializable
data class MailMessage(
    val id: String,
    @SerialName("web_link") val webLink: String? = null,
    @SerialName("received_at") val receivedAt: String,
    @SerialName("from_name") val fromName: String? = null,
    @SerialName("from_email") val fromEmail: String? = null,
    val subject: String? = null,
    val preview: String? = null,
    @SerialName("body_text") val bodyText: String? = null,
    @SerialName("is_read") val isRead: Boolean = false,
    val category: String? = null,
    val urgency: String? = null,
    @SerialName("needs_reply") val needsReply: Boolean = false,
    val summary: String? = null,
    @SerialName("client_id") val clientId: String? = null,
    @SerialName("enquiry_id") val enquiryId: String? = null,
    val folder: String = "inbox",
    @SerialName("replied_at") val repliedAt: String? = null,
) {
    val sender: String get() = fromName?.takeIf { it.isNotBlank() } ?: fromEmail ?: "Unknown sender"
    val waitingOnReply: Boolean get() = needsReply && repliedAt == null
    /** Sorted but still sitting in the Inbox. */
    val unsorted: Boolean get() = folder == "inbox" && category != null && category != "other"
}

@Serializable
data class MailFolder(val key: String, val label: String)

@Serializable
data class MailStatus(
    val configured: Boolean = false,
    val connected: Boolean = false,
    val email: String? = null,
    val host: String = "imap.hostinger.com",
    val port: Int = 993,
    val autoSort: Boolean = false,
    val lastSyncedAt: String? = null,
    val lastSyncError: String? = null,
    val folders: List<MailFolder> = emptyList(),
)

@Serializable
data class MailReplyDraft(
    val id: String,
    val to: String = "",
    val from: String = "",
    val subject: String = "",
    val body: String = "",
    val original: String = "",
)

/** The folders Secretary files into. Keys match the server's categories. */
val MAIL_FOLDER_LABELS = linkedMapOf(
    "enquiry" to "Enquiries",
    "customer" to "Customers",
    "supplier" to "Suppliers",
    "invoice" to "Invoices & receipts",
    "admin" to "Admin",
    "newsletter" to "Newsletters",
    "spam" to "Junk",
    "other" to "Inbox",
)

/**
 * The phone's side of Secretary's email inbox (Hostinger, over IMAP). Every
 * call goes to the `mailbox` Edge Function, which holds the encrypted mailbox
 * password; the phone never keeps it. Messages are kept here for the screen and the chat to share.
 */
object Mailbox {

    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .callTimeout(125, TimeUnit.SECONDS)
        .build()

    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    private val _status = MutableStateFlow<MailStatus?>(null)
    val status: StateFlow<MailStatus?> = _status.asStateFlow()

    private val _messages = MutableStateFlow<List<MailMessage>>(emptyList())
    val messages: StateFlow<List<MailMessage>> = _messages.asStateFlow()

    private val _syncing = MutableStateFlow(false)
    val syncing: StateFlow<Boolean> = _syncing.asStateFlow()

    @Serializable
    private data class ListResponse(val messages: List<MailMessage> = emptyList())

    @Serializable
    private data class SyncResponse(val fetched: Int = 0, val added: Int = 0, val moved: Int = 0)

    @Serializable
    private data class SortResponse(val moved: Int = 0, val failed: Int = 0)

    @Serializable
    private data class DraftSaved(val webLink: String? = null)

    @Serializable
    private data class EnquiryAdded(val enquiryId: String? = null)

    @Serializable
    private data class ErrorBody(val error: String? = null)

    private suspend fun <T> call(action: String, extra: JsonObject, serializer: KSerializer<T>): T =
        withContext(Dispatchers.IO) {
            val token = SupabaseProvider.client.auth.currentSessionOrNull()?.accessToken
                ?: error("Sign in again to use the inbox.")
            val payload = buildJsonObject {
                put("action", action)
                extra.forEach { (key, value) -> put(key, value) }
            }
            val request = Request.Builder()
                .url("${AppConfig.supabaseUrl}/functions/v1/mailbox")
                .header("Authorization", "Bearer $token")
                .header("apikey", AppConfig.supabaseKey)
                .post(payload.toString().toRequestBody(JSON))
                .build()
            try {
                client.newCall(request).execute().use { response ->
                    val text = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        val reason = runCatching { json.decodeFromString<ErrorBody>(text).error }.getOrNull()
                        error(reason ?: serverProblem(response.code, "Reaching the inbox"))
                    }
                    json.decodeFromString(serializer, text)
                }
            } catch (failure: java.io.IOException) {
                error("No connection — try again when you have signal.")
            }
        }

    private fun args(vararg pairs: Pair<String, Any?>): JsonObject = buildJsonObject {
        pairs.forEach { (key, value) ->
            when (value) {
                null -> Unit
                is Boolean -> put(key, JsonPrimitive(value))
                is Number -> put(key, JsonPrimitive(value))
                else -> put(key, JsonPrimitive(value.toString()))
            }
        }
    }

    suspend fun refreshStatus(): Result<MailStatus> = runCatching {
        call("status", args(), MailStatus.serializer()).also { _status.value = it }
    }

    /**
     * Check the mailbox details against the mail server and save them. The
     * password goes to the server once, over HTTPS, and is stored encrypted
     * there; the phone does not keep it.
     */
    suspend fun connect(email: String, password: String, host: String, port: Int): Result<Unit> = runCatching {
        call(
            "connect",
            args("email" to email.trim(), "password" to password, "host" to host.trim(), "port" to port),
            JsonObject.serializer(),
        )
        refreshStatus()
        Unit
    }

    suspend fun disconnect(): Result<Unit> = runCatching {
        call("disconnect", args(), JsonObject.serializer())
        _messages.value = emptyList()
        refreshStatus()
        Unit
    }

    suspend fun setAutoSort(on: Boolean): Result<Unit> = runCatching {
        call("settings", args("autoSort" to on), JsonObject.serializer())
        _status.update { it?.copy(autoSort = on) }
        Unit
    }

    suspend fun loadMessages(): Result<List<MailMessage>> = runCatching {
        call("list", args("limit" to 120), ListResponse.serializer()).messages.also { _messages.value = it }
    }

    /** Fetch new mail from the mailbox, then reload the list. */
    suspend fun sync(): Result<String> = runCatching {
        _syncing.value = true
        try {
            val result = call("sync", args(), SyncResponse.serializer())
            loadMessages()
            refreshStatus()
            when {
                result.added == 0 -> "No new email."
                result.moved > 0 -> "${result.added} new, ${result.moved} filed into folders."
                else -> "${result.added} new email${if (result.added == 1) "" else "s"}."
            }
        } finally {
            _syncing.value = false
        }
    }

    suspend fun move(id: String, category: String): Result<Unit> = runCatching {
        call("move", args("id" to id, "category" to category), JsonObject.serializer())
        val folder = if (category == "other") "inbox" else category
        _messages.update { list -> list.map { if (it.id == id) it.copy(folder = folder, category = category) else it } }
        Unit
    }

    suspend fun sortAll(): Result<String> = runCatching {
        val result = call("sort_all", args(), SortResponse.serializer())
        loadMessages()
        buildString {
            append("Filed ${result.moved} email${if (result.moved == 1) "" else "s"}.")
            if (result.failed > 0) append(" ${result.failed} couldn't be moved.")
        }
    }

    suspend fun draftReply(id: String, instruction: String = ""): Result<MailReplyDraft> = runCatching {
        call("draft_reply", args("id" to id, "instruction" to instruction.ifBlank { null }), MailReplyDraft.serializer())
    }

    /** Save to the mailbox's Drafts folder, where Outlook shows it ready to send. */
    suspend fun saveDraft(id: String, body: String): Result<String?> = runCatching {
        val saved = call("save_draft", args("id" to id, "body" to body), DraftSaved.serializer())
        _messages.update { list ->
            list.map { if (it.id == id) it.copy(repliedAt = java.time.Instant.now().toString(), needsReply = false) else it }
        }
        saved.webLink
    }

    suspend fun addAsEnquiry(id: String): Result<String> = runCatching {
        val added = call("add_enquiry", args("id" to id), EnquiryAdded.serializer())
        val enquiryId = added.enquiryId ?: error("The enquiry wasn't created.")
        _messages.update { list -> list.map { if (it.id == id) it.copy(enquiryId = enquiryId) else it } }
        enquiryId
    }

    suspend fun markRead(id: String) {
        if (_messages.value.firstOrNull { it.id == id }?.isRead == true) return
        _messages.update { list -> list.map { if (it.id == id) it.copy(isRead = true) else it } }
        runCatching { call("mark_read", args("id" to id), JsonObject.serializer()) }
    }

    fun clear() {
        _messages.value = emptyList()
        _status.value = null
    }

    private val JSON = "application/json; charset=utf-8".toMediaType()
}

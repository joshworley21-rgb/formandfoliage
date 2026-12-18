package uk.co.jwgardenservices.crm.voice

import uk.co.jwgardenservices.crm.ui.common.friendly
import uk.co.jwgardenservices.crm.ui.common.serverProblem
import android.content.Context
import io.github.jan.supabase.auth.auth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import uk.co.jwgardenservices.crm.core.CrashLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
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
import uk.co.jwgardenservices.crm.data.repository.ServiceLocator
import java.time.Instant
import java.util.concurrent.TimeUnit

/** One of the team, or the Team room. Ids match the server's. */
enum class Helper(
    val id: String,
    val title: String,
    val role: String,
    val about: String,
    val suggestions: List<String>,
) {
    Room(
        "room",
        "Team room",
        "Ask anyone",
        "Ask anything — whoever fits answers.",
        listOf("What needs doing today?", "Who owes me money?", "What's on tomorrow?"),
    ),
    Ivy(
        "ivy",
        "Ivy",
        "Office",
        "Email, website enquiries and missed calls.",
        listOf("Any emails I need to answer?", "Reply to the new enquiries", "Which day would the new enquiry fit?", "Any missed calls?"),
    ),
    Rowan(
        "rowan",
        "Rowan",
        "Sales",
        "Quotes gone quiet, rebooking, reviews.",
        listOf("Who should I chase?", "Chances on my open quotes?", "Price a garden clearance", "Who should I rebook?"),
    ),
    Fern(
        "fern",
        "Fern",
        "Social",
        "Posts written from your jobs.",
        listOf("What should I post about?", "Write an Instagram post", "A seasonal campaign idea", "A Google post: now booking"),
    ),
    Basil(
        "basil",
        "Basil",
        "Books",
        "Invoices, money owed, payments and costs.",
        listOf("How's this month looking?", "Who owes me money?", "Which clients earn least per hour?", "Any payments that don't add up?"),
    ),
    Sage(
        "sage",
        "Sage",
        "Rota & jobs",
        "Your round, the rota and logging work.",
        listOf("Plan tomorrow's round", "Will rain affect this week?", "Will tomorrow run over?", "Log 2 hours at …"),
    ),
    /** The floating button's general helper: not one of the team threads. */
    Assistant(
        "assistant",
        "Assistant",
        "Ask me anything",
        "General questions, and anything about the business.",
        listOf("When should I cut a laurel hedge?", "What needs doing today?", "Help me word a price rise"),
    ),
    ;

    companion object {
        fun of(id: String?): Helper = entries.firstOrNull { it.id == id } ?: Room

        /** The threads in the Team tab, in order. */
        val team: List<Helper> get() = entries.filter { it != Assistant }
    }
}

@Serializable
data class ChatContact(
    val name: String = "",
    val email: String? = null,
    val phone: String? = null,
    /** What they wrote, shown above the drafted reply. */
    val message: String = "",
)

/**
 * Something a helper prepared, shown as a card under their message. One shape
 * for every kind so it round-trips through JSON; [type] says which fields
 * matter.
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
    // email_reply
    val emailId: String? = null,
    val original: String? = null,
    // social_posts
    val platform: String? = null,
    val posts: List<SocialPost> = emptyList(),
    // email and enquiry cards (Read / Draft reply)
    val enquiryId: String? = null,
    val preview: String? = null,
    val category: String? = null,
    val urgency: String? = null,
    val received: String? = null,
    // log_work
    val clientId: String? = null,
    val hours: Double? = null,
    val day: String? = null,
    val description: String? = null,
    // open
    val screen: String? = null,
    val label: String? = null,
    /** Set once the owner has sent or used it. */
    val done: Boolean = false,
)

@Serializable
data class TeamMessage(
    val id: String,
    val helper: String,
    val author: String,
    val speaker: String? = null,
    val content: String = "",
    val actions: List<ChatAction> = emptyList(),
    val kind: String = "chat",
    val urgent: Boolean = false,
    @SerialName("read_at") val readAt: String? = null,
    @SerialName("created_at") val createdAt: String,
) {
    val fromOwner: Boolean get() = author == "owner"
    val speakerHelper: Helper get() = Helper.of(speaker ?: helper)
}

@Serializable
data class ThreadSummary(val helper: String, val last: TeamMessage? = null, val unread: Int = 0)

/**
 * The phone's side of the Team tab. Threads live on the server (`team`
 * function) so they follow the owner between phones; this keeps the latest
 * copy for the screens and the background check.
 */
object TeamStore {

    /**
     * The request or its answer was lost on the way. [maybeSent]: it may have
     * reached the server, which may still have done the work; false when the
     * phone never got through at all (no signal, no route).
     */
    private class NoConnection(val maybeSent: Boolean) :
        IllegalStateException("No connection — try again when you have signal.")

    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .callTimeout(125, TimeUnit.SECONDS)
        .build()

    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    private val _threads = MutableStateFlow<List<ThreadSummary>>(emptyList())
    val threads: StateFlow<List<ThreadSummary>> = _threads.asStateFlow()

    private val _messages = MutableStateFlow<Map<String, List<TeamMessage>>>(emptyMap())
    val messages: StateFlow<Map<String, List<TeamMessage>>> = _messages.asStateFlow()

    private val _waiting = MutableStateFlow<List<TeamMessage>>(emptyList())
    val waiting: StateFlow<List<TeamMessage>> = _waiting.asStateFlow()

    private val _busy = MutableStateFlow<Set<String>>(emptySet())
    val busy: StateFlow<Set<String>> = _busy.asStateFlow()

    @Serializable
    private data class Threads(val threads: List<ThreadSummary> = emptyList())

    @Serializable
    private data class Messages(val messages: List<TeamMessage> = emptyList())

    @Serializable
    private data class Sent(
        val sent: TeamMessage? = null,
        val reply: TeamMessage? = null,
        val replies: List<TeamMessage> = emptyList(),
    )

    @Serializable
    data class Voice(val voice: String = "", val isDefault: Boolean = false)

    /** A fact every helper reads before answering ("the Smiths are away in January"). */
    @Serializable
    data class Note(
        val id: String,
        val content: String,
        @SerialName("saved_by") val savedBy: String = "owner",
    )

    @Serializable
    private data class Notes(val notes: List<Note> = emptyList())

    /** A change the Telegram assistant made in the CRM. */
    @Serializable
    data class Activity(
        val id: String,
        val content: String,
        val source: String = "telegram",
        @SerialName("created_at") val createdAt: String,
    )

    @Serializable
    private data class ActivityList(val activity: List<Activity> = emptyList())

    @Serializable
    private data class ErrorBody(val error: String? = null)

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

    private suspend fun <T> call(action: String, extra: JsonObject, serializer: KSerializer<T>): T =
        withContext(Dispatchers.IO) {
            val token = SupabaseProvider.client.auth.currentSessionOrNull()?.accessToken
                ?: error("Sign in again to talk to the team.")
            val payload = buildJsonObject {
                put("action", action)
                extra.forEach { (key, value) -> put(key, value) }
            }
            val request = Request.Builder()
                .url("${AppConfig.supabaseUrl}/functions/v1/team")
                .header("Authorization", "Bearer $token")
                .header("apikey", AppConfig.supabaseKey)
                .post(payload.toString().toRequestBody(JSON))
                .build()
            try {
                client.newCall(request).execute().use { response ->
                    val text = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        val reason = runCatching { json.decodeFromString<ErrorBody>(text).error }.getOrNull()
                        error(reason ?: serverProblem(response.code, "Reaching the team"))
                    }
                    json.decodeFromString(serializer, text)
                }
            } catch (failure: java.io.IOException) {
                throw NoConnection(
                    maybeSent = failure !is java.net.UnknownHostException &&
                        failure !is java.net.ConnectException &&
                        failure !is java.net.NoRouteToHostException,
                )
            }
        }

    /** What only the phone knows: missed calls and the text-back wording. */
    private suspend fun device(context: Context): JsonObject {
        val handled = SecretaryStore.missedCalls.value
        val calls = MissedCalls.recent(context).filter { it.key !in handled }
        val clients = if (calls.isEmpty()) {
            emptyList()
        } else {
            withTimeoutOrNull(2_000) {
                runCatching { ServiceLocator.crmRepository.observeClients().first() }.getOrNull()
            }.orEmpty()
        }
        val now = System.currentTimeMillis()
        val device = Device(
            missedCalls = calls.take(15).map { call ->
                val match = MissedCalls.clientFor(call.number, clients)
                DeviceCall(
                    key = call.key,
                    who = match?.name ?: "Unknown caller (${call.number})",
                    number = call.number,
                    minutesAgo = (now - call.at) / 60_000,
                    count = call.count,
                    isClient = match != null,
                )
            },
            textBackTemplate = MissedCalls.template(context, null),
        )
        return json.encodeToJsonElement(Device.serializer(), device) as JsonObject
    }

    suspend fun loadThreads(): Result<List<ThreadSummary>> = runCatching {
        call("threads", JsonObject(emptyMap()), Threads.serializer()).threads.also { _threads.value = it }
    }

    suspend fun loadThread(helper: Helper): Result<List<TeamMessage>> = runCatching {
        call("messages", buildJsonObject { put("helper", helper.id) }, Messages.serializer()).messages.also { list ->
            _messages.update { it + (helper.id to list) }
        }
    }

    suspend fun loadWaiting(): Result<List<TeamMessage>> = runCatching {
        call("waiting", JsonObject(emptyMap()), Messages.serializer()).messages.also { _waiting.value = it }
    }

    /** Post the owner's message and wait for the reply. Failures become a reply bubble. */
    suspend fun send(context: Context, helper: Helper, text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || helper.id in _busy.value) return
        val pending = TeamMessage(
            id = "pending-${System.nanoTime()}",
            helper = helper.id,
            author = "owner",
            content = trimmed,
            createdAt = Instant.now().toString(),
        )
        _messages.update { it + (helper.id to (it[helper.id].orEmpty() + pending)) }
        _busy.update { it + helper.id }
        val result = runCatching {
            val phone = device(context)
            call(
                "send",
                buildJsonObject {
                    put("helper", helper.id)
                    put("text", trimmed)
                    put("device", phone)
                },
                Sent.serializer(),
            )
        }
        val noConnection = result.exceptionOrNull() as? NoConnection
        if (noConnection?.maybeSent == true && replyArrived(helper, trimmed)) {
            _busy.update { it - helper.id }
            loadThreads()
            return
        }
        // No signal: the phone's own AI answers from the saved data, if it is installed.
        val offline = if (noConnection != null) offlineAnswer(context, helper, trimmed) else null
        _busy.update { it - helper.id }
        _messages.update { all ->
            val list = all[helper.id].orEmpty().filter { it.id != pending.id }
            val added = result.getOrNull()?.let { sent ->
                listOfNotNull(sent.sent) + sent.replies.ifEmpty { listOfNotNull(sent.reply) }
            } ?: if (offline != null) {
                listOf(
                    pending,
                    TeamMessage(
                        id = "offline-${System.nanoTime()}",
                        helper = helper.id,
                        author = "helper",
                        content = "$offline\n\n" + OFFLINE_NOTE,
                        createdAt = Instant.now().toString(),
                    ),
                )
            } else listOf(
                pending,
                TeamMessage(
                    id = "error-${System.nanoTime()}",
                    helper = helper.id,
                    author = "helper",
                    content = result.exceptionOrNull().friendly("Something went wrong. Try again."),
                    createdAt = Instant.now().toString(),
                ),
            )
            all + (helper.id to list + added)
        }
        loadThreads()
    }

    private const val OFFLINE_NOTE =
        "(Answered on your phone with no signal, from what's saved on it. " +
            "The team hasn't seen this: ask again when you're back online for anything that needs doing.)"

    /**
     * The phone's own model answers from the business data saved on the phone.
     * Null when no model is installed, memory is short or it has nothing to say.
     */
    private suspend fun offlineAnswer(context: Context, helper: Helper, question: String): String? {
        if (!LocalLlm.isInstalled(context)) return null
        val facts = runCatching { AssistantContext().snapshot(emptyList(), emptyList()) }
            .onFailure { CrashLog.note(context, "TeamStore", "offline snapshot failed: ${it.message}") }
            .getOrNull() ?: return null
        val rules = "You are ${helper.title}, one of the owner's helpers in a one-person UK " +
            "garden maintenance business. There is no internet right now, so answer only from the " +
            "facts below, in two or three short sentences, in British English. If the facts don't " +
            "cover it, or it needs something done (sending, booking, emailing), say it will have to " +
            "wait until there's signal. Never invent names, amounts or times.\n\nFacts:\n"
        return LocalLlm.generate(
            context,
            systemFor = { model -> rules + facts.take(if (model.leanPrompts) 2_500 else 6_000) },
            question = question,
            maxTokens = 220,
            temperature = 0.2,
            smart = true,
        )
    }

    /**
     * When the connection drops while the team is answering, the server usually
     * finishes anyway and saves the reply. Look for it a few times before
     * calling it a failure; reloading the thread also puts it on screen.
     */
    private suspend fun replyArrived(helper: Helper, text: String): Boolean {
        val since = Instant.now().minusSeconds(180)
        for (wait in listOf(2_000L, 4_000L, 6_000L, 8_000L)) {
            delay(wait)
            val thread = loadThread(helper).getOrNull() ?: continue
            val mine = thread.indexOfLast { message ->
                message.fromOwner && message.content == text &&
                    runCatching { Instant.parse(message.createdAt).isAfter(since) }.getOrDefault(true)
            }
            if (mine >= 0 && thread.drop(mine + 1).any { !it.fromOwner }) return true
        }
        return false
    }

    suspend fun markRead(helper: Helper) {
        runCatching { call("read", buildJsonObject { put("helper", helper.id) }, JsonObject.serializer()) }
        _threads.update { list -> list.map { if (it.helper == helper.id) it.copy(unread = 0) else it } }
        _waiting.update { list -> list.filter { it.helper != helper.id } }
    }

    /** Mark a card used, here and on the server. */
    suspend fun markDone(message: TeamMessage, index: Int) {
        _messages.update { all ->
            val list = all[message.helper] ?: return@update all
            all + (
                message.helper to list.map { m ->
                    if (m.id != message.id) {
                        m
                    } else {
                        m.copy(actions = m.actions.mapIndexed { i, a -> if (i == index) a.copy(done = true) else a })
                    }
                }
                )
        }
        if (!message.id.startsWith("pending") && !message.id.startsWith("error")) {
            runCatching {
                call(
                    "done",
                    buildJsonObject {
                        put("id", message.id)
                        put("index", JsonPrimitive(index))
                    },
                    JsonObject.serializer(),
                )
            }
        }
    }

    /**
     * Let the team do their rounds (fetch email, look for quiet quotes …).
     * Returns what they posted, for the background check's notifications.
     */
    suspend fun check(context: Context): Result<List<TeamMessage>> = runCatching {
        val phone = device(context)
        call("check", buildJsonObject { put("device", phone) }, Messages.serializer()).messages
    }

    /**
     * The owner's voice and rules, which Fern's posts and Ivy's replies follow.
     * isDefault: nothing saved in the app, so the website's writing rules apply.
     */
    /** A general reminder: "charge the batteries". No time means it's just on the list. */
    @Serializable
    data class Reminder(
        val id: String,
        val text: String,
        @SerialName("due_at") val dueAt: String? = null,
        val repeat: String = "none",
        val source: String = "app",
    )

    @Serializable
    private data class ReminderList(val reminders: List<Reminder> = emptyList())

    /**
     * Open reminders, after an optional change: op is "save" (add, or change
     * when id is given), "done" (tick off; a repeating one moves to its next
     * time) or "delete". Soonest first; ones with no time at the end.
     */
    suspend fun reminders(
        op: String? = null,
        id: String? = null,
        text: String? = null,
        dueAt: String? = null,
        repeat: String? = null,
    ): Result<List<Reminder>> = runCatching {
        call(
            "reminders",
            buildJsonObject {
                if (op != null) put("op", op)
                if (id != null) put("id", id)
                if (text != null) put("text", text)
                if (op == "save") put("due_at", dueAt ?: "")
                if (repeat != null) put("repeat", repeat)
            },
            ReminderList.serializer(),
        ).reminders
    }

    /** What the Telegram assistant changed in the last week, newest first. */
    suspend fun loadActivity(): Result<List<Activity>> = runCatching {
        call("activity", JsonObject(emptyMap()), ActivityList.serializer()).activity
    }

    suspend fun loadNotes(): Result<List<Note>> = runCatching {
        call("notes", JsonObject(emptyMap()), Notes.serializer()).notes
    }

    /** Adds a note, or changes the one with [id]. */
    suspend fun saveNote(content: String, id: String? = null): Result<List<Note>> = runCatching {
        call(
            "notes",
            buildJsonObject {
                put("op", "save")
                put("content", content)
                if (id != null) put("id", id)
            },
            Notes.serializer(),
        ).notes
    }

    @Serializable
    private data class Learned(val rule: String = "")

    /**
     * The owner changed a drafted [original] into [edited] before sending it:
     * a lasting preference to offer as a team note, or null. Never saves.
     */
    suspend fun learn(kind: String, original: String, edited: String): String? = runCatching {
        if (original.trim() == edited.trim()) return@runCatching null
        call(
            "learn",
            buildJsonObject {
                put("kind", kind)
                put("original", original.take(4000))
                put("edited", edited.take(4000))
            },
            Learned.serializer(),
        ).rule.trim().ifBlank { null }
    }.getOrNull()

    suspend fun deleteNote(id: String): Result<List<Note>> = runCatching {
        call(
            "notes",
            buildJsonObject {
                put("op", "delete")
                put("id", id)
            },
            Notes.serializer(),
        ).notes
    }

    suspend fun loadVoice(): Result<Voice> = runCatching {
        call("voice", JsonObject(emptyMap()), Voice.serializer())
    }

    /** Save the rules; an empty text goes back to the website's rules. */
    suspend fun saveVoice(text: String): Result<Voice> = runCatching {
        call("voice", buildJsonObject { put("voice", text) }, Voice.serializer())
    }

    fun clear() {
        _threads.value = emptyList()
        _messages.value = emptyMap()
        _waiting.value = emptyList()
    }

    private val JSON = "application/json; charset=utf-8".toMediaType()
}

/**
 * Where to go in the Team tab when something elsewhere asks for it. [openKey]
 * opens one message in Ivy's inbox ("mail-<id>", "web-<id>"); [reply] starts
 * the reply straight away.
 */
data class TeamTarget(
    val helper: Helper,
    val desk: Boolean = false,
    val call: Boolean = false,
    val openKey: String? = null,
    val reply: Boolean = false,
)

object TeamNav {
    val requested = MutableStateFlow<TeamTarget?>(null)

    /** The screens Secretary links used to name, mapped onto the team. */
    fun targetFor(screen: String): TeamTarget? = when {
        screen == "talk" -> TeamTarget(Helper.Sage, call = true)
        screen == "inbox" -> TeamTarget(Helper.Ivy, desk = true)
        screen == "chase" -> TeamTarget(Helper.Rowan, desk = true)
        screen == "social" -> TeamTarget(Helper.Fern, desk = true)
        screen == "team" -> TeamTarget(Helper.Room)
        screen.startsWith("team:") -> TeamTarget(Helper.of(screen.removePrefix("team:")))
        // "mail:<id>", "mail:<id>:reply", "enquiry:<id>", "enquiry:<id>:reply"
        screen.startsWith("mail:") || screen.startsWith("enquiry:") -> {
            val parts = screen.split(":")
            val prefix = if (parts[0] == "mail") "mail" else "web"
            TeamTarget(Helper.Ivy, desk = true, openKey = "$prefix-${parts.getOrNull(1).orEmpty()}", reply = parts.getOrNull(2) == "reply")
        }
        else -> null
    }
}

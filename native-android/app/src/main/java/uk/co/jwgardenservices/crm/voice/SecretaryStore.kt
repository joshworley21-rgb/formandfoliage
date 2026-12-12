package uk.co.jwgardenservices.crm.voice

import android.util.Log
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import uk.co.jwgardenservices.crm.data.remote.SupabaseProvider
import java.time.Instant

/** A quote Secretary has chased, or been told to leave for now. */
@Serializable
data class QuoteFollowup(
    val lastAt: String,
    val count: Int = 1,
    val action: String = "nudged",
)

/** A missed call that has been texted back or waved away. */
@Serializable
data class MissedCallNote(
    val handledAt: String,
    val action: String = "texted",
)

/**
 * Secretary's working, saved to `secretary_drafts` so it outlives the app.
 *
 * Everything here is best-effort: if the table is missing (migration not yet
 * applied) or the phone is offline, Secretary still works for the session and
 * simply forgets on restart, exactly as before. Writes go straight to
 * Supabase rather than through the offline outbox because every one of these
 * was produced online in the first place.
 */
object SecretaryStore {

    private const val TAG = "SecretaryStore"
    private const val TABLE = "secretary_drafts"

    const val KIND_ENQUIRY = "enquiry_reply"
    const val KIND_SOCIAL = "social_batch"
    const val KIND_QUOTE = "quote_followup"
    const val KIND_CALL = "missed_call"
    const val KIND_CHAT = "chat"

    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val loadLock = Mutex()
    private val pending = mutableMapOf<String, Job>()

    @Volatile
    private var loadedFor: String? = null

    private val _quoteFollowups = MutableStateFlow<Map<String, QuoteFollowup>>(emptyMap())
    val quoteFollowups: StateFlow<Map<String, QuoteFollowup>> = _quoteFollowups.asStateFlow()

    private val _missedCalls = MutableStateFlow<Map<String, MissedCallNote>>(emptyMap())
    val missedCalls: StateFlow<Map<String, MissedCallNote>> = _missedCalls.asStateFlow()

    @Serializable
    private data class Row(
        val kind: String,
        @SerialName("ref_id") val refId: String,
        val payload: JsonObject = JsonObject(emptyMap()),
    )

    @Serializable
    private data class SocialBatch(val posts: List<SocialPost> = emptyList())

    @Serializable
    private data class ChatLog(val messages: List<ChatMessage> = emptyList())

    private fun userId(): String? = SupabaseProvider.client.auth.currentUserOrNull()?.id

    /** Read everything once per signed-in user. Safe to call from every screen. */
    suspend fun load() = loadLock.withLock {
        val uid = userId() ?: return@withLock
        if (loadedFor == uid) return@withLock
        val rows = runCatching {
            SupabaseProvider.client.from(TABLE).select().decodeList<Row>()
        }.getOrElse {
            Log.w(TAG, "could not load Secretary's drafts: ${it.message}")
            return@withLock
        }
        loadedFor = uid
        val quotes = mutableMapOf<String, QuoteFollowup>()
        val calls = mutableMapOf<String, MissedCallNote>()
        for (row in rows) {
            runCatching {
                when (row.kind) {
                    KIND_ENQUIRY -> InboxDrafts.restore(
                        json.decodeFromJsonElement(EnquiryDraft.serializer(), row.payload),
                    )
                    KIND_SOCIAL -> SocialPlatform.entries.firstOrNull { it.id == row.refId }?.let { platform ->
                        SocialDrafts.restore(
                            platform,
                            json.decodeFromJsonElement(SocialBatch.serializer(), row.payload).posts,
                        )
                    }
                    KIND_QUOTE -> quotes[row.refId] =
                        json.decodeFromJsonElement(QuoteFollowup.serializer(), row.payload)
                    KIND_CALL -> calls[row.refId] =
                        json.decodeFromJsonElement(MissedCallNote.serializer(), row.payload)
                    KIND_CHAT -> SecretaryChat.restore(
                        json.decodeFromJsonElement(ChatLog.serializer(), row.payload).messages,
                    )
                }
            }.onFailure { Log.w(TAG, "skipped a ${row.kind} row: ${it.message}") }
        }
        _quoteFollowups.value = quotes
        _missedCalls.value = calls
    }

    /** Forget the cache on sign-out so the next account starts clean. */
    fun reset() {
        loadedFor = null
        InboxDrafts.clear()
        SocialDrafts.clear()
        SecretaryChat.clearMemory()
        Mailbox.clear()
        _quoteFollowups.value = emptyMap()
        _missedCalls.value = emptyMap()
    }

    fun saveEnquiryDraft(draft: EnquiryDraft, debounce: Boolean = false) = save(
        KIND_ENQUIRY,
        draft.enquiryId,
        json.encodeToJsonElement(EnquiryDraft.serializer(), draft).jsonObject,
        debounce,
    )

    fun saveSocialBatch(platform: SocialPlatform, posts: List<SocialPost>, debounce: Boolean = false) = save(
        KIND_SOCIAL,
        platform.id,
        buildJsonObject {
            put("posts", json.encodeToJsonElement(ListSerializer(SocialPost.serializer()), posts))
        },
        debounce,
    )

    fun saveChat(messages: List<ChatMessage>) = save(
        KIND_CHAT,
        "main",
        json.encodeToJsonElement(ChatLog.serializer(), ChatLog(messages.takeLast(40))).jsonObject,
        debounce = true,
    )

    fun recordQuoteFollowup(quoteId: String, action: String) {
        val previous = _quoteFollowups.value[quoteId]
        val note = QuoteFollowup(
            lastAt = Instant.now().toString(),
            count = (previous?.count ?: 0) + if (action == "nudged") 1 else 0,
            action = action,
        )
        _quoteFollowups.update { it + (quoteId to note) }
        save(KIND_QUOTE, quoteId, json.encodeToJsonElement(QuoteFollowup.serializer(), note).jsonObject)
    }

    fun recordMissedCall(key: String, action: String) {
        val note = MissedCallNote(handledAt = Instant.now().toString(), action = action)
        _missedCalls.update { it + (key to note) }
        save(KIND_CALL, key, json.encodeToJsonElement(MissedCallNote.serializer(), note).jsonObject)
    }

    private fun save(kind: String, refId: String, payload: JsonObject, debounce: Boolean = false) {
        val key = "$kind/$refId"
        synchronized(pending) {
            pending.remove(key)?.cancel()
            pending[key] = scope.launch {
                if (debounce) delay(1_500)
                val uid = userId() ?: return@launch
                runCatching {
                    SupabaseProvider.client.from(TABLE).upsert(
                        buildJsonObject {
                            put("user_id", uid)
                            put("kind", kind)
                            put("ref_id", refId)
                            put("payload", payload)
                        },
                    ) {
                        onConflict = "user_id,kind,ref_id"
                    }
                }.onFailure { Log.w(TAG, "could not save $key: ${it.message}") }
                synchronized(pending) { pending.remove(key) }
            }
        }
    }
}

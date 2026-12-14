package uk.co.jwgardenservices.crm.voice

import uk.co.jwgardenservices.crm.ui.common.serverProblem
import io.github.jan.supabase.auth.auth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import uk.co.jwgardenservices.crm.core.AppConfig
import uk.co.jwgardenservices.crm.data.remote.SupabaseProvider
import java.util.concurrent.TimeUnit

/** What Secretary made of one enquiry: the sort, and a reply to edit. */
@Serializable
data class EnquiryDraft(
    val enquiryId: String,
    val category: String = "other",
    val urgency: String = "normal",
    val spam: Boolean = false,
    val summary: String = "",
    val subject: String = "Re: your enquiry",
    val body: String = "",
)

/** The voices a draft can be rewritten in. Ids match the Edge Function. */
enum class ReplyTone(val id: String, val label: String) {
    Friendly("friendly", "Friendly"),
    Formal("formal", "Formal"),
    Brief("brief", "Brief"),
}

/**
 * Talks to the `enquiry-reply` Edge Function, which holds the AI key.
 *
 * Only the enquiry id travels from the phone; the function reads the enquiry
 * and the business profile itself under the owner's RLS. Nothing is ever sent
 * to the customer from here.
 */
object EnquiryReplyClient {

    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(40, TimeUnit.SECONDS)
        .callTimeout(45, TimeUnit.SECONDS)
        .build()

    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    @Serializable
    private data class DraftRequest(val enquiryId: String, val tone: String)

    @Serializable
    private data class ErrorBody(val error: String? = null)

    suspend fun draft(enquiryId: String, tone: ReplyTone = ReplyTone.Friendly): Result<EnquiryDraft> =
        withContext(Dispatchers.IO) {
            runCatching {
                val token = SupabaseProvider.client.auth.currentSessionOrNull()?.accessToken
                    ?: error("Sign in again to use Secretary's inbox")
                val request = Request.Builder()
                    .url("${AppConfig.supabaseUrl}/functions/v1/enquiry-reply")
                    .header("Authorization", "Bearer $token")
                    .header("apikey", AppConfig.supabaseKey)
                    .post(json.encodeToString(DraftRequest(enquiryId, tone.id)).toRequestBody(JSON))
                    .build()
                client.newCall(request).execute().use { response ->
                    val text = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        val reason = runCatching { json.decodeFromString<ErrorBody>(text).error }.getOrNull()
                        error(reason ?: serverProblem(response.code, "Drafting the reply"))
                    }
                    json.decodeFromString<EnquiryDraft>(text)
                }
            }.recoverCatching { failure ->
                if (failure is java.io.IOException) error("No connection — try again when you have signal")
                throw failure
            }
        }

    private val JSON = "application/json; charset=utf-8".toMediaType()
}

/**
 * Drafts Secretary has made. Held in memory for the screen and saved to
 * `secretary_drafts` by [SecretaryStore], so a sort or a half-edited reply
 * survives closing the app without spending another request.
 */
object InboxDrafts {
    private val _drafts = MutableStateFlow<Map<String, EnquiryDraft>>(emptyMap())
    val drafts: StateFlow<Map<String, EnquiryDraft>> = _drafts.asStateFlow()

    /** A fresh draft from the server: shown now and saved for next time. */
    fun put(draft: EnquiryDraft) {
        _drafts.update { it + (draft.enquiryId to draft) }
        SecretaryStore.saveEnquiryDraft(draft)
    }

    /** Loaded from the database: shown, not saved again. */
    internal fun clear() {
        _drafts.value = emptyMap()
    }

    internal fun restore(draft: EnquiryDraft) = _drafts.update { it + (draft.enquiryId to draft) }

    fun edit(enquiryId: String, subject: String, body: String) {
        val existing = _drafts.value[enquiryId] ?: return
        val edited = existing.copy(subject = subject, body = body)
        _drafts.update { it + (enquiryId to edited) }
        SecretaryStore.saveEnquiryDraft(edited, debounce = true)
    }
}

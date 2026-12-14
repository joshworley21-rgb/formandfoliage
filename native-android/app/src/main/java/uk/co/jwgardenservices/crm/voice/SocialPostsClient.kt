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

/** Where a post is headed. Ids match the `social-posts` Edge Function. */
enum class SocialPlatform(val id: String, val label: String) {
    Instagram("instagram", "Instagram"),
    Facebook("facebook", "Facebook"),
    Google("google", "Google"),
}

@Serializable
data class SocialPost(
    val title: String = "Post",
    val caption: String = "",
    val hashtags: List<String> = emptyList(),
    val photoIdea: String = "",
    val bestTime: String = "",
) {
    /** Caption and hashtags as one block, ready to paste. */
    fun fullText(): String =
        if (hashtags.isEmpty()) caption else "$caption\n\n${hashtags.joinToString(" ")}"
}

/**
 * Talks to the `social-posts` Edge Function. Only the platform, how many posts
 * and an optional note travel from the phone; the function reads the recent
 * visit notes itself. Nothing is ever posted from here.
 */
object SocialPostsClient {

    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .callTimeout(65, TimeUnit.SECONDS)
        .build()

    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    @Serializable
    private data class PostsRequest(val platform: String, val count: Int, val note: String)

    @Serializable
    private data class PostsResponse(val posts: List<SocialPost> = emptyList())

    @Serializable
    private data class ErrorBody(val error: String? = null)

    suspend fun write(platform: SocialPlatform, note: String, count: Int = 3): Result<List<SocialPost>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val token = SupabaseProvider.client.auth.currentSessionOrNull()?.accessToken
                    ?: error("Sign in again to write posts")
                val payload = PostsRequest(platform.id, count, note.take(300))
                val request = Request.Builder()
                    .url("${AppConfig.supabaseUrl}/functions/v1/social-posts")
                    .header("Authorization", "Bearer $token")
                    .header("apikey", AppConfig.supabaseKey)
                    .post(json.encodeToString(payload).toRequestBody(JSON))
                    .build()
                client.newCall(request).execute().use { response ->
                    val text = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        val reason = runCatching { json.decodeFromString<ErrorBody>(text).error }.getOrNull()
                        error(reason ?: serverProblem(response.code, "Writing the posts"))
                    }
                    json.decodeFromString<PostsResponse>(text).posts
                }
            }.recoverCatching { failure ->
                if (failure is java.io.IOException) error("No connection — try again when you have signal")
                throw failure
            }
        }

    private val JSON = "application/json; charset=utf-8".toMediaType()
}

/** The last batch per platform, saved by [SecretaryStore] so it outlives the app. */
object SocialDrafts {
    private val _posts = MutableStateFlow<Map<SocialPlatform, List<SocialPost>>>(emptyMap())
    val posts: StateFlow<Map<SocialPlatform, List<SocialPost>>> = _posts.asStateFlow()

    fun put(platform: SocialPlatform, posts: List<SocialPost>) {
        _posts.update { it + (platform to posts) }
        SecretaryStore.saveSocialBatch(platform, posts)
    }

    internal fun clear() {
        _posts.value = emptyMap()
    }

    internal fun restore(platform: SocialPlatform, posts: List<SocialPost>) =
        _posts.update { it + (platform to posts) }

    fun edit(platform: SocialPlatform, index: Int, caption: String) {
        val list = _posts.value[platform] ?: return
        if (index !in list.indices) return
        val edited = list.toMutableList().also { it[index] = it[index].copy(caption = caption) }
        _posts.update { it + (platform to edited) }
        SecretaryStore.saveSocialBatch(platform, edited, debounce = true)
    }
}

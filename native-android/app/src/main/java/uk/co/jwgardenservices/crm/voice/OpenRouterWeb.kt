package uk.co.jwgardenservices.crm.voice

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * Writes web answers with a large free model on OpenRouter, from what the phone
 * already found: the question and text from public pages. Nothing about the
 * business (clients, money, diary) is ever sent, and [CloudRedactor] takes any
 * client's name, phone number, email or street address out of the question. The owner's key stays on the
 * phone and goes only to OpenRouter.
 */
object OpenRouterWeb {

    const val MODEL = "nvidia/nemotron-3.5-super-vl:free"
    const val LABEL = "Nemotron 3.5 Super (free, via OpenRouter)"
    private const val URL = "https://openrouter.ai/api/v1/chat/completions"

    /** The outcome of the last request, for the phone check and Settings. */
    @Volatile
    var lastNote: String = "not tried"
        private set

    private val json = Json { ignoreUnknownKeys = true }

    private fun client(timeoutSeconds: Long) = OkHttpClient.Builder()
        .dns(uk.co.jwgardenservices.crm.core.FallbackDns)
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(timeoutSeconds, TimeUnit.SECONDS)
        .callTimeout(timeoutSeconds + 5, TimeUnit.SECONDS)
        .build()

    /** The request body; pure, so it is tested. Thinking is switched off for speed. */
    fun body(system: String, question: String, maxTokens: Int): String = buildJsonObject {
        put("model", MODEL)
        put("max_tokens", maxTokens)
        put("temperature", 0.2)
        put("reasoning", buildJsonObject { put("enabled", false) })
        put(
            "messages",
            buildJsonArray {
                add(buildJsonObject { put("role", "system"); put("content", system) })
                add(buildJsonObject { put("role", "user"); put("content", question) })
            },
        )
    }.toString()

    /** The reply text from an OpenRouter response; null when it holds none. */
    fun replyIn(response: String): String? = runCatching {
        json.parseToJsonElement(response).jsonObject["choices"]?.jsonArray?.firstOrNull()?.jsonObject
            ?.get("message")?.jsonObject?.get("content")?.jsonPrimitive?.content
    }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }

    /**
     * The model's answer, or null on any failure (no key, offline, daily limit,
     * busy), so the caller falls back to the phone's own model.
     */
    suspend fun ask(key: String, system: String, question: String, maxTokens: Int = 350, timeoutSeconds: Long = 30): String? =
        withContext(Dispatchers.IO) {
            if (key.isBlank()) {
                lastNote = "not set up"
                return@withContext null
            }
            val started = System.currentTimeMillis()
            // Free providers may keep or train on prompts: customers' names, numbers and
            // addresses never leave the phone.
            val names = CloudRedactor.clientNames()
            val safeSystem = CloudRedactor.redact(system, names)
            val safeQuestion = CloudRedactor.redact(question, names)
            val request = Request.Builder()
                .url(URL)
                .header("Authorization", "Bearer ${key.trim()}")
                .post(body(safeSystem, safeQuestion, maxTokens).toRequestBody("application/json".toMediaType()))
                .build()
            runCatching {
                client(timeoutSeconds).newCall(request).execute().use { response ->
                    uk.co.jwgardenservices.crm.data.ai.AiUsage.countOpenRouter(limited = response.code == 429)
                    val text = response.body?.string().orEmpty()
                    when {
                        response.code == 401 -> { lastNote = "key refused (check it in Settings)"; null }
                        response.code == 429 -> { lastNote = "free daily limit reached or busy; using the phone"; null }
                        !response.isSuccessful -> { lastNote = "HTTP ${response.code}"; null }
                        else -> replyIn(text).also {
                            lastNote = if (it != null) {
                                "works, answered in ${"%.1f".format((System.currentTimeMillis() - started) / 1000.0)} s"
                            } else {
                                "empty reply"
                            }
                        }
                    }
                }
            }.getOrElse {
                lastNote = "unreachable (${it.message})"
                null
            }
        }
}

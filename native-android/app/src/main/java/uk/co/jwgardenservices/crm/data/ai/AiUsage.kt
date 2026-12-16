package uk.co.jwgardenservices.crm.data.ai

import io.github.jan.supabase.postgrest.postgrest
import kotlinx.serialization.Serializable
import uk.co.jwgardenservices.crm.data.remote.SupabaseProvider
import uk.co.jwgardenservices.crm.data.repository.ServiceLocator
import java.time.LocalDate

/**
 * Today's AI use, so the owner can see how close the day is to the free
 * allowances: Gemini requests made by the team and secretary in the cloud
 * (counted by the Edge Functions), and OpenRouter web answers made from this
 * phone (counted here).
 */
object AiUsage {
    @Serializable
    data class CloudRow(val provider: String, val model: String, val requests: Int, val limited: Int = 0)

    data class Today(val cloud: List<CloudRow>?, val openRouter: Int, val openRouterLimited: Int)

    private const val PREFS = "ai-usage"

    private fun prefs() = runCatching {
        ServiceLocator.appContext.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
    }.getOrNull()

    /** Counts one OpenRouter request from this phone; [limited] when it was refused for the daily limit. */
    fun countOpenRouter(limited: Boolean, today: LocalDate = LocalDate.now()) {
        val p = prefs() ?: return
        val day = today.toString()
        val fresh = p.getString("day", null) != day
        val requests = if (fresh) 0 else p.getInt("openrouter", 0)
        val refused = if (fresh) 0 else p.getInt("openrouter-limited", 0)
        p.edit()
            .putString("day", day)
            .putInt("openrouter", requests + 1)
            .putInt("openrouter-limited", refused + if (limited) 1 else 0)
            .apply()
    }

    suspend fun today(today: LocalDate = LocalDate.now()): Today {
        val cloud = runCatching {
            SupabaseProvider.client.postgrest.rpc("ai_usage_today").decodeList<CloudRow>()
        }.getOrNull()
        val p = prefs()
        val current = p?.getString("day", null) == today.toString()
        return Today(
            cloud = cloud,
            openRouter = if (current) p?.getInt("openrouter", 0) ?: 0 else 0,
            openRouterLimited = if (current) p?.getInt("openrouter-limited", 0) ?: 0 else 0,
        )
    }

    /** Plain lines for Settings, e.g. "Gemini: 42 requests today (gemini-3-flash 30, …)". */
    fun describe(today: Today): List<String> {
        val lines = mutableListOf<String>()
        when {
            today.cloud == null -> lines += "Cloud AI: couldn't check (offline or not signed in)."
            today.cloud.isEmpty() -> lines += "Cloud AI: no requests yet today."
            else -> today.cloud.groupBy { it.provider }.forEach { (provider, rows) ->
                val total = rows.sumOf { it.requests }
                val refused = rows.sumOf { it.limited }
                val models = rows.joinToString(", ") { "${it.model} ${it.requests}" }
                val name = provider.replaceFirstChar { it.uppercase() }
                lines += "$name: $total ${if (total == 1) "request" else "requests"} today ($models)" +
                    if (refused > 0) ". $refused hit the free limit." else "."
            }
        }
        lines += "OpenRouter from this phone: ${today.openRouter} today" +
            if (today.openRouterLimited > 0) ", ${today.openRouterLimited} hit the free limit." else "."
        return lines
    }
}

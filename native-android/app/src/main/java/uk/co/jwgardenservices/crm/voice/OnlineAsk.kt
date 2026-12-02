package uk.co.jwgardenservices.crm.voice

import java.util.Locale

/**
 * Whether a sentence the rules didn't understand is worth asking the web
 * (OpenRouter search, Wikipedia) about: a question, or a request for
 * something ("price up…", "find me…", "can you…"), typos and all. A typed
 * "cab you price up bark…" was turned away as "not a question" and told
 * online answers were off, though OpenRouter was set up and working.
 */
object OnlineAsk {
    private val QUESTION = Regex(
        """^(?:who|what|whats|what's|when|where|why|how|which|is|are|does|do|can|could|would|""" +
            """tell|say|give|have|has|will|should|any|anyone)\b""",
    )
    private val REQUEST = Regex(
        """^(?:(?:hi|hey|ok|okay|right|so|please)\b[ ,]*)?""" +
            """(?:(?:can|cab|csn|xan|could|would|will)\s+(?:you|u|ya)|please|pls|""" +
            """find|look up|lookup|search|google|check|price|quote|get me|show me|tell me|give me|work out|compare|recommend|explain)\b""",
    )

    fun worthAsking(text: String): Boolean {
        val lower = text.lowercase(Locale.UK).replace("’", "'").trim()
        val words = lower.split(Regex("\\s+")).count { it.isNotBlank() }
        if (words < 3) return false
        return lower.endsWith("?") || QUESTION.containsMatchIn(lower) || REQUEST.containsMatchIn(lower)
    }
}

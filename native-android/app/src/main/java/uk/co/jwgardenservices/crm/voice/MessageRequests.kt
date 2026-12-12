package uk.co.jwgardenservices.crm.voice

import java.util.Locale

/**
 * Who a message is for, however it is asked: "send me a message to send to
 * Louisa and George", "draft a WhatsApp for Simon", "write a text to the
 * Smiths", "message Mrs Jones on WhatsApp". Pure, so it is tested.
 */
object MessageRequests {
    private val MESSAGE_WORD = """(?:whatsapp|whats app|message|text|note)"""

    private val PATTERNS = listOf(
        // "send/draft/write/do (me) (a) message (to send) to/for X"
        Regex("""\b(?:send|draft|write|do|make|prepare|put together|compose)(?: me)?(?: up)? (?:a |an )?$MESSAGE_WORD(?: message)?(?: (?:to send|i can send))? (?:to|for) (.+)$"""),
        // "a message to send to X", "a whatsapp for X"
        Regex("""\b(?:a |an )$MESSAGE_WORD(?: message)? (?:to send )?(?:to|for) (.+)$"""),
        // "message X", "whatsapp X", "text X"
        Regex("""^(?:can you |could you |please )?(?:whatsapp|message|text) (.+)$"""),
    )

    private val NOT_A_NAME = setOf("it", "that", "this", "me", "him", "her", "them", "someone", "a client")

    fun recipient(text: String): String? {
        val plain = text.lowercase(Locale.UK).replace("’", "'").replace(Regex("[,.!?]"), " ")
            .replace(Regex("\\s+"), " ").trim()
        if (plain.startsWith("send it") || plain.startsWith("send that")) return null
        // Messages about an invoice belong to the invoice flow.
        if (plain.contains("invoice")) return null
        val raw = PATTERNS.firstNotNullOfOrNull { it.find(plain)?.groupValues?.get(1) } ?: return null
        val name = raw
            .replace(Regex("""\s+(?:on|via|by|over|through) (?:whatsapp|whats app|text|message|email)$"""), "")
            .replace(Regex("""\s+(?:please|for me|now|today)$"""), "")
            .removePrefix("the ")
            .trim()
        if (name.isBlank() || name in NOT_A_NAME || name.split(' ').size > 5) return null
        return name
    }
}

package uk.co.jwgardenservices.crm.voice

/**
 * Phrase-level repairs for the words the recognisers keep getting wrong on
 * real calls (Nov 2026 recordings, car and earbuds):
 *
 *  - "draft" heard as "drop" or "draw": "can you drop me a message";
 *  - "WhatsApp" heard as "what that", "what's up", "water sat": "on what that";
 *  - "invoice" heard as "employees", "step voice", or "reports" after "their";
 *  - a client's possessive heard as "is"/"his": "Louisa and George is invoice";
 *  - "please find attached" heard as "please find a touchdown".
 *
 * Each rule only fires in the context the mishearing happens in (after "via",
 * before "a message", next to "latest"…), so ordinary sentences are left
 * alone. Pure and idempotent: running it twice changes nothing more.
 */
object SpokenFixes {
    private val I = RegexOption.IGNORE_CASE

    private const val WHATSAPP_SOUNDS =
        "what that|what's that|whats that|what'?s up|whats up|what sap|what's app|whats app|" +
            "what app|watts? app|water sat|what's at|wasap|whatsapp"

    private val draftVerb = Regex(
        "\\b(?:drop|draw|drops|draws)(\\s+(?:me|us|him|her|them))?(?:\\s+up)?\\s+(a|an|the|my)\\s+" +
            "(message|text|email|whatsapp|invoice|reply)\\b",
        I,
    )
    private val draftOf = Regex("\\bdraft of\\s+(message|text|email|whatsapp|" + WHATSAPP_SOUNDS + ")\\b", I)
    private val whatsappAfter = Regex(
        "\\b(via|on|by|over|through|a|an|the|send it)\\s+(?:" + WHATSAPP_SOUNDS + ")\\b",
        I,
    )
    private val byeChannel = Regex("\\bbye,?\\s+(whatsapp|email|text)\\b", I)
    private val invoiceSounds = Regex(
        "\\b(latest|last|their|his|her|the|an|my|draft|unpaid|new|next|this|that)\\s+" +
            "(?:employees?|step voice|in voice|and voice|envoys?|invoices? voice)\\b",
        I,
    )
    private val theirReports = Regex("\\b(with|send|sending|attach|attaching)\\s+their\\s+reports?\\b", I)
    private val possessive = Regex(
        "(?<=\\S\\s)([A-Z][a-z]{2,})\\s+(?:is|his)\\s+((?:latest|last|next|new|draft|unpaid)\\s+)?(invoice|bill)\\b",
    )
    private val findAttached = Regex(
        "\\bfind\\s+(?:a\\s+touch(?:ed)?(?:\\s*down|\\s+to|\\s+too)?|a\\s+touchdown|attach(?:ed)?\\s+to)\\b",
        I,
    )
    private val notNames = setOf("It", "This", "That", "There", "Which", "What", "Here", "Who", "She", "He")

    fun fix(text: String): String {
        if (text.isBlank()) return text
        var out = text
        out = draftVerb.replace(out) { m ->
            val who = m.groupValues[1]
            "draft$who ${m.groupValues[2]} ${m.groupValues[3]}"
        }
        out = draftOf.replace(out) { m -> "draft a ${m.groupValues[1]}" }
        out = whatsappAfter.replace(out) { m ->
            val lead = m.groupValues[1]
            val article = if (lead.equals("an", ignoreCase = true)) keepCase(lead, "a") else lead
            "$article WhatsApp"
        }
        out = byeChannel.replace(out) { m ->
            val channel = m.groupValues[1]
            val word = if (channel.equals("whatsapp", true)) "WhatsApp" else channel
            keepCase(m.value, "via") + " " + word
        }
        out = invoiceSounds.replace(out) { m -> "${m.groupValues[1]} invoice" }
        if (mentionsSending(out)) {
            out = theirReports.replace(out) { m -> "${m.groupValues[1]} their invoice" }
        }
        out = possessive.replace(out) { m ->
            val name = m.groupValues[1]
            if (name in notNames) m.value else "$name's ${m.groupValues[2]}${m.groupValues[3]}"
        }
        out = findAttached.replace(out) { m -> keepCase(m.value, "find") + " attached" }
        return out
    }

    private fun mentionsSending(text: String): Boolean =
        Regex("\\b(send|draft|message|whatsapp|email|text)\\b", I).containsMatchIn(text)

    /** "Via" at the start of a sentence, "via" in the middle. */
    private fun keepCase(original: String, word: String): String =
        if (original.firstOrNull()?.isUpperCase() == true) word.replaceFirstChar { it.uppercase() } else word
}

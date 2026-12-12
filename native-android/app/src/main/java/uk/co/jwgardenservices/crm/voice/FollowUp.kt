package uk.co.jwgardenservices.crm.voice

import java.util.Locale

/**
 * Short follow-ups that lean on the last question, the way people talk:
 * "What's on today?" … "And tomorrow?"; "How much has Mrs Jones paid this
 * year?" … "What about Simon?". The follow-up is rebuilt into a full question
 * by swapping the day or the client, so the normal pipeline answers it. Pure,
 * so it is tested.
 */
object FollowUp {

    private val LEAD = Regex("""^(?:and|what about|how about|and what about|and how about|same for|same with)\s+(.+)$""")

    private const val WEEKDAY = "monday|tuesday|wednesday|thursday|friday|saturday|sunday"

    /** Day and period phrases, longest first so "next week" beats "week". */
    private val TIME = Regex(
        """\b(?:(?:next |this |last )?(?:$WEEKDAY)|today|tomorrow|yesterday|tonight|""" +
            """(?:this|next|last) (?:week|weekend|month|year)|the weekend|this morning|this afternoon)\b""",
    )

    /**
     * The full question [followUp] stands for, or null when it is not a
     * follow-up or there is nothing in [lastQuestion] to swap.
     * [lastClient] is the client the last turn was about, if any.
     */
    fun expand(followUp: String, lastQuestion: String?, lastClient: String?): String? {
        if (lastQuestion.isNullOrBlank()) return null
        val plain = followUp.lowercase(Locale.UK).replace("’", "'").trim().trimEnd('?', '.', '!').trim()
        val rest = LEAD.find(plain)?.groupValues?.get(1)?.trim()?.removeSuffix(" then")?.trim()?.removePrefix("on ")
            ?: return null
        if (rest.isBlank() || rest.split(' ').size > 4) return null
        val last = lastQuestion.trim().trimEnd('?', '.', '!')
        val lastLower = last.lowercase(Locale.UK)

        // A new day or period: swap it for the one asked about before.
        if (TIME.matches(rest)) {
            val old = TIME.find(lastLower) ?: return null
            if (old.value == rest) return null
            return (last.substring(0, old.range.first) + rest + last.substring(old.range.last + 1)) + "?"
        }
        // A new client: swap the name the last question used.
        if (lastClient.isNullOrBlank()) return null
        if (Regex("""\b(it|that|them|this|those|these|one)\b""").containsMatchIn(rest)) return null
        val target = listOf(lastClient, lastClient.substringBefore(' '), lastClient.substringAfterLast(' '))
            .map { it.lowercase(Locale.UK) }
            .filter { it.length >= 3 }
            .firstOrNull { Regex("""\b${Regex.escape(it)}(?:'s|s')?\b""").containsMatchIn(lastLower) }
            ?: return null
        val at = Regex("""\b${Regex.escape(target)}\b""").find(lastLower) ?: return null
        return last.substring(0, at.range.first) + rest + last.substring(at.range.last + 1) + "?"
    }
}

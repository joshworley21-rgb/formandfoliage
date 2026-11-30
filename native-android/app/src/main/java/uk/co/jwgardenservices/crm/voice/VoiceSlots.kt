package uk.co.jwgardenservices.crm.voice

import java.time.LocalDate
import java.time.LocalTime

/**
 * Details pulled out of a spoken command: a new client's name, a phone number,
 * an hourly rate, and where a job should be moved to. Pure, like [VoiceCalendar].
 */
object VoiceSlots {
    private val connectors = setOf("and", "of", "the", "&")

    private val nameEnd = Regex(
        """\s+(?:for|on|at|in|with|phone|number|address|tomorrow|today|tonight|next|this|mondays?|tuesdays?|""" +
            """wednesdays?|thursdays?|fridays?|saturdays?|sundays?|every|weekly|fortnightly|monthly|""" +
            """from|please|thanks|who|and then|then)\b""",
        RegexOption.IGNORE_CASE,
    )

    /** "called Larry", "named Mrs Bell at 12 High Street", "new client Louisa and George". */
    fun newClientName(text: String): String? {
        // "add Dan and Amy as a new client …": the name comes first.
        Regex("""^(?:can you |could you |please )?add (.+?) as (?:a |an )?(?:new )?(?:client|customer)\b""", RegexOption.IGNORE_CASE)
            .find(text.trim())?.let { m ->
                val words = m.groupValues[1].replace(Regex("[,.]"), " ").trim().split(Regex("\\s+")).filter { it.isNotBlank() }.take(5)
                if (words.isNotEmpty()) {
                    return words.joinToString(" ") { w ->
                        if (w.lowercase() in connectors) w.lowercase() else w.replaceFirstChar { it.uppercase() }
                    }
                }
            }
        // "called Peter, in Wilstone": a comma or full stop ends the name.
        val cleaned = text.replace(Regex("""\s*[,.!?;]+\s*"""), " | ").replace(Regex("\\s+"), " ")
            .let { t ->
                val start = Regex("""\b(?:called|named|name is|by the name of|new (?:client|customer))\b""", RegexOption.IGNORE_CASE)
                    .find(t)?.range?.last ?: return@let t
                val cut = t.indexOf(" | ", start)
                if (cut > 0) t.substring(0, cut) else t
            }.replace(" | ", " ")
        val found = Regex("""\b(?:called|named|name is|by the name of)\s+(.+)""", RegexOption.IGNORE_CASE).find(cleaned)
            ?: Regex("""\bnew (?:client|customer)\s+(?!for\b|on\b|at\b|called\b|named\b)(.+)""", RegexOption.IGNORE_CASE).find(cleaned)
            ?: return null
        var tail = found.groupValues[1]
        nameEnd.find(tail)?.let { tail = tail.substring(0, it.range.first) }
        val words = tail.trim().split(' ').filter { it.isNotBlank() }.take(4)
        if (words.isEmpty()) return null
        val name = words.joinToString(" ") { word ->
            if (word.lowercase() in connectors) word.lowercase() else word.replaceFirstChar { it.uppercase() }
        }
        return name.takeIf { it.length >= 2 }
    }

    /** "in Wilstone", "at Aston Clinton", "from Tring": where a new client is. */
    fun placeIn(text: String): String? {
        val m = Regex(
            """\b(?:in|at|from|lives in|based in|on)\s+([A-Za-z0-9][A-Za-z0-9'-]*(?:\s+[A-Za-z][A-Za-z'-]*){0,3}?)""" +
                """(?=\s*(?:[,.;!?]|$|\s+(?:on|every|weekly|fortnightly|monthly|for|and|starting|from|at|\d|mondays?|tuesdays?|wednesdays?|thursdays?|fridays?|saturdays?|sundays?)\b))""",
            RegexOption.IGNORE_CASE,
        ).findAll(text).firstOrNull { match ->
            // Not "on the 13th", "at 9", "for 2 hours": a place has a name.
            val p = match.groupValues[1].lowercase()
            !Regex("""^(the|a|an|\d|monday|tuesday|wednesday|thursday|friday|saturday|sunday|tomorrow|today)\b""").containsMatchIn(p)
        } ?: return null
        val place = m.groupValues[1].trim()
        if (place.lowercase() in setOf("the", "a", "an", "it", "my", "nine", "ten", "the morning", "the afternoon")) return null
        if (Regex("""^\d""").containsMatchIn(place)) return null
        return place.split(' ').joinToString(" ") { it.replaceFirstChar { c -> c.uppercase() } }
    }

    /** A repeating booking: "Tuesdays weekly", "every Tuesday", "fortnightly on Fridays". */
    data class Repeat(val frequency: uk.co.jwgardenservices.crm.domain.Frequency, val day: java.time.DayOfWeek?)

    fun repeatIn(text: String): Repeat? {
        val lower = text.lowercase()
        val day = java.time.DayOfWeek.entries.firstOrNull { d ->
            val name = d.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.UK).lowercase()
            Regex("""\b${name}s\b|\bevery (?:other )?$name\b|\b(?:weekly|fortnightly|monthly) on (?:a )?${name}s?\b|\b${name}s? (?:weekly|fortnightly|monthly|every week)\b""")
                .containsMatchIn(lower)
        }
        val frequencyWords = Regex("""\b(weekly|every week|fortnightly|every fortnight|every two weeks|every 2 weeks|every other week|every four weeks|every 4 weeks|monthly|every month)\b""")
        // No day named: only a run if the words say how often ("every fortnight").
        if (day == null && !frequencyWords.containsMatchIn(lower)) return null
        val frequency = when {
            Regex("""\b(fortnightly|every fortnight|every two weeks|every other|every 2 weeks)\b""").containsMatchIn(lower) ->
                uk.co.jwgardenservices.crm.domain.Frequency.FORTNIGHTLY
            Regex("""\b(every four weeks|every 4 weeks)\b""").containsMatchIn(lower) -> uk.co.jwgardenservices.crm.domain.Frequency.FOUR_WEEKLY
            Regex("""\b(monthly|every month)\b""").containsMatchIn(lower) -> uk.co.jwgardenservices.crm.domain.Frequency.MONTHLY
            else -> uk.co.jwgardenservices.crm.domain.Frequency.WEEKLY
        }
        return Repeat(frequency, day)
    }

    /** A UK number written as digits, returned as digits only. */
    fun phone(text: String): String? {
        val found = Regex("""(?:\+44|\b0)(?:[\s-]*\d){9,10}""").find(text) ?: return null
        val digits = found.value.filter { it.isDigit() }
        return digits.takeIf { it.length in 10..12 }
    }

    /** "£30 an hour", "30 quid an hour", "£27.50". */
    fun rateIn(text: String): Double? {
        Regex("""£\s*(\d+(?:\.\d{1,2})?)""").find(text)?.let { return it.groupValues[1].toDoubleOrNull() }
        return Regex("""(\d+(?:\.\d{1,2})?)\s*(?:pounds|quid)\b""").find(text)?.groupValues?.get(1)?.toDoubleOrNull()
    }

    /** Digits read back so a number can be checked by ear: "07123 456789" as "0 7 1 2 3, 4 5 6 7 8 9". */
    fun spokenDigits(digits: String): String {
        val groups = if (digits.length == 11 && digits.startsWith("0")) {
            listOf(digits.take(5), digits.drop(5))
        } else {
            digits.chunked(4)
        }
        return groups.joinToString(", ") { group -> group.toList().joinToString(" ") }
    }

    data class Move(val from: LocalDate?, val to: LocalDate?, val time: LocalTime?)

    /** "move the Smiths from Tuesday to Thursday at 10": the last marker with a day or time after it wins. */
    fun moveTargets(text: String, today: LocalDate): Move {
        val lower = text.lowercase()
        val markers = Regex("""\b(?:to|onto|until|till|for)\b""").findAll(lower).toList().asReversed()
        for (marker in markers) {
            val after = lower.substring(marker.range.first)
            val to = VoiceCalendar.dateIn(after, today)
            val time = VoiceCalendar.timeIn(after)
            if (to != null || time != null) {
                val from = VoiceCalendar.dateIn(lower.substring(0, marker.range.first), today)
                return Move(from, to, time)
            }
        }
        return Move(null, VoiceCalendar.dateIn(text, today), VoiceCalendar.timeIn(text))
    }

    /**
     * The task the owner wants on a job's checklist, from a sentence such as
     * "add a task to Simon's job to buy bark", "add a task for the Parkers:
     * strim the edges" or "put pick up compost on the Parkers' checklist".
     * Null when the sentence names no task.
     */
    fun taskTitle(text: String, clientName: String): String? {
        val clean = text.trim()
        val afterColon = clean.substringAfter(':', "").trim()
        if (afterColon.length >= 3) return tidyTask(afterColon)

        Regex(
            "^(?:please |can you |could you )*(?:add|put|create)\\s+(.+?)\\s+(?:on|to|onto|in)\\s+" +
                "(?:the\\s+)?.*?\\b(?:checklist|check list|to-?do list|to-?do|task list)\\b",
            RegexOption.IGNORE_CASE,
        ).find(clean)?.let { match ->
            val body = match.groupValues[1].trim()
            if (!Regex("(?:a |an |the |new )*(?:task|item|to-?do|checklist item)", RegexOption.IGNORE_CASE).matches(body)) {
                return tidyTask(body)
            }
        }

        val rest = Regex(
            "^(?:please |can you |could you )*(?:add|put|create|make)\\s+(?:a\\s+|an\\s+)?(?:new\\s+)?" +
                "(?:task|to-?do|checklist item|item)\\s+(?:to|on|for)\\s+(.+)$",
            RegexOption.IGNORE_CASE,
        ).find(clean)?.groupValues?.get(1) ?: return null
        val names = (listOf(clientName) + clientName.split(Regex("\\s+")).filter { it.length >= 3 })
            .filter { it.isNotBlank() }
        var tail: String? = null
        for (name in names) {
            val at = rest.indexOf(name, ignoreCase = true)
            if (at >= 0) {
                tail = rest.substring(at + name.length)
                break
            }
        }
        val body = (tail ?: rest.substringAfter("job", "").ifBlank { rest.substringAfter("checklist", "") })
            .replace(Regex("^['\u2019]s?\\s*", RegexOption.IGNORE_CASE), "")
            .replace(Regex("^\\s*(?:job|visit|checklist|check list|list|to-?do list)\\b", RegexOption.IGNORE_CASE), "")
            .replace(Regex("^\\s*(?:to|that says|saying|called|reading)\\b", RegexOption.IGNORE_CASE), "")
        return tidyTask(body)
    }

    private fun tidyTask(raw: String): String? {
        val task = raw.replace(Regex("\\s+"), " ").trim().trim(':', '-', ',', '.', ' ')
        if (task.length < 3) return null
        return task.take(120).replaceFirstChar { it.uppercase() }
    }

    /**
     * The price and the work from "quote the Smiths £300 for cutting the
     * hedge" or "draft a quote for Rose Cottage, 450 quid, new lawn".
     */
    fun quoteParts(text: String, clientName: String): Pair<Double?, String?> {
        val priceMatch = Regex(
            "£\\s?(\\d[\\d,]*(?:\\.\\d+)?)|(\\d[\\d,]*(?:\\.\\d+)?)\\s*(?:pounds|quid)",
            RegexOption.IGNORE_CASE,
        ).find(text)
        val price = priceMatch?.let { (it.groupValues[1].ifEmpty { it.groupValues[2] }).replace(",", "").toDoubleOrNull() }
        var rest = if (priceMatch != null) text.substring(priceMatch.range.last + 1) else text
        // The work usually follows the price; if not, it is what is left once the
        // command and the client are taken out.
        rest = rest.replace(Regex("^[\\s,.:-]*(?:for|to|on)?\\s*", RegexOption.IGNORE_CASE), "")
        if (rest.isBlank() && priceMatch != null) {
            rest = text.substring(0, priceMatch.range.first)
                .replace(Regex("^.*?\\bquote\\b", RegexOption.IGNORE_CASE), "")
                .replace(Regex(Regex.escape(clientName), RegexOption.IGNORE_CASE), "")
                .replace(Regex("\\b(?:for|the|to)\\b", RegexOption.IGNORE_CASE), " ")
        }
        val work = rest.replace(Regex("\\s+"), " ").trim().trim(',', '.', ':', '-', ' ')
            .takeIf { it.length >= 3 }
            ?.replaceFirstChar { it.uppercase() }
        return price to work
    }
}

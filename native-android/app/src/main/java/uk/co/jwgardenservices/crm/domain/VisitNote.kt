package uk.co.jwgardenservices.crm.domain

import java.util.Locale

/**
 * Turning what the owner says or types at the garden gate into a visit:
 * "Two hours, £18 in compost, pruned the wisteria, check the ties next visit"
 * becomes 2 hours, £18 of materials (compost), "Pruned the wisteria" and a
 * note for next time. Rules, not a model: the same words always give the same
 * result, offline, instantly, and nothing is guessed. Whatever isn't
 * recognised stays in the work done, where the owner can see it.
 */
object VisitNote {
    data class Parsed(
        val hours: Double? = null,
        val materials: Double? = null,
        val materialsNote: String? = null,
        val workDone: String = "",
        val nextTime: String? = null,
    )

    private val NUMBER_WORDS = mapOf(
        "a" to 1.0, "an" to 1.0, "one" to 1.0, "two" to 2.0, "three" to 3.0, "four" to 4.0,
        "five" to 5.0, "six" to 6.0, "seven" to 7.0, "eight" to 8.0, "nine" to 9.0, "ten" to 10.0,
        "eleven" to 11.0, "twelve" to 12.0, "half" to 0.5, "quarter" to 0.25,
    )

    private const val NUM = """(?:\d+(?:[.,]\d+)?|a|an|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve)"""

    private fun number(text: String): Double? =
        NUMBER_WORDS[text.lowercase(Locale.ROOT)] ?: text.replace(',', '.').toDoubleOrNull()

    /**
     * Hours from what's typed in the hours box: "2.5", "2,5", "2½", "2:30",
     * "2h 30", "2h30m", "150m", "90 mins", "1 1/2", "1.5 hours". Null when it
     * can't be read, or isn't between a minute and 24 hours.
     */
    fun parseHours(input: String): Double? {
        val text = input.trim().lowercase(Locale.ROOT)
            .replace("½", ".5").replace("¼", ".25").replace("¾", ".75")
            .replace(Regex("""^(\d+)\s+\.(\d+)"""), "$1.$2")
        if (text.isEmpty()) return null
        val value = Regex("""^(\d+)\s+1/2\s*(?:h|hrs?|hours?)?$""").matchEntire(text)?.let { it.groupValues[1].toDouble() + 0.5 }
            ?: Regex("""^(\d+):([0-5]\d)$""").matchEntire(text)?.let {
                it.groupValues[1].toDouble() + it.groupValues[2].toDouble() / 60
            }
            ?: Regex("""^(\d+(?:[.,]\d+)?)\s*(?:h|hrs?|hours?)\s*(?:(\d+)\s*(?:m|mins?|minutes?)?)?$""").matchEntire(text)?.let {
                number(it.groupValues[1])!! + (it.groupValues[2].toDoubleOrNull() ?: 0.0) / 60
            }
            ?: Regex("""^(\d+)\s*(?:m|mins?|minutes?)$""").matchEntire(text)?.let { it.groupValues[1].toDouble() / 60 }
            ?: Regex("""^\d+(?:[.,]\d+)?$""").matchEntire(text)?.let { number(it.value) }
            ?: return null
        val rounded = Math.round(value * 100) / 100.0
        return rounded.takeIf { it > 0 && it <= 24 }
    }

    // "two and a half hours", "an hour and a half", "2.5 hours", "2 hrs", "2h 30", "half an hour", "90 minutes"
    private val HOURS = listOf(
        Regex("""\b($NUM)\s+and\s+a\s+(half|quarter)\s+hours?\b""", RegexOption.IGNORE_CASE) to { m: MatchResult ->
            number(m.groupValues[1])?.let { it + number(m.groupValues[2])!! }
        },
        Regex("""\b(an?|one)\s+hour\s+and\s+a\s+(half|quarter)\b""", RegexOption.IGNORE_CASE) to { m: MatchResult ->
            1 + number(m.groupValues[2])!!
        },
        Regex("""\bhalf\s+an\s+hour\b""", RegexOption.IGNORE_CASE) to { _: MatchResult -> 0.5 },
        // "2h 30": minutes after the hours, with a unit, or a bare 15/30/45.
        Regex(
            """\b($NUM)\s*(?:h|hrs?|hours?)\b(?:\s*(?:(\d+)\s*(?:m|mins?|minutes?)|(15|30|45))\b)?""",
            RegexOption.IGNORE_CASE,
        ) to { m: MatchResult ->
            val minutes = (m.groupValues[2].ifEmpty { m.groupValues[3] }).toDoubleOrNull() ?: 0.0
            number(m.groupValues[1])?.let { it + minutes / 60 }
        },
        Regex("""\b(\d+)\s*(?:mins?|minutes?)\b""", RegexOption.IGNORE_CASE) to { m: MatchResult ->
            m.groupValues[1].toDouble() / 60
        },
    )

    // "£18 in compost", "£18 of compost", "£18.50 for bark", "18 quid on bags", "£6 tip fee"
    private val MONEY = Regex(
        """(?:£\s*(\d+(?:\.\d{1,2})?)|\b(\d+(?:\.\d{1,2})?)\s*(?:quid|pounds?)\b)(?:\s+(?:in|of|on|for)\b)?\s*([a-z][a-z \-]{0,30}?)?(?=[,.;]|\band\b|$)""",
        RegexOption.IGNORE_CASE,
    )

    // "check the ties next visit", "next time bring the long hedge cutter",
    // "remember to ...", "reminder: ..."
    private val NEXT_AFTER = Regex("""^(.*?)\s*\b(?:next\s+(?:visit|time))\b\s*$""", RegexOption.IGNORE_CASE)
    private val NEXT_BEFORE = Regex(
        """^(?:next\s+(?:visit|time)|remember\s+to|reminder|don'?t\s+forget(?:\s+to)?)\b[\s:,-]*(.*)$""",
        RegexOption.IGNORE_CASE,
    )

    // "at Mrs Smith's", "at the Patels'": the visit's client is already known.
    private val AT_CLIENT = Regex("""\bat\s+(?:the\s+)?(?:(?:Mr|Mrs|Ms|Miss|Dr)\.?\s+)?[A-Z][\w-]*(?:\s+[A-Z][\w-]*)*'s?\b""")

    fun parse(input: String): Parsed {
        var text = input.replace(Regex("""\s+"""), " ").trim()
        if (text.isEmpty()) return Parsed()

        var hours: Double? = null
        for ((pattern, read) in HOURS) {
            val match = pattern.find(text) ?: continue
            hours = read(match)?.takeIf { it > 0 && it <= 24 }?.let { Math.round(it * 100) / 100.0 }
            if (hours != null) {
                text = text.removeRange(match.range)
                break
            }
        }

        var materials = 0.0
        val notes = mutableListOf<String>()
        for (match in MONEY.findAll(text).toList()) {
            val amount = (match.groupValues[1].ifEmpty { match.groupValues[2] }).toDoubleOrNull() ?: continue
            materials += amount
            match.groupValues[3].trim().takeIf { it.isNotEmpty() }?.let(notes::add)
        }
        text = MONEY.replace(text, "")
        text = AT_CLIENT.replace(text, "")

        // Clauses: split on sentence ends, commas and semicolons.
        val clauses = text.split(Regex("""[.;,!]|\s+then\s+""", RegexOption.IGNORE_CASE))
            .map { it.trim().trim('-', ' ') }
            .filter { it.isNotEmpty() && !it.matches(Regex("""(?i)(and|in|of|on|for|at)""")) }
            .map { it.replace(Regex("""^(?i)and\s+"""), "") }
        val next = mutableListOf<String>()
        val work = mutableListOf<String>()
        for (clause in clauses) {
            val before = NEXT_BEFORE.matchEntire(clause)
            val after = NEXT_AFTER.matchEntire(clause)
            when {
                before != null && before.groupValues[1].isNotBlank() -> next += before.groupValues[1]
                after != null && after.groupValues[1].isNotBlank() -> next += after.groupValues[1]
                else -> work += clause
            }
        }
        return Parsed(
            hours = hours,
            materials = materials.takeIf { it > 0 }?.let { Math.round(it * 100) / 100.0 },
            materialsNote = notes.joinToString(", ").takeIf { it.isNotEmpty() },
            workDone = sentence(work),
            nextTime = sentence(next).takeIf { it.isNotEmpty() },
        )
    }

    private fun sentence(parts: List<String>): String =
        parts.joinToString(", ").trim().replaceFirstChar { it.titlecase(Locale.UK) }
}

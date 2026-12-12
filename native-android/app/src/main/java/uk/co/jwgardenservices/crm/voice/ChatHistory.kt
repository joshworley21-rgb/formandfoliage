package uk.co.jwgardenservices.crm.voice

import uk.co.jwgardenservices.crm.data.model.Client
import uk.co.jwgardenservices.crm.data.model.Visit
import uk.co.jwgardenservices.crm.domain.money
import uk.co.jwgardenservices.crm.domain.parseDate
import java.time.LocalDate
import java.time.Month
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/**
 * The whole history behind a chat question: totals for any period the question
 * names ("June", "last spring", "2024", "this time last year"), visits found by
 * what was done ("when did I last cut the hedge"), and earlier chats. Every
 * figure is worked out here; the model only reports it.
 */
object ChatHistory {

    data class Period(val from: LocalDate, val to: LocalDate, val label: String)

    private val shortDay = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.UK)

    private val MONTHS = Month.entries.associateBy { it.getDisplayName(TextStyle.FULL, Locale.UK).lowercase() } +
        Month.entries.associateBy { it.getDisplayName(TextStyle.SHORT, Locale.UK).lowercase() }.filterKeys { it != "may" }

    private val SEASONS = mapOf(
        "spring" to (Month.MARCH to Month.MAY),
        "summer" to (Month.JUNE to Month.AUGUST),
        "autumn" to (Month.SEPTEMBER to Month.NOVEMBER),
        "fall" to (Month.SEPTEMBER to Month.NOVEMBER),
        "winter" to (Month.DECEMBER to Month.FEBRUARY),
    )

    /** Every period the question names, in the order it names them. */
    fun periods(question: String, today: LocalDate): List<Period> {
        val lower = question.lowercase(Locale.UK)
        val found = mutableListOf<Pair<Int, Period>>()

        Regex("""\bthis time last year\b""").find(lower)?.let { m ->
            val month = today.withDayOfMonth(1).minusYears(1)
            found += m.range.first to monthPeriod(month)
        }
        Regex("""\b(last|this) year\b""").findAll(lower).forEach { m ->
            if (lower.substring(0, m.range.first).endsWith("this time ")) return@forEach
            val year = if (m.groupValues[1] == "last") today.year - 1 else today.year
            val to = if (year == today.year) today else LocalDate.of(year, 12, 31)
            found += m.range.first to Period(LocalDate.of(year, 1, 1), to, year.toString())
        }
        Regex("""\b(?:in |for |during )?(20\d\d)\b""").findAll(lower).forEach { m ->
            // A year on its own, not one that belongs to a month ("June 2025").
            val before = lower.substring(0, m.range.first).trimEnd()
            if (MONTHS.keys.none { before.endsWith(it) }) {
                val year = m.groupValues[1].toInt()
                val to = if (year == today.year) today else LocalDate.of(year, 12, 31)
                found += m.range.first to Period(LocalDate.of(year, 1, 1), to, year.toString())
            }
        }
        val monthPattern = MONTHS.keys.sortedByDescending { it.length }.joinToString("|")
        Regex("""\b(last |this )?($monthPattern)\b(?:\s+(20\d\d))?""").findAll(lower).forEach { m ->
            // "may" is too common a word; only as a month with a year or "last/this".
            val name = m.groupValues[2]
            if (name == "may" && m.groupValues[1].isBlank() && m.groupValues[3].isBlank()) return@forEach
            val month = MONTHS[name] ?: Month.MAY
            val year = m.groupValues[3].toIntOrNull()
                ?: when {
                    m.groupValues[1] == "last " -> if (month.value < today.monthValue) today.year else today.year - 1
                    month.value <= today.monthValue -> today.year
                    else -> today.year - 1
                }
            found += m.range.first to monthPeriod(LocalDate.of(year, month, 1), today)
        }
        Regex("""\b(last |this )?(spring|summer|autumn|fall|winter)\b""").findAll(lower).forEach { m ->
            val (start, end) = SEASONS.getValue(m.groupValues[2])
            var year = today.year
            fun startOf(y: Int) = LocalDate.of(y, start, 1)
            // The latest season that has started (or the one before, for "last").
            while (startOf(year).isAfter(today)) year--
            if (m.groupValues[1] == "last ") year--
            val from = startOf(year)
            val endYear = if (end.value < start.value) year + 1 else year
            val to = LocalDate.of(endYear, end, 1).let { it.withDayOfMonth(it.lengthOfMonth()) }.coerceAtMost(today)
            found += m.range.first to Period(from, to, "${m.groupValues[2]} $year")
        }
        return found.sortedBy { it.first }.map { it.second }.distinctBy { it.from to it.to }.take(3)
    }

    private fun LocalDate.coerceAtMost(other: LocalDate) = if (isAfter(other)) other else this

    private fun monthPeriod(first: LocalDate, today: LocalDate = LocalDate.MAX): Period {
        val last = first.withDayOfMonth(first.lengthOfMonth()).coerceAtMost(today)
        return Period(first, last, first.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.UK)))
    }

    private fun Visit.date(): LocalDate? = parseDate(visitDate)

    /** Takings, visits, hours and top clients for [period], optionally for [client] only. */
    fun periodLine(period: Period, visits: List<Visit>, clients: List<Client>, client: Client? = null): String {
        val inside = visits.filter { v ->
            !v.missed && (client == null || v.clientId == client.id) &&
                v.date()?.let { !it.isBefore(period.from) && !it.isAfter(period.to) } == true
        }
        val who = client?.let { " for ${it.name}" }.orEmpty()
        if (inside.isEmpty()) return "In ${period.label}$who: no visits logged."
        val amount = inside.sumOf { it.amount }
        val hours = inside.sumOf { it.hours }
        val line = StringBuilder(
            "In ${period.label}$who: ${money(amount)} from ${inside.size} visits" +
                (if (hours > 0) ", ${hoursText(hours)}" else "") + ".",
        )
        if (client == null) {
            val names = clients.associateBy { it.id }
            val top = inside.groupBy { it.clientId }
                .map { (id, rows) -> (names[id]?.name ?: "a client") to rows.sumOf { it.amount } }
                .sortedByDescending { it.second }.take(3)
            line.append(" Top: " + top.joinToString("; ") { "${it.first} ${money(it.second)}" } + ".")
        }
        return line.toString()
    }

    /** A client's takings for every year on record, oldest first. */
    fun yearsLine(client: Client, visits: List<Visit>): String? {
        val byYear = visits.filter { it.clientId == client.id && !it.missed }
            .mapNotNull { v -> v.date()?.let { it.year to v } }
            .groupBy({ it.first }, { it.second })
            .toSortedMap()
        if (byYear.size < 2) return null
        return "${client.name} by year: " + byYear.entries.joinToString("; ") { (year, rows) ->
            "$year ${money(rows.sumOf { it.amount })} (${rows.size} visits)"
        } + "."
    }

    private val SEARCH_SKIP = setOf(
        "last", "time", "did", "cut", "done", "visit", "visits", "job", "jobs", "client", "much", "many", "ago",
        "week", "month", "year", "today", "work", "worked", "charge", "charged", "earn", "earned", "pay", "paid",
        "owe", "owed", "invoice", "quote", "say", "said", "told", "mention", "talk", "about", "ever", "first",
    )

    /**
     * Visits whose description shares a word with the question ("hedge", "lawn",
     * "fence"), newest first: "when did I last cut the Joneses' hedge?".
     */
    fun visitsMatching(question: String, visits: List<Visit>, clients: List<Client>, client: Client? = null, limit: Int = 6): String? {
        val clientWords = clients.flatMap { MemoryRecall.words(it.name) }.toSet()
        // "Joneses" is the Jones family: words that start with a client's name are names.
        val wanted = (MemoryRecall.words(question) - SEARCH_SKIP)
            .filterNot { word -> clientWords.any { name -> word.startsWith(name) || name.startsWith(word) } }
            .toSet()
        if (wanted.isEmpty()) return null
        val names = clients.associateBy { it.id }
        val hits = visits.filter { v ->
            !v.missed && (client == null || v.clientId == client.id) &&
                v.description?.let { d -> MemoryRecall.words(d).any { it in wanted } } == true
        }.mapNotNull { v -> v.date()?.let { it to v } }.sortedByDescending { it.first }
        if (hits.isEmpty()) return null
        return "Visits mentioning ${wanted.joinToString("/")} (${hits.size} in all, newest first): " +
            hits.take(limit).joinToString("; ") { (day, v) ->
                listOfNotNull(
                    day.format(shortDay),
                    if (client == null) names[v.clientId]?.name else null,
                    if (v.hours > 0) hoursText(v.hours) else null,
                    money(v.amount),
                    "\"${v.description!!.trim().take(50)}\"",
                ).joinToString(" ")
            } + "."
    }

    private val CHAT_WORDS = Regex("""\b(say|said|told|tell you|mention|mentioned|talk|talked|discuss|chat|asked)\b""")

    /** Earlier chat messages about the question's subject, when it asks what was said. */
    fun chatsMatching(question: String, turns: List<AssistantTurn>, limit: Int = 4): String? {
        if (!CHAT_WORDS.containsMatchIn(question.lowercase(Locale.UK))) return null
        val wanted = MemoryRecall.words(question) - SEARCH_SKIP
        if (wanted.isEmpty()) return null
        val hits = turns.filter { turn -> MemoryRecall.words(turn.text).any { it in wanted } }.takeLast(limit)
        if (hits.isEmpty()) return null
        val day = DateTimeFormatter.ofPattern("d MMM", Locale.UK)
        return "Earlier chats: " + hits.joinToString("; ") { turn ->
            val date = java.time.Instant.ofEpochMilli(turn.at).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
            "${date.format(day)} ${if (turn.fromUser) "owner" else "you"}: \"${turn.text.replace(Regex("\\s+"), " ").take(90)}\""
        } + "."
    }

    private fun hoursText(value: Double): String =
        if (value == Math.floor(value)) "${value.toLong()}h" else String.format(Locale.UK, "%.1fh", value)
}

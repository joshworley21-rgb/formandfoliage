package uk.co.jwgardenservices.crm.domain

import uk.co.jwgardenservices.crm.data.model.Client
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/**
 * The message that goes with an invoice, by WhatsApp or email:
 *
 *     Hi Louisa and George
 *
 *     Please find attached my invoice for November.
 *
 *     Any questions please let me know.
 *     See you soon.
 *     Thanks Josh.
 *
 * Pure, so it is tested; the app shows it for editing before anything is sent.
 */
object InvoiceMessage {

    private val TITLES = setOf("mr", "mrs", "ms", "miss", "dr", "mr.", "mrs.", "ms.", "dr.")

    /** What the client is called in messages: their saved name for it, or worked out from their name. */
    fun greetingName(client: Client): String =
        client.greetingName?.trim()?.takeIf { it.isNotEmpty() } ?: suggestedGreeting(client.name)

    /**
     * "Simon Price" → "Simon"; "Louisa and George" → "Louisa and George";
     * "Louisa Smith & George Smith" → "Louisa and George"; "Mrs Jones" stays.
     */
    fun suggestedGreeting(name: String): String {
        val people = name.trim().split(Regex("""\s+(?:and|&)\s+|\s*&\s*""", RegexOption.IGNORE_CASE))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (people.isEmpty()) return name.trim()
        val firsts = people.map { person ->
            val words = person.split(Regex("\\s+"))
            when {
                words.size >= 2 && words.first().lowercase() in TITLES -> "${words.first()} ${words.last()}"
                else -> words.first()
            }
        }
        return when (firsts.size) {
            1 -> firsts.single()
            else -> firsts.dropLast(1).joinToString(", ") + " and " + firsts.last()
        }
    }

    /** "November", "October and November", "September, October and November"; the year only when it is not this one. */
    fun monthsLabel(dates: List<LocalDate>, today: LocalDate = LocalDate.now()): String {
        val months = dates.map { it.withDayOfMonth(1) }.distinct().sorted()
        if (months.isEmpty()) return today.month.getDisplayName(TextStyle.FULL, Locale.UK)
        val names = months.map { m ->
            val name = m.month.getDisplayName(TextStyle.FULL, Locale.UK)
            val lastOfItsYear = months.lastOrNull { it.year == m.year } == m
            if (m.year != today.year && lastOfItsYear) "$name ${m.year}" else name
        }
        return when (names.size) {
            1 -> names.single()
            else -> names.dropLast(1).joinToString(", ") + " and " + names.last()
        }
    }

    fun text(greeting: String, months: String, ownerName: String): String =
        "Hi $greeting\n\n" +
            "Please find attached my invoice for $months.\n\n" +
            "Any questions please let me know.\n" +
            "See you soon.\n" +
            "Thanks $ownerName."

    fun forClient(client: Client, visitDates: List<LocalDate>, ownerName: String, today: LocalDate = LocalDate.now()): String =
        text(greetingName(client), monthsLabel(visitDates, today), ownerName)

    /**
     * The message with a link to the invoice instead of an attachment, for
     * WhatsApp and texts: "Please find attached my invoice for December." reads
     * "Here's my invoice for December:" with the link under it. A message
     * written by hand keeps its words, with the link added at the end.
     */
    fun withLink(message: String, url: String): String {
        val attached = Regex("""Please find attached my invoice( for [^.\n]+)?\.""")
        val match = attached.find(message)
        return if (match != null) {
            message.replaceRange(match.range, "Here's my invoice${match.groupValues[1]}:\n$url")
        } else {
            message.trimEnd() + "\n\nYour invoice: $url"
        }
    }
}

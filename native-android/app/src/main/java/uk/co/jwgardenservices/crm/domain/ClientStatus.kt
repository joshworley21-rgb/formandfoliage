package uk.co.jwgardenservices.crm.domain

import uk.co.jwgardenservices.crm.data.model.Client
import uk.co.jwgardenservices.crm.data.model.Invoice
import uk.co.jwgardenservices.crm.data.model.ScheduledJob
import uk.co.jwgardenservices.crm.data.model.Visit
import java.time.LocalDate

/** What a client card shows at a glance: last visit, next booking, money owed. */
data class ClientStatus(val lastVisit: LocalDate?, val nextJob: LocalDate?, val owed: Double)

enum class ClientSort(val label: String) { Name("A–Z"), Owes("Owes"), Recent("Recent"), Next("Next booked") }

object ClientStatuses {

    fun of(
        clients: List<Client>,
        visits: List<Visit>,
        jobs: List<ScheduledJob>,
        invoices: List<Invoice>,
        today: LocalDate,
    ): Map<String, ClientStatus> {
        val last = visits.filter { !it.missed }.groupBy { it.clientId }
            .mapValues { (_, rows) -> rows.mapNotNull { parseDate(it.visitDate) }.maxOrNull() }
        val next = jobs.filter { it.status == "scheduled" }.groupBy { it.clientId }
            .mapValues { (_, rows) ->
                rows.mapNotNull { parseTimestamp(it.startsAt)?.localDate() }.filter { !it.isBefore(today) }.minOrNull()
            }
        val owed = invoices.filter { it.status != "paid" && it.status != "draft" && it.total > 0 }
            .groupBy { it.clientId }.mapValues { (_, rows) -> rows.sumOf { it.balance } }
        return clients.associate { it.id to ClientStatus(last[it.id], next[it.id], owed[it.id] ?: 0.0) }
    }

    fun sort(clients: List<Client>, statuses: Map<String, ClientStatus>, by: ClientSort): List<Client> = when (by) {
        ClientSort.Name -> clients.sortedBy { it.name.lowercase() }
        ClientSort.Owes -> clients.sortedWith(compareByDescending<Client> { statuses[it.id]?.owed ?: 0.0 }.thenBy { it.name.lowercase() })
        ClientSort.Recent -> clients.sortedWith(compareByDescending<Client> { statuses[it.id]?.lastVisit ?: LocalDate.MIN }.thenBy { it.name.lowercase() })
        ClientSort.Next -> clients.sortedWith(compareBy<Client> { statuses[it.id]?.nextJob ?: LocalDate.MAX }.thenBy { it.name.lowercase() })
    }

    /** "Last 21 Nov · Next Tue 2 Dec" for the card; null when there is nothing yet. */
    fun line(status: ClientStatus?, today: LocalDate): String? {
        status ?: return null
        val parts = listOfNotNull(
            status.lastVisit?.let { "Last ${short(it, today)}" },
            status.nextJob?.let { "Next ${short(it, today)}" },
        )
        return parts.joinToString(" · ").ifEmpty { null }
    }

    private fun short(date: LocalDate, today: LocalDate): String = when (date) {
        today -> "today"
        today.plusDays(1) -> "tomorrow"
        today.minusDays(1) -> "yesterday"
        else -> if (date.year == today.year) date.formatDayMonth() else date.formatDayMonthYear()
    }
}

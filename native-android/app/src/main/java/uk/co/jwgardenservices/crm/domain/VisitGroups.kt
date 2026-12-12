package uk.co.jwgardenservices.crm.domain

import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import uk.co.jwgardenservices.crm.data.model.Invoice
import uk.co.jwgardenservices.crm.data.model.Visit

/**
 * How the Visits list is grouped: by month (the history), by client (what
 * each garden is owed for), or by invoice (what went on which bill, with
 * unbilled work at the top).
 */
enum class VisitGrouping(val label: String) { Month("Month"), Client("Client"), Invoice("Invoice") }

data class VisitGroup(
    val key: String,
    val title: String,
    /** "£270 · 4 visits · 12 hrs" */
    val summary: String,
    /** A short status for an invoice group ("Draft", "Sent", "Paid"); null otherwise. */
    val status: String?,
    val visits: List<Visit>,
)

object VisitGroups {
    private val MONTH = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.UK)

    fun group(
        visits: List<Visit>,
        by: VisitGrouping,
        clientNames: Map<String, String>,
        invoices: List<Invoice>,
    ): List<VisitGroup> {
        val newestFirst = visits.sortedByDescending { it.visitDate }
        return when (by) {
            VisitGrouping.Month -> newestFirst.groupBy { it.visitDate.take(7) }.map { (month, rows) ->
                val title = runCatching { YearMonth.parse(month).format(MONTH) }.getOrDefault(month)
                VisitGroup("month-$month", title, summary(rows), null, rows)
            }

            VisitGrouping.Client -> newestFirst.groupBy { it.clientId }
                .map { (clientId, rows) ->
                    VisitGroup(
                        key = "client-$clientId",
                        title = clientNames[clientId] ?: "Client",
                        summary = summary(rows),
                        status = rows.count { isUnbilled(it) }.takeIf { it > 0 }?.let { "$it unbilled" },
                        visits = rows,
                    )
                }
                // Clients with unbilled work first, then by name.
                .sortedWith(compareBy<VisitGroup>({ it.status == null }, { it.title.lowercase(Locale.UK) }))

            VisitGrouping.Invoice -> {
                val byId = invoices.associateBy { it.id }
                val unbilled = newestFirst.filter { isUnbilled(it) }
                val missed = newestFirst.filter { it.missed && it.invoiceId == null }
                val onInvoices = newestFirst.filter { it.invoiceId != null }
                    .groupBy { it.invoiceId!! }
                    .map { (invoiceId, rows) ->
                        val invoice = byId[invoiceId]
                        val who = clientNames[invoice?.clientId ?: rows.first().clientId] ?: "Client"
                        val sortDate = invoice?.issueDate ?: rows.first().visitDate
                        sortDate to VisitGroup(
                            key = "invoice-$invoiceId",
                            title = listOfNotNull(invoice?.number, who).joinToString(" · "),
                            summary = summary(rows),
                            status = invoice?.status?.replaceFirstChar { it.uppercase() } ?: "Invoiced",
                            visits = rows,
                        )
                    }
                    .sortedByDescending { it.first }
                    .map { it.second }
                // Billed long ago with no invoice id (older records) still need a home.
                val billedLoose = newestFirst.filter { it.invoiceId == null && it.billed && !it.missed }
                buildList {
                    if (unbilled.isNotEmpty()) add(VisitGroup("unbilled", "Not invoiced yet", summary(unbilled), "Unbilled", unbilled))
                    addAll(onInvoices)
                    if (billedLoose.isNotEmpty()) add(VisitGroup("billed-loose", "Invoiced earlier", summary(billedLoose), null, billedLoose))
                    if (missed.isNotEmpty()) add(VisitGroup("missed", "Missed visits", "${missed.size} ${plural(missed.size, "visit")}", null, missed))
                }
            }
        }
    }

    /**
     * A group's visits put together by client, for one card per client:
     * the client seen most recently first, each client's visits newest first.
     */
    fun byClient(visits: List<Visit>): List<List<Visit>> =
        visits.sortedByDescending { it.visitDate }.groupBy { it.clientId }.values.toList()

    fun isUnbilled(visit: Visit): Boolean = !visit.billed && visit.invoiceId == null && !visit.missed

    fun summary(rows: List<Visit>): String {
        val worked = rows.filter { !it.missed }
        val hours = worked.sumOf { it.hours }
        return listOfNotNull(
            money(worked.sumOf { it.amount }),
            "${rows.size} ${plural(rows.size, "visit")}",
            if (hours > 0) hoursLabel(hours) else null,
        ).joinToString(" · ")
    }

    private fun plural(n: Int, word: String) = if (n == 1) word else "${word}s"
}

package uk.co.jwgardenservices.crm.domain

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import uk.co.jwgardenservices.crm.data.model.ScheduledJob
import uk.co.jwgardenservices.crm.data.model.Visit

/** The end-of-month invoicing nudge: when it fires and what it says. */
object MonthEnd {

    /** The last Monday–Friday of the month (bank holidays aside). */
    fun lastWorkingDay(date: LocalDate): LocalDate {
        var day = date.with(TemporalAdjusters.lastDayOfMonth())
        while (day.dayOfWeek == DayOfWeek.SATURDAY || day.dayOfWeek == DayOfWeek.SUNDAY) day = day.minusDays(1)
        return day
    }

    fun isLastWorkingDay(date: LocalDate): Boolean = date == lastWorkingDay(date)

    /** "4 clients have unbilled work, £1,240.00", or null with nothing to bill. */
    fun headline(clientCount: Int, total: Double): String? {
        if (clientCount == 0 || total <= 0) return null
        return "Month end: ${if (clientCount == 1) "1 client has" else "$clientCount clients have"} unbilled work, ${money(total)}"
    }

    /** One client's month-end invoice: the visits it bills and their total. */
    data class Draft(val clientId: String, val visitIds: List<String>, val total: Double)

    /**
     * What the month-end run drafts. Clients with a booked job still to mark
     * are [heldBack]: drafting them now would leave that work off the invoice.
     */
    data class Plan(val drafts: List<Draft>, val heldBack: List<String>) {
        val total: Double get() = drafts.sumOf { it.total }
    }

    /** The visits Ready to bill shows: logged, not missed, on no invoice yet. */
    fun billable(visits: List<Visit>): List<Visit> =
        visits.filter { !it.billed && it.invoiceId == null && !it.missed && !it.id.startsWith("local-") }

    fun plan(visits: List<Visit>, jobsToMark: List<ScheduledJob>): Plan {
        val unmarked = jobsToMark.map { it.clientId }.toSet()
        val groups = billable(visits)
            .groupBy { it.clientId }
            .map { (clientId, rows) ->
                Draft(clientId, rows.sortedBy { it.visitDate }.map { it.id }, rows.sumOf { it.amount })
            }
            .filter { it.total > 0 }
            .sortedByDescending { it.total }
        val (held, ready) = groups.partition { it.clientId in unmarked }
        return Plan(drafts = ready, heldBack = held.map { it.clientId })
    }

    /** "5 invoices drafted, £1,240.00", or null when nothing was drafted. */
    fun draftedHeadline(count: Int, total: Double): String? {
        if (count == 0) return null
        return "Month end: ${if (count == 1) "1 invoice" else "$count invoices"} drafted, ${money(total)}"
    }
}

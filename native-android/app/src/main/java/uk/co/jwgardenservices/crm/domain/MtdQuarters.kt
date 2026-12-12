package uk.co.jwgardenservices.crm.domain

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import uk.co.jwgardenservices.crm.data.model.Invoice
import uk.co.jwgardenservices.crm.data.model.RunningCost
import uk.co.jwgardenservices.crm.data.model.Visit

/**
 * The tax year in the four Making Tax Digital quarters (6 Apr–5 Jul, 6 Jul–5 Oct,
 * 6 Oct–5 Jan, 6 Jan–5 Apr), on the cash basis: income when an invoice was
 * paid, costs when they were spent. The same figures a quarterly update
 * through Monzo Business asks for, so the two can be checked against each other.
 */
object MtdQuarters {

    data class Quarter(
        val number: Int,
        val start: LocalDate,
        val end: LocalDate,
        /** The update is due by the 7th of the month after the quarter ends. */
        val due: LocalDate,
        val income: Double,
        val materials: Double,
        val runningCosts: Double,
        val oneOffs: Double,
    ) {
        val expenses: Double get() = round2(materials + runningCosts + oneOffs)
        val profit: Double get() = round2(income - expenses)
    }

    fun quarters(
        invoices: List<Invoice>,
        visits: List<Visit>,
        costs: List<RunningCost>,
        today: LocalDate = LocalDate.now(),
    ): List<Quarter> {
        val year = ukTaxYearContaining(today)
        val yearDays = ChronoUnit.DAYS.between(year.start, year.end) + 1
        val annualRecurring = costs.annualRunningCosts()
        return (0 until 4).map { i ->
            val start = year.start.plusMonths(3L * i)
            val end = year.start.plusMonths(3L * (i + 1)).minusDays(1)
            val within = { d: LocalDate? -> d != null && !d.isBefore(start) && !d.isAfter(end) }
            val income = invoices
                .filter { it.status == "paid" && within(parseDate(it.paidAt?.take(10))) }
                .sumOf { it.subtotal.coerceAtLeast(0.0) }
            val materials = visits
                .filter { !it.missed && within(parseDate(it.visitDate)) }
                .sumOf { it.materialsCost.coerceAtLeast(0.0) }
            // The quarter under way counts running costs only up to today, like its income.
            val countTo = if (!today.isBefore(start) && today.isBefore(end)) today else end
            val days = (ChronoUnit.DAYS.between(start, countTo) + 1).coerceAtLeast(0)
            Quarter(
                number = i + 1,
                start = start,
                end = end,
                due = end.plusMonths(1).withDayOfMonth(7),
                income = round2(income),
                materials = round2(materials),
                runningCosts = round2(annualRecurring * days / yearDays),
                oneOffs = costs.oneOffsBetween(start, end),
            )
        }
    }

    /** The quarter [today] falls in. */
    fun current(quarters: List<Quarter>, today: LocalDate = LocalDate.now()): Quarter? =
        quarters.firstOrNull { !today.isBefore(it.start) && !today.isAfter(it.end) }
}

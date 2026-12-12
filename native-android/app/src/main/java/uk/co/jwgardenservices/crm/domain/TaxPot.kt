package uk.co.jwgardenservices.crm.domain

import uk.co.jwgardenservices.crm.data.model.Invoice
import uk.co.jwgardenservices.crm.data.model.Visit
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * The tax pot worked out from profit, not a flat percentage: invoices in the
 * order they were issued this tax year, each less the materials on its visits,
 * with the running costs spread over the year. Each invoice's "save for tax"
 * is the extra tax it adds on top of the profit before it — nothing while the
 * year is under the £12,570 allowance, then 26p a pound, then 42p.
 * England/Wales/NI rates, no other income. Pure, so it is tested.
 */
object TaxPot {

    data class Result(
        /** Per invoice id: what to put aside from it. */
        val perInvoice: Map<String, Double>,
        /** Profit so far this tax year (after materials and running costs to date). */
        val profitToDate: Double,
        val estimateToDate: SelfAssessmentEstimate,
        /** Profit and tax if the rest of the year goes the same way; null too early to say. */
        val projectedProfit: Double?,
        val projectedTax: Double?,
        /** Half of the projected bill: what a payment on account would add in January. */
        val paymentOnAccount: Double?,
        /** The year's tax as a % of its profit, when known: what each invoice sets aside. */
        val ratePercent: Double? = null,
    )

    /**
     * [expectedAnnualProfit]: the owner's own figure for the year (most of the
     * year's work may predate the app). With it — or, failing that, once the
     * year can be projected — every invoice sets aside the same share: the
     * year's tax divided by the year's profit, so the allowance is spread
     * over the year rather than used up by the first invoices.
     */
    fun work(
        invoices: List<Invoice>,
        visits: List<Visit>,
        annualRunningCosts: Double,
        today: LocalDate = LocalDate.now(),
        expectedAnnualProfit: Double? = null,
        /** One-off expenses: each comes off profit from the day it was paid. */
        oneOffs: List<uk.co.jwgardenservices.crm.data.model.RunningCost> = emptyList(),
    ): Result {
        val year = ukTaxYearContaining(today)
        val yearDays = ChronoUnit.DAYS.between(year.start, year.end).toDouble() + 1
        fun costsTo(day: LocalDate): Double {
            val elapsed = (ChronoUnit.DAYS.between(year.start, day) + 1).coerceIn(0, yearDays.toLong())
            return annualRunningCosts.coerceAtLeast(0.0) * elapsed / yearDays + oneOffs.oneOffsBetween(year.start, day)
        }
        val materialsByInvoice = visits.filter { !it.missed && it.invoiceId != null }
            .groupBy { it.invoiceId!! }
            .mapValues { (_, v) -> v.sumOf { it.materialsCost.coerceAtLeast(0.0) } }

        val inYear = invoices
            .filter { it.status != "draft" }
            .mapNotNull { inv -> parseDate(inv.issueDate)?.let { it to inv } }
            .filter { (d, _) -> !d.isBefore(year.start) && !d.isAfter(year.end) }
            .sortedWith(compareBy({ it.first }, { it.second.number }))

        var invoiced = 0.0
        var materials = 0.0
        var taxBefore = 0.0
        val per = LinkedHashMap<String, Double>()
        for ((day, invoice) in inYear) {
            invoiced += invoice.subtotal.coerceAtLeast(0.0)
            materials += materialsByInvoice[invoice.id] ?: 0.0
            val profit = invoiced - materials - costsTo(day)
            val taxNow = estimateSelfAssessmentTax(profit).total
            per[invoice.id] = round2((taxNow - taxBefore).coerceAtLeast(0.0))
            taxBefore = maxOf(taxBefore, taxNow)
        }
        val profitToDate = round2(invoiced - materials - costsTo(today))

        val elapsed = (ChronoUnit.DAYS.between(year.start, today) + 1).toDouble()
        val fraction = elapsed / yearDays
        // The year: the owner's figure, else projected (not under two months in).
        val projectedProfit = expectedAnnualProfit?.takeIf { it > 0 }?.let { round2(it) }
            ?: if (fraction >= 2.0 / 12.0 && invoiced > 0) round2(profitToDate / fraction) else null
        val projectedTax = projectedProfit?.let { estimateSelfAssessmentTax(it).total }
        val poa = projectedTax?.takeIf { it > 1000.0 }?.let { round2(it / 2.0) }

        // With a year to go on: the same share from every invoice.
        val rate = if (projectedProfit != null && projectedProfit > 0 && projectedTax != null) projectedTax / projectedProfit else null
        val perInvoice = if (rate != null) {
            inYear.associate { (_, inv) ->
                val profit = (inv.subtotal - (materialsByInvoice[inv.id] ?: 0.0)).coerceAtLeast(0.0)
                inv.id to round2(profit * rate)
            }
        } else {
            per
        }
        val estimate = if (rate != null) {
            // So far: this year's profit in the app at the year's rate, split as the year's bill is.
            val full = estimateSelfAssessmentTax(projectedProfit!!)
            val share = if (projectedProfit > 0) profitToDate.coerceAtLeast(0.0) / projectedProfit else 0.0
            SelfAssessmentEstimate(round2(profitToDate), round2(full.incomeTax * share), round2(full.class4 * share))
        } else {
            estimateSelfAssessmentTax(profitToDate)
        }
        return Result(perInvoice, profitToDate, estimate, projectedProfit, projectedTax, poa, rate?.let { round2(it * 100) })
    }
}

package uk.co.jwgardenservices.crm.domain

import uk.co.jwgardenservices.crm.data.model.Invoice
import uk.co.jwgardenservices.crm.data.model.Visit
import java.time.LocalDate

/**
 * The flat tax pot: a set percentage (26% by default) of each invoice —
 * of its profit after the job expenses logged on its visits (materials,
 * plants, skip hire…), or of the whole invoice if the owner prefers.
 *
 * Money goes into the pot when the invoice is paid (cash comes in, then a
 * share goes aside), counted in the tax year it was paid. Unpaid invoices
 * show what they will add. Payments on account already made to HMRC this
 * year come out of what should still be in the pot. Pure, so it is tested.
 */
object FlatTaxPot {

    enum class Basis { AfterExpenses, FullInvoice }

    data class Line(
        val invoiceId: String,
        /** What the percentage is taken from: profit after expenses, or the net invoice. */
        val base: Double,
        /** Job expenses on the invoice's visits (shown, and taken off for AfterExpenses). */
        val expenses: Double,
        val toSave: Double,
        val paid: Boolean,
    )

    data class Result(
        val lines: Map<String, Line>,
        /** From invoices paid this tax year. */
        val savedFromPaid: Double,
        val paidCount: Int,
        /** What unpaid (sent) invoices will add when paid. */
        val waitingOnUnpaid: Double,
        val unpaidCount: Int,
        /** Payments on account already made to HMRC for this tax year. */
        val paymentsOnAccount: Double,
        /** Saved, less what has already gone to HMRC: what the pot should hold now. */
        val shouldHoldNow: Double,
    )

    fun work(
        invoices: List<Invoice>,
        visits: List<Visit>,
        ratePercent: Double,
        basis: Basis,
        paymentsOnAccount: Double = 0.0,
        today: LocalDate = LocalDate.now(),
    ): Result {
        val year = ukTaxYearContaining(today)
        fun inYear(d: LocalDate?) = d != null && !d.isBefore(year.start) && !d.isAfter(year.end)
        val expensesByInvoice = visits.filter { !it.missed && it.invoiceId != null }
            .groupBy { it.invoiceId!! }
            .mapValues { (_, v) -> round2(v.sumOf { it.materialsCost.coerceAtLeast(0.0) }) }
        val rate = ratePercent.coerceIn(0.0, 90.0) / 100.0

        val lines = invoices.filter { it.status != "draft" && it.status != "cancelled" }.associate { inv ->
            val net = inv.subtotal.coerceAtLeast(0.0)
            val expenses = (expensesByInvoice[inv.id] ?: 0.0).coerceAtMost(net)
            val base = if (basis == Basis.AfterExpenses) round2(net - expenses) else round2(net)
            inv.id to Line(inv.id, base, expenses, round2(base * rate), inv.status == "paid")
        }
        // Paid this tax year (by the day it was paid; the issue date if that wasn't recorded).
        val paid = invoices.filter { inv ->
            inv.status == "paid" && inYear(parseTimestamp(inv.paidAt)?.let { it.atZone(java.time.ZoneId.systemDefault()).toLocalDate() } ?: parseDate(inv.issueDate))
        }
        val unpaid = invoices.filter { it.status == "sent" }
        val saved = round2(paid.sumOf { lines[it.id]?.toSave ?: 0.0 })
        val waiting = round2(unpaid.sumOf { lines[it.id]?.toSave ?: 0.0 })
        val poa = round2(paymentsOnAccount.coerceAtLeast(0.0))
        return Result(lines, saved, paid.size, waiting, unpaid.size, poa, round2(saved - poa))
    }
}

package uk.co.jwgardenservices.crm.domain

/**
 * What's left of a week's or month's work once tax is put aside, by the same
 * rule as the tax pot in Settings → Tax, so the two never disagree about what
 * is taken. A guide to what can be spent, not the final bill. Pure, so it is
 * tested.
 */
object AfterTax {

    /** What the percentage is taken from. */
    enum class Basis { FullInvoice, AfterMaterials, Profit }

    data class Rule(val ratePercent: Double, val basis: Basis)

    data class Figures(
        val tax: Double,
        /** The work done, less the tax. */
        val revenue: Double,
        /** The profit, less the tax. */
        val profit: Double,
    )

    /** The owner's choices in Settings → Tax; null when there is no tax to take off. */
    fun rule(
        fromProfit: Boolean,
        flatRatePercent: Double,
        fullInvoice: Boolean,
        pot: () -> TaxPot.Result,
    ): Rule? {
        val rule = if (fromProfit) {
            val year = pot()
            // Too early in the year to project: the rate on what's been earned so far.
            Rule(year.ratePercent ?: year.estimateToDate.effectiveRate, Basis.Profit)
        } else {
            Rule(flatRatePercent.coerceIn(0.0, 90.0), if (fullInvoice) Basis.FullInvoice else Basis.AfterMaterials)
        }
        return rule.takeIf { it.ratePercent > 0.0 }
    }

    /**
     * [profit] is the figure already on screen. It may also have the owner's own
     * labour cost taken off; that isn't an expense for tax, so it isn't used here.
     */
    fun work(rule: Rule, income: Double, materials: Double, runningCosts: Double, profit: Double): Figures {
        val base = when (rule.basis) {
            Basis.FullInvoice -> income
            Basis.AfterMaterials -> income - materials
            Basis.Profit -> income - materials - runningCosts
        }.coerceAtLeast(0.0)
        val tax = round2(base * rule.ratePercent / 100.0)
        return Figures(tax = tax, revenue = round2(income - tax), profit = round2(profit - tax))
    }
}

fun BusinessSnapshot.afterTax(rule: AfterTax.Rule): AfterTax.Figures =
    AfterTax.work(rule, monthIncome, monthMaterials, monthlyCosts, netProfit)

package uk.co.jwgardenservices.crm.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AfterTaxTest {
    private fun pot(rate: Double?, estimate: SelfAssessmentEstimate = estimateSelfAssessmentTax(0.0)) =
        TaxPot.Result(emptyMap(), estimate.profit, estimate, null, null, null, rate)

    private fun work(basis: AfterTax.Basis, rate: Double = 26.0, profit: Double = 700.0) =
        AfterTax.work(AfterTax.Rule(rate, basis), income = 1000.0, materials = 100.0, runningCosts = 200.0, profit = profit)

    @Test fun `each way of setting tax aside takes it from the right figure`() {
        assertEquals(AfterTax.Figures(260.0, 740.0, 440.0), work(AfterTax.Basis.FullInvoice))
        assertEquals(AfterTax.Figures(234.0, 766.0, 466.0), work(AfterTax.Basis.AfterMaterials))
        assertEquals(AfterTax.Figures(182.0, 818.0, 518.0), work(AfterTax.Basis.Profit))
    }

    @Test fun `the owner's own labour cost doesn't change the tax`() {
        assertEquals(182.0, work(AfterTax.Basis.Profit, profit = 300.0).tax, 0.001)
    }

    @Test fun `a month at a loss has no tax to take off`() {
        val f = AfterTax.work(AfterTax.Rule(26.0, AfterTax.Basis.Profit), 100.0, 0.0, 300.0, -200.0)
        assertEquals(AfterTax.Figures(0.0, 100.0, -200.0), f)
    }

    @Test fun `the rule follows the tax settings`() {
        assertEquals(AfterTax.Rule(26.0, AfterTax.Basis.AfterMaterials), AfterTax.rule(false, 26.0, false) { pot(null) })
        assertEquals(AfterTax.Rule(30.0, AfterTax.Basis.FullInvoice), AfterTax.rule(false, 30.0, true) { pot(null) })
        assertEquals(AfterTax.Rule(14.5, AfterTax.Basis.Profit), AfterTax.rule(true, 26.0, false) { pot(14.5) })
        assertNull(AfterTax.rule(false, 0.0, false) { pot(null) })
        // Under the tax-free allowance, and too early to project the year.
        assertNull(AfterTax.rule(true, 26.0, false) { pot(null, estimateSelfAssessmentTax(5_000.0)) })
    }
}

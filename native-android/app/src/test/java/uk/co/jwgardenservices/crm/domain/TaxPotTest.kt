package uk.co.jwgardenservices.crm.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import uk.co.jwgardenservices.crm.data.model.Invoice
import uk.co.jwgardenservices.crm.data.model.Visit
import java.time.LocalDate

class TaxPotTest {
    private fun inv(id: String, date: String, net: Double, status: String = "sent") =
        Invoice(id = id, userId = "u", clientId = "c", number = id, issueDate = date, subtotal = net, total = net, status = status)

    @Test
    fun bandsMatchTheResearchedFigures() {
        assertEquals(1931.80, estimateSelfAssessmentTax(20_000.0).total, 0.01)
        assertEquals(9802.0, estimateSelfAssessmentTax(50_270.0).total, 0.01)
        // Over £100k the allowance tapers: at £125,140 it is gone.
        val atTop = estimateSelfAssessmentTax(125_140.0)
        assertEquals(125_140.0 * 0.0 + 37_700 * 0.20 + (125_140 - 50_270) * 0.40 + 12_570 * 0.40, atTop.incomeTax, 1.0)
    }

    @Test
    fun nothingToSaveUnderTheAllowanceThen26p() {
        // Too early in the year to project (and no expected profit): each
        // invoice gets the tax it adds on top of the profit before it.
        val today = LocalDate.of(2026, 5, 30)
        val pot = TaxPot.work(
            listOf(
                inv("a", "2026-04-10", 10_000.0),
                inv("b", "2026-04-20", 5_000.0), // crosses £12,570: 2,430 taxed at 26%
                inv("c", "2026-05-01", 1_000.0), // all at 26%
                inv("d", "2026-05-02", 900.0, status = "draft"), // drafts don't count
            ),
            emptyList(),
            annualRunningCosts = 0.0,
            today = today,
        )
        assertEquals(0.0, pot.perInvoice.getValue("a"), 0.01)
        assertEquals(631.80, pot.perInvoice.getValue("b"), 0.01)
        assertEquals(260.0, pot.perInvoice.getValue("c"), 0.01)
        assertNull(pot.perInvoice["d"])
        assertEquals(pot.estimateToDate.total, pot.perInvoice.values.sum(), 0.02)
    }

    @Test
    fun materialsAndRunningCostsComeOffProfit() {
        val today = LocalDate.of(2027, 4, 5) // last day of the 2026/27 year: all running costs counted
        val visits = listOf(Visit(id = "v", userId = "u", clientId = "c", visitDate = "2026-09-01", materialsCost = 2_000.0, invoiceId = "a"))
        val pot = TaxPot.work(listOf(inv("a", "2026-09-02", 30_000.0)), visits, annualRunningCosts = 6_000.0, today = today)
        assertEquals(22_000.0, pot.profitToDate, 0.5)
        assertEquals(estimateSelfAssessmentTax(22_000.0).total, pot.estimateToDate.total, 0.5)
        assertEquals(pot.projectedTax!! / 2, pot.paymentOnAccount!!, 0.01)
    }

    @Test
    fun withAnExpectedYearEveryInvoiceSavesTheSameShare() {
        // £26,000 a year: £3,491.80 tax, 13.43% of profit, from every invoice.
        val pot = TaxPot.work(
            listOf(inv("a", "2026-11-29", 1_080.0), inv("b", "2026-11-30", 674.5)),
            emptyList(),
            annualRunningCosts = 0.0,
            today = LocalDate.of(2026, 11, 30),
            expectedAnnualProfit = 26_000.0,
        )
        assertEquals(13.43, pot.ratePercent!!, 0.01)
        assertEquals(145.04, pot.perInvoice.getValue("a"), 0.05)
        assertEquals(90.59, pot.perInvoice.getValue("b"), 0.05)
        assertEquals(3_491.80, pot.projectedTax!!, 0.01)
    }
}

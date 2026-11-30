package uk.co.jwgardenservices.crm.domain

import org.junit.Assert.assertEquals
import org.junit.Test
import uk.co.jwgardenservices.crm.data.model.Invoice
import uk.co.jwgardenservices.crm.data.model.Visit
import java.time.LocalDate

class FlatTaxPotTest {
    private val today = LocalDate.of(2026, 11, 30)
    private fun inv(id: String, net: Double, status: String, paidAt: String? = null, issued: String = "2026-11-20") =
        Invoice(id = id, userId = "u", clientId = "c", number = id, issueDate = issued, subtotal = net, total = net, status = status, paidAt = paidAt)
    private fun visit(invoice: String, materials: Double) =
        Visit(id = "v-$invoice-$materials", userId = "u", clientId = "c", visitDate = "2026-11-19", materialsCost = materials, invoiceId = invoice)

    @Test
    fun takenFromProfitAfterJobExpenses() {
        // Hazel: £674.50 with £62 of plants → 26% of £612.50.
        val pot = FlatTaxPot.work(listOf(inv("hazel", 674.5, "sent")), listOf(visit("hazel", 62.0)), 26.0, FlatTaxPot.Basis.AfterExpenses, today = today)
        val line = pot.lines.getValue("hazel")
        assertEquals(612.5, line.base, 0.001)
        assertEquals(62.0, line.expenses, 0.001)
        assertEquals(159.25, line.toSave, 0.001)
    }

    @Test
    fun noExpensesIsTheWholeInvoiceAndFullInvoiceIgnoresExpenses() {
        val none = FlatTaxPot.work(listOf(inv("lg", 1080.0, "sent")), emptyList(), 26.0, FlatTaxPot.Basis.AfterExpenses, today = today)
        assertEquals(280.80, none.lines.getValue("lg").toSave, 0.001)
        val full = FlatTaxPot.work(listOf(inv("hazel", 674.5, "sent")), listOf(visit("hazel", 62.0)), 26.0, FlatTaxPot.Basis.FullInvoice, today = today)
        assertEquals(175.37, full.lines.getValue("hazel").toSave, 0.001)
    }

    @Test
    fun onlyPaidInvoicesFillThePotAndPaymentsOnAccountComeOff() {
        val pot = FlatTaxPot.work(
            listOf(
                inv("a", 1000.0, "paid", paidAt = "2026-11-25T10:00:00Z"),
                inv("b", 500.0, "paid", paidAt = "2026-04-01T10:00:00Z", issued = "2026-03-20"), // paid last tax year
                inv("c", 400.0, "sent"),
                inv("d", 300.0, "draft"),
            ),
            emptyList(),
            26.0,
            FlatTaxPot.Basis.AfterExpenses,
            paymentsOnAccount = 100.0,
            today = today,
        )
        assertEquals(260.0, pot.savedFromPaid, 0.001)
        assertEquals(1, pot.paidCount)
        assertEquals(104.0, pot.waitingOnUnpaid, 0.001)
        assertEquals(1, pot.unpaidCount)
        assertEquals(160.0, pot.shouldHoldNow, 0.001) // 260 saved − 100 already paid to HMRC
    }
}

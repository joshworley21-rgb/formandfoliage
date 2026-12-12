package uk.co.jwgardenservices.crm.domain

import org.junit.Assert.assertEquals
import org.junit.Test
import uk.co.jwgardenservices.crm.data.model.Invoice
import uk.co.jwgardenservices.crm.data.model.RunningCost
import java.time.LocalDate

class OneOffCostsTest {
    private fun cost(amount: Double, frequency: String, spentOn: String? = null) =
        RunningCost(id = "$amount$frequency$spentOn", userId = "u", name = "x", amount = amount, frequency = frequency, spentOn = spentOn)

    @Test
    fun oneOffsAreNotPartOfTheMonthlyFigure() {
        val costs = listOf(cost(100.0, "monthly"), cost(600.0, "one_off", "2026-10-01"))
        assertEquals(100.0, costs.monthlyRunningCosts(), 0.001)
        assertEquals(600.0, costs.oneOffsBetween(LocalDate.of(2026, 4, 6), LocalDate.of(2027, 4, 5)), 0.001)
        assertEquals(0.0, costs.oneOffsBetween(LocalDate.of(2025, 4, 6), LocalDate.of(2026, 4, 5)), 0.001)
    }

    @Test
    fun aOneOffComesOffProfitFromTheDayItWasPaid() {
        val invoice = Invoice(id = "a", userId = "u", clientId = "c", number = "1", issueDate = "2026-11-01", subtotal = 20_000.0, total = 20_000.0, status = "sent")
        val mower = listOf(cost(1_000.0, "one_off", "2026-10-15"))
        val today = LocalDate.of(2026, 11, 30)
        val without = TaxPot.work(listOf(invoice), emptyList(), 0.0, today)
        val with = TaxPot.work(listOf(invoice), emptyList(), 0.0, today, oneOffs = mower)
        assertEquals(without.profitToDate - 1_000.0, with.profitToDate, 0.01)
    }
}

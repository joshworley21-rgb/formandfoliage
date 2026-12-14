package uk.co.jwgardenservices.crm.domain

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.co.jwgardenservices.crm.data.model.Invoice
import uk.co.jwgardenservices.crm.data.model.RunningCost
import uk.co.jwgardenservices.crm.data.model.ScheduledJob
import uk.co.jwgardenservices.crm.data.model.Visit

class MonthEndAndQuartersTest {
    @Test
    fun `the last working day skips the weekend`() {
        // 31 Jan 2027 is a Sunday.
        assertEquals(LocalDate.of(2027, 1, 29), MonthEnd.lastWorkingDay(LocalDate.of(2027, 1, 3)))
        assertTrue(MonthEnd.isLastWorkingDay(LocalDate.of(2026, 12, 31)))
        assertFalse(MonthEnd.isLastWorkingDay(LocalDate.of(2026, 12, 30)))
    }

    @Test
    fun `the nudge says who and how much, or nothing`() {
        assertEquals("Month end: 4 clients have unbilled work, £1,240.00", MonthEnd.headline(4, 1240.0))
        assertEquals("Month end: 1 client has unbilled work, £70.00", MonthEnd.headline(1, 70.0))
        assertNull(MonthEnd.headline(0, 0.0))
    }

    private fun visit(id: String, client: String, amount: Double, date: String = "2026-12-10", billed: Boolean = false, invoice: String? = null, missed: Boolean = false) =
        Visit(id = id, userId = "u", clientId = client, visitDate = date, amount = amount, billed = billed, invoiceId = invoice, missed = missed)

    @Test
    fun `month end drafts one invoice per client from unbilled visits, biggest first`() {
        val plan = MonthEnd.plan(
            visits = listOf(
                visit("a2", "smith", 40.0, date = "2026-12-20"),
                visit("a1", "smith", 40.0, date = "2026-12-06"),
                visit("b1", "jones", 120.0),
                visit("x1", "jones", 50.0, billed = true),
                visit("x2", "jones", 50.0, invoice = "inv"),
                visit("x3", "brown", 30.0, missed = true),
                visit("x4", "green", 0.0),
            ),
            jobsToMark = emptyList(),
        )
        assertEquals(listOf("jones", "smith"), plan.drafts.map { it.clientId })
        assertEquals(listOf("a1", "a2"), plan.drafts[1].visitIds)
        assertEquals(200.0, plan.total, 0.001)
        assertTrue(plan.heldBack.isEmpty())
    }

    @Test
    fun `a client with a job still to mark is held back`() {
        val job = ScheduledJob(id = "j", userId = "u", clientId = "smith", startsAt = "2026-12-31T09:00:00Z")
        val plan = MonthEnd.plan(listOf(visit("a", "smith", 40.0), visit("b", "jones", 60.0)), listOf(job))
        assertEquals(listOf("jones"), plan.drafts.map { it.clientId })
        assertEquals(listOf("smith"), plan.heldBack)
    }

    @Test
    fun `the drafted headline counts invoices`() {
        assertEquals("Month end: 5 invoices drafted, £1,240.00", MonthEnd.draftedHeadline(5, 1240.0))
        assertEquals("Month end: 1 invoice drafted, £70.00", MonthEnd.draftedHeadline(1, 70.0))
        assertNull(MonthEnd.draftedHeadline(0, 0.0))
    }

    private val today = LocalDate.of(2026, 12, 2)

    @Test
    fun `four MTD quarters with their due dates`() {
        val q = MtdQuarters.quarters(emptyList(), emptyList(), emptyList(), today)
        assertEquals(listOf("2026-04-06", "2026-07-06", "2026-10-06", "2027-01-06"), q.map { it.start.toString() })
        assertEquals(listOf("2026-07-05", "2026-10-05", "2027-01-05", "2027-04-05"), q.map { it.end.toString() })
        assertEquals(LocalDate.of(2027, 2, 7), q[2].due)
        assertEquals(3, MtdQuarters.current(q, today)?.number)
    }

    @Test
    fun `cash basis income, materials and costs land in their quarter`() {
        val invoices = listOf(
            Invoice(id = "a", userId = "u", clientId = "c", number = "1", issueDate = "2026-09-28", subtotal = 500.0, status = "paid", paidAt = "2026-10-10T09:00:00Z"),
            Invoice(id = "b", userId = "u", clientId = "c", number = "2", issueDate = "2026-11-01", subtotal = 300.0, status = "sent"),
        )
        val visits = listOf(Visit(id = "v", userId = "u", clientId = "c", visitDate = "2026-11-05", materialsCost = 62.0))
        val costs = listOf(
            RunningCost(id = "r", userId = "u", name = "Van", amount = 365.0, frequency = "annual"),
            RunningCost(id = "o", userId = "u", name = "Mower", amount = 250.0, frequency = "one_off", spentOn = "2026-11-20"),
        )
        val q3 = MtdQuarters.quarters(invoices, visits, costs, today)[2]
        assertEquals(500.0, q3.income, 0.0) // paid in October; the sent one isn't income yet
        assertEquals(62.0, q3.materials, 0.0)
        assertEquals(250.0, q3.oneOffs, 0.0)
        assertEquals(58.0, q3.runningCosts, 1.0) // 6 Oct to 2 Dec so far: 58 days of £365 a year
        assertEquals(round2(500.0 - q3.expenses), q3.profit, 0.0)
    }
}

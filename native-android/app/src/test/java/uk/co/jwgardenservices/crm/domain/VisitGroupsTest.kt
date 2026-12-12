package uk.co.jwgardenservices.crm.domain

import org.junit.Assert.assertEquals
import org.junit.Test
import uk.co.jwgardenservices.crm.data.model.Invoice
import uk.co.jwgardenservices.crm.data.model.Visit

class VisitGroupsTest {
    private fun visit(id: String, client: String, date: String, amount: Double = 60.0, invoice: String? = null, missed: Boolean = false) =
        Visit(id = id, userId = "u", clientId = client, visitDate = date, hours = 2.0, amount = amount,
            billed = invoice != null, invoiceId = invoice, missed = missed)

    private val names = mapOf("lg" to "Louisa and George", "hz" to "Hazel")
    private val invoices = listOf(
        Invoice(id = "i1", userId = "u", clientId = "lg", number = "JW-0012", issueDate = "2026-11-29", status = "draft"),
    )
    private val visits = listOf(
        visit("a", "lg", "2026-11-05", invoice = "i1"),
        visit("b", "lg", "2026-11-12", invoice = "i1"),
        visit("c", "hz", "2026-11-20"),
        visit("d", "hz", "2026-10-30"),
        visit("e", "lg", "2026-11-26", missed = true),
    )

    @Test
    fun `by month, newest first, with totals`() {
        val groups = VisitGroups.group(visits, VisitGrouping.Month, names, invoices)
        assertEquals(listOf("November 2026", "October 2026"), groups.map { it.title })
        assertEquals("£180.00 · 4 visits · 6 h", groups[0].summary)
    }

    @Test
    fun `by client, the ones with unbilled work first`() {
        val groups = VisitGroups.group(visits, VisitGrouping.Client, names, invoices)
        assertEquals(listOf("Hazel", "Louisa and George"), groups.map { it.title })
        assertEquals("2 unbilled", groups[0].status)
        assertEquals(null, groups[1].status)
        assertEquals(listOf("c", "d"), groups[0].visits.map { it.id })
    }

    @Test
    fun `by invoice, unbilled first, then each invoice, then missed`() {
        val groups = VisitGroups.group(visits, VisitGrouping.Invoice, names, invoices)
        assertEquals(listOf("Not invoiced yet", "JW-0012 · Louisa and George", "Missed visits"), groups.map { it.title })
        assertEquals("Draft", groups[1].status)
        assertEquals(listOf("b", "a"), groups[1].visits.map { it.id })
    }

    @Test
    fun `within a month, visits are put together by client`() {
        val november = VisitGroups.group(visits, VisitGrouping.Month, names, invoices)[0]
        val cards = VisitGroups.byClient(november.visits)
        assertEquals(listOf(listOf("e", "b", "a"), listOf("c")), cards.map { rows -> rows.map { it.id } })
    }
}

package uk.co.jwgardenservices.crm.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import uk.co.jwgardenservices.crm.voice.OneOffInvoiceRequests.Item

class OneOffInvoiceRequestsTest {
    private fun parse(text: String) = OneOffInvoiceRequests.parse(text)

    @Test
    fun `an amount and what it's for`() {
        assertEquals(listOf(Item("Fencing", 1.0, 450.0)), parse("Invoice Peter £450 for fencing"))
        assertEquals(listOf(Item("Delivery", 1.0, 80.0)), parse("charge Hazel 80 quid for the delivery"))
        assertEquals(listOf(Item("Hedge trimming", 1.0, 120.0)), parse("Can you raise a one-off invoice for Dan and Amy, £120 for hedge trimming"))
    }

    @Test
    fun `several items, with a quantity at a price each`() {
        assertEquals(
            listOf(Item("Fence panels", 6.0, 45.0), Item("Waste removal", 1.0, 60.0)),
            parse("bill Peter 6 fence panels at £45 each and £60 for waste removal"),
        )
        assertEquals(
            listOf(Item("Turf", 1.0, 300.0), Item("Topsoil", 1.0, 1250.5)),
            parse("invoice Peter £300 for turf and £1,250.50 for topsoil"),
        )
    }

    @Test
    fun `the price can come after what it's for`() {
        assertEquals(listOf(Item("Fence", 1.0, 300.0)), parse("raise an invoice for Dan and Amy for the fence £300"))
    }

    @Test
    fun `billing visits, owing questions and draft additions are not one-off invoices`() {
        assertNull(parse("Raise an invoice for Peter"))
        assertNull(parse("Has Peter paid his £140 invoice?"))
        assertNull(parse("How much does Peter owe"))
        assertNull(parse("Add £62 for plants to Hazel's invoice"))
        assertNull(parse("How much is a bulk bag of bark"))
    }

    @Test
    fun `it is classed as raising an invoice`() {
        assertEquals(SpokenIntent.RaiseInvoice, IntentRules.classify("Invoice Peter £450 for fencing").intent)
        assertEquals(SpokenIntent.RaiseInvoice, IntentRules.classify("bill Peter 6 fence panels at £45 each").intent)
    }

    @Test
    fun `the read-back names each item`() {
        val items = parse("bill Peter 6 fence panels at £45 each and £60 for waste removal")!!
        assertEquals(330.0, OneOffInvoiceRequests.total(items), 0.0)
        assertEquals("Fence panels, 6 at £45, Waste removal £60", OneOffInvoiceRequests.describe(items) { "£${it.toInt()}" })
    }
}

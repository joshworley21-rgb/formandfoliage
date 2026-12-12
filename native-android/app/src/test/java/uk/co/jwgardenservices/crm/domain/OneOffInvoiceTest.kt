package uk.co.jwgardenservices.crm.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.co.jwgardenservices.crm.data.model.OneOffLine

class OneOffInvoiceTest {
    private val fence = OneOffInvoice.Row("Fence panels fitted", "6", "45")
    private val waste = OneOffInvoice.Row("Waste removal", "1", "£60")

    @Test
    fun `typed rows become lines dated the day of the work`() {
        val input = OneOffInvoice.input("c4", listOf(fence, waste, OneOffInvoice.Row()), "2026-12-01", "2026-12-15", "  ")
        assertEquals(
            listOf(
                OneOffLine("Fence panels fitted", 6.0, 45.0, "2026-12-01"),
                OneOffLine("Waste removal", 1.0, 60.0, "2026-12-01"),
            ),
            input.lines,
        )
        assertTrue(input.visitIds.isEmpty())
        assertEquals("2026-12-15", input.dueDate)
        assertEquals(null, input.notes)
    }

    @Test
    fun `the total multiplies out each line`() {
        assertEquals(330.0, OneOffInvoice.subtotal(listOf(fence, waste)), 0.0)
        assertEquals(1250.5, OneOffInvoice.amount("£1,250.50")!!, 0.0)
    }

    @Test
    fun `a half filled line holds the invoice back and is pointed out`() {
        val half = OneOffInvoice.Row("Turf", "1", "")
        assertEquals(listOf(1), OneOffInvoice.unfinished(listOf(fence, half)))
        assertFalse(OneOffInvoice.canCreate("c4", listOf(fence, half)))
        assertTrue(OneOffInvoice.canCreate("c4", listOf(fence, OneOffInvoice.Row())))
    }

    @Test
    fun `no client, no lines or nothing owed cannot be created`() {
        assertFalse(OneOffInvoice.canCreate("", listOf(fence)))
        assertFalse(OneOffInvoice.canCreate("c4", listOf(OneOffInvoice.Row())))
        assertFalse(OneOffInvoice.canCreate("c4", listOf(OneOffInvoice.Row("Free advice", "1", "0"))))
        assertFalse(OneOffInvoice.canCreate("c4", listOf(OneOffInvoice.Row("Turf", "0", "10"))))
    }
}

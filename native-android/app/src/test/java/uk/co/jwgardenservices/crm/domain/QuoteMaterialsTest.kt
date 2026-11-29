package uk.co.jwgardenservices.crm.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import uk.co.jwgardenservices.crm.data.prices.SupplierPrice

class QuoteMaterialsTest {

    @Test
    fun readsQuantityItemAndClient() {
        assertEquals(QuoteMaterials.Request(8.0, "oak sleepers", "smith"), QuoteMaterials.parse("Add 8 oak sleepers to the Smith quote"))
        assertEquals(QuoteMaterials.Request(2.0, "bulk bags of bark", "mrs jones"), QuoteMaterials.parse("put two bulk bags of bark on Mrs Jones's quote"))
        assertEquals(QuoteMaterials.Request(12.0, "fence posts", "smiths"), QuoteMaterials.parse("add a dozen fence posts to the quote for the Smiths"))
        assertEquals(QuoteMaterials.Request(3.0, "pea gravel", "parker"), QuoteMaterials.parse("add 3 x pea gravel to the Parker quote."))
        assertNull(QuoteMaterials.parse("add a visit for the Smiths"))
        assertNull(QuoteMaterials.parse("quote the Smiths £300 for the hedge"))
    }

    @Test
    fun pricesWithMarkupAndVat() {
        val sleeper = SupplierPrice("ORSSF", "New Oak Railway Sleeper", "2.4m", "Landscaping", 36.95, 30.79, "p", 0L)
        assertEquals(44.34, QuoteMaterials.unitPrice(sleeper, 20.0, vatRegistered = false), 0.001)
        assertEquals(36.95, QuoteMaterials.unitPrice(sleeper, 20.0, vatRegistered = true), 0.001)
        assertEquals("New Oak Railway Sleeper 2.4m", QuoteMaterials.description(sleeper))
    }
}

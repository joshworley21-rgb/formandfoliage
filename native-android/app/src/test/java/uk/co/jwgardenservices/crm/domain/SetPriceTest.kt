package uk.co.jwgardenservices.crm.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SetPriceTest {
    private fun input(mode: PayMode, rate: String, hours: String = "3", materials: String = "0") =
        VisitMoneyInput(locked = false, missed = false, payMode = mode, hours = hours, materials = materials, rate = rate, days = "1")

    @Test
    fun `a set price is the work's figure whatever the hours`() {
        assertEquals(150.0, visitAmount(input(PayMode.SET_PRICE, "150", hours = "3")), 0.0)
        assertEquals(150.0, visitAmount(input(PayMode.SET_PRICE, "150", hours = "5")), 0.0)
        assertEquals(212.0, visitAmount(input(PayMode.SET_PRICE, "150", materials = "62")), 0.0)
        assertEquals(105.0, visitAmount(input(PayMode.HOURLY, "35", hours = "3")), 0.0)
    }

    @Test
    fun `a visit priced by hand opens on set price with its figure`() {
        val hourly = BillingSource("hourly", 35.0, 0.0)
        assertEquals(PayMode.SET_PRICE to 150.0, startingPrice(212.0, 62.0, 3.0, hourly))
        // Priced from the rate: opens as normal.
        assertNull(startingPrice(167.0, 62.0, 3.0, hourly))
        assertNull(startingPrice(0.0, 0.0, 0.0, hourly))
    }
}

package uk.co.jwgardenservices.crm.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SiteTimeTest {
    private val min = 60_000L

    @Test
    fun `time on site rounds to the nearest quarter hour`() {
        assertEquals(1.75, SiteTime.hours(0, 110 * min)!!, 0.0)
        assertEquals(2.0, SiteTime.hours(0, 113 * min)!!, 0.0)
        assertEquals(0.25, SiteTime.hours(0, 12 * min)!!, 0.0)
    }

    @Test
    fun `driving past or a missing end is not a visit`() {
        assertNull(SiteTime.hours(0, 5 * min))
        assertNull(SiteTime.hours(null, 60 * min))
        assertNull(SiteTime.hours(10 * min, null))
        assertNull(SiteTime.hours(60 * min, 30 * min))
    }

    @Test
    fun `labels read like a person would say them`() {
        assertEquals("1h 50m", SiteTime.label(0, 110 * min))
        assertEquals("45m", SiteTime.label(0, 45 * min))
        assertEquals("2h", SiteTime.label(0, 120 * min))
    }
}

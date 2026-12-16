package uk.co.jwgardenservices.crm.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SprayTest {
    @Test
    fun `calm dry mild day is good`() {
        assertEquals(Spray.Good, sprayFor(DayRain(10, 0.0, highC = 14, windMph = 5, gustMph = 12)))
    }

    @Test
    fun `breezy or showery is marginal`() {
        assertEquals(Spray.Marginal, sprayFor(DayRain(10, 0.0, highC = 14, windMph = 10, gustMph = 15)))
        assertEquals(Spray.Marginal, sprayFor(DayRain(45, 0.5, highC = 14, windMph = 5)))
    }

    @Test
    fun `wet, windy, frosty or hot is poor`() {
        assertEquals(Spray.Poor, sprayFor(DayRain(90, 6.0, highC = 12, windMph = 4)))
        assertEquals(Spray.Poor, sprayFor(DayRain(10, 0.0, highC = 12, windMph = 18)))
        assertEquals(Spray.Poor, sprayFor(DayRain(10, 0.0, highC = 12, windMph = 8, gustMph = 30)))
        assertEquals(Spray.Poor, sprayFor(DayRain(10, 0.0, highC = 3, windMph = 3)))
        assertEquals(Spray.Poor, sprayFor(DayRain(10, 0.0, highC = 29, windMph = 3)))
    }

    @Test
    fun `no wind in the forecast means no guide`() {
        assertNull(sprayFor(DayRain(10, 0.0, highC = 12)))
    }
}

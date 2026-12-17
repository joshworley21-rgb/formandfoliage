package uk.co.jwgardenservices.crm.domain

import java.time.DayOfWeek
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.co.jwgardenservices.crm.data.model.Client
import uk.co.jwgardenservices.crm.data.model.Settings

class WorkingWeekTest {
    private val settings = Settings(userId = "u", workingDays = "1,2,4,5", dayStart = "8:00")
    private val hazel = Client(id = "c1", userId = "u", name = "Hazel Brooks", preferredStart = "13:00")

    @Test
    fun daysParseAndFallBack() {
        assertEquals(setOf(DayOfWeek.MONDAY, DayOfWeek.FRIDAY), WorkingWeek.parseDays("1,5"))
        assertEquals(WorkingWeek.DEFAULT_DAYS, WorkingWeek.parseDays(""))
        assertEquals(WorkingWeek.DEFAULT_DAYS, WorkingWeek.parseDays("9,x"))
        assertEquals("1,3,5", WorkingWeek.encodeDays(setOf(DayOfWeek.FRIDAY, DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY)))
    }

    @Test
    fun timesAreTidied() {
        assertEquals("08:30", WorkingWeek.cleanTime("8:30"))
        assertNull(WorkingWeek.cleanTime(""))
        assertNull(WorkingWeek.cleanTime("24:00"))
        assertEquals("08:00", WorkingWeek.start(settings))
        assertEquals("09:00", WorkingWeek.start(null))
    }

    @Test
    fun newBookingsStartAtTheClientsTimeOrTheOwners() {
        assertEquals("13:00", WorkingWeek.defaultTime(settings, hazel))
        assertEquals("08:00", WorkingWeek.defaultTime(settings, hazel.copy(preferredStart = "")))
    }

    @Test
    fun warnsAboutDaysOffAndFarFromPreferredTimes() {
        val wednesday = LocalDate.of(2026, 12, 23)
        val monday = LocalDate.of(2026, 12, 21)
        assertTrue(WorkingWeek.warnings(settings, hazel, wednesday, "13:00").contains("Wednesday is a day off."))
        assertTrue(WorkingWeek.warnings(settings, hazel, monday, "08:00").contains("Hazel prefers 13:00."))
        assertTrue(WorkingWeek.warnings(settings, hazel, monday, "12:00").isEmpty())
    }
}

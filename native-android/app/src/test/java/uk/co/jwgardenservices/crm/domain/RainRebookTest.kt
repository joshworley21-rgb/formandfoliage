package uk.co.jwgardenservices.crm.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class RainRebookTest {
    private val thu = LocalDate.of(2026, 12, 17)

    @Test
    fun `suggests the next dry day, else the next weekday`() {
        val forecast = mapOf(
            thu to DayRain(90, 8.0),
            thu.plusDays(1) to DayRain(80, 5.0),
            thu.plusDays(2) to DayRain(10, 0.0),
        )
        assertEquals(thu.plusDays(2), RainRebook.suggest(thu, forecast))
        // Friday wet with nothing known after: Monday, not Saturday.
        val fri = LocalDate.of(2026, 12, 18)
        assertEquals(LocalDate.of(2026, 12, 21), RainRebook.suggest(fri, mapOf(fri to DayRain(90, 8.0))))
    }

    @Test
    fun `a visit stays to move until it is moved, then to tell until told`() {
        val row = RainRebook.Row("j", "Sarah", "09:00", thu, moved = false, told = false, hasPhone = true)
        assertEquals(RainRebook.Step.ToMove, row.step)
        assertEquals(RainRebook.Step.ToTell, row.copy(moved = true).step)
        assertEquals(RainRebook.Step.Done, row.copy(moved = true, told = true).step)
        // No number to text: nothing more the app can do once it's moved.
        assertEquals(RainRebook.Step.Done, row.copy(moved = true, hasPhone = false).step)
    }

    @Test
    fun `summary counts what is left`() {
        val a = RainRebook.Row("a", "A", "", thu, moved = false, told = false, hasPhone = true)
        val b = RainRebook.Row("b", "B", "", thu, moved = true, told = false, hasPhone = true)
        assertEquals("1 to move · 1 to tell", RainRebook.summary(listOf(a, b)))
        assertEquals("All rebooked and told", RainRebook.summary(listOf(b.copy(told = true))))
    }

    @Test
    fun `message names both days and the time`() {
        val text = RainRebook.message("Sarah", thu, thu.plusDays(2), "09:00")
        assertTrue(text, text.startsWith("Hi Sarah, rain is forecast for Thu 17 Dec"))
        assertTrue(text, text.contains("Sat 19 Dec at 09:00"))
    }
}

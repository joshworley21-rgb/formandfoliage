package uk.co.jwgardenservices.crm.domain

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class RunToWeekdayTest {
    private val zone = ZoneId.of("Europe/London")
    private fun at(y: Int, m: Int, d: Int, h: Int = 9) = ZonedDateTime.of(y, m, d, h, 0, 0, 0, zone).toInstant()
    // A weekly Tuesday run: 1, 8, 15 Dec 2026 at nine.
    private val run = listOf(
        SeriesJob("a", at(2026, 12, 1), "scheduled"),
        SeriesJob("b", at(2026, 12, 8), "scheduled"),
        SeriesJob("c", at(2026, 12, 15, 10), "scheduled"),
    )
    private fun days(list: List<RetimedVisit>) = list.map { it.startsAt.atZone(zone).toLocalDate() }

    @Test
    fun tuesdaysToThursdaysKeepsSpacingAndTimes() {
        val moved = shiftedToWeekday(run, DayOfWeek.THURSDAY, LocalDate.of(2026, 11, 30), zone)
        assertEquals(listOf(LocalDate.of(2026, 12, 3), LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 17)), days(moved))
        assertEquals(10, moved[2].startsAt.atZone(zone).hour) // each keeps its own time
    }

    @Test
    fun earlierDayGoesBackUnlessThatIsAlreadyPast() {
        // Tue 1 Dec → Mon 30 Nov is fine on 30 Nov…
        assertEquals(LocalDate.of(2026, 11, 30), days(shiftedToWeekday(run, DayOfWeek.MONDAY, LocalDate.of(2026, 11, 30), zone)).first())
        // …but if today is Tue 1 Dec, Monday has gone: the next Monday instead.
        assertEquals(LocalDate.of(2026, 12, 7), days(shiftedToWeekday(run, DayOfWeek.MONDAY, LocalDate.of(2026, 12, 1), zone)).first())
    }
}

package uk.co.jwgardenservices.crm.domain

import java.time.DayOfWeek
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.co.jwgardenservices.crm.data.model.Client
import uk.co.jwgardenservices.crm.data.model.ScheduledJob

class RotaBookingTest {
    private val today = LocalDate.of(2026, 12, 2)
    private val clients = listOf(
        Client(id = "p", userId = "u", name = "Peter"),
        Client(id = "d", userId = "u", name = "Dan And Amy"),
        Client(id = "l", userId = "u", name = "Louisa and George"),
        Client(id = "h", userId = "u", name = "Hazel"),
    )
    private val jobs = listOf(
        ScheduledJob(id = "j1", userId = "u", clientId = "l", startsAt = "2026-12-09T09:00:00Z"),
        ScheduledJob(id = "j2", userId = "u", clientId = "h", startsAt = "2026-11-20T09:00:00Z", status = "done"),
    )

    @Test
    fun `with nothing typed, those not on the rota yet`() {
        val names = RotaBooking.suggestions(clients, jobs, "", today).map { it.client.name }
        assertEquals(listOf("Dan And Amy", "Hazel", "Peter"), names)
    }

    @Test
    fun `typing matches any word of the name, starts first`() {
        assertEquals(listOf("Dan And Amy"), RotaBooking.suggestions(clients, jobs, "amy", today).map { it.client.name })
        val g = RotaBooking.suggestions(clients, jobs, "geo", today)
        assertEquals("Louisa and George", g.single().client.name)
        assertTrue(g.single().onRota)
    }

    @Test
    fun `a typed name that is already a client is found`() {
        assertEquals("p", RotaBooking.exactMatch(clients, " peter ")?.id)
        assertNull(RotaBooking.exactMatch(clients, "Pete"))
    }

    @Test
    fun `the last visit of a run`() {
        assertEquals(LocalDate.of(2027, 5, 5), RotaBooking.lastVisit(today, Frequency.FORTNIGHTLY, 12))
        assertEquals(today, RotaBooking.lastVisit(today, Frequency.WEEKLY, 1))
    }

    @Test
    fun `moving a run says what changes`() {
        val tue = LocalDate.of(2026, 12, 1)
        assertEquals(DayOfWeek.THURSDAY, RotaBooking.runMove(tue, "09:00", tue.plusDays(2), "09:00").weekday)
        val later = RotaBooking.runMove(tue, "09:00", tue, "10:30")
        assertNull(later.weekday)
        assertTrue(later.changes)
        assertFalse(RotaBooking.runMove(tue, "09:00", tue.plusWeeks(1), "09:00").changes)
    }
}

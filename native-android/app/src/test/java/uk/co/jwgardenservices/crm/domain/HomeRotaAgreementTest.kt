package uk.co.jwgardenservices.crm.domain

import org.junit.Assert.assertEquals
import org.junit.Test
import uk.co.jwgardenservices.crm.data.model.Client
import uk.co.jwgardenservices.crm.data.model.ScheduledJob
import uk.co.jwgardenservices.crm.data.model.Visit
import java.time.LocalDate
import java.time.ZoneId

/** Home's "done + booked" and the Rota's Week totals are the same sum, so they must agree. */
class HomeRotaAgreementTest {
    private val monday = LocalDate.of(2026, 11, 23)
    private fun at(day: LocalDate, hour: Int) = day.atTime(hour, 0).atZone(ZoneId.systemDefault()).toOffsetDateTime().toString()

    @Test
    fun doneAndBookedAddUpToTheWeekTotal() {
        val clients = listOf(
            Client(id = "a", userId = "u", name = "A", hourlyRate = 30.0),
            Client(id = "b", userId = "u", name = "B", billingMode = "fixed", fixedPrice = 120.0),
        )
        val visits = listOf(
            Visit(id = "v1", userId = "u", clientId = "a", visitDate = "2026-11-24", hours = 4.0, amount = 120.0),
            Visit(id = "v2", userId = "u", clientId = "a", visitDate = "2026-11-25", hours = 1.0, amount = 0.0, missed = true),
        )
        val jobs = listOf(
            // Logged already: linked to v1, so not counted twice.
            ScheduledJob(id = "j1", userId = "u", clientId = "a", startsAt = at(monday.plusDays(1), 9), durationMinutes = 240, status = "done", visitId = "v1"),
            ScheduledJob(id = "j2", userId = "u", clientId = "b", startsAt = at(monday.plusDays(6), 14), durationMinutes = 120),
            ScheduledJob(id = "j3", userId = "u", clientId = "a", startsAt = at(monday.plusDays(5), 9), durationMinutes = 120),
        )
        val totals = rotaWeekTotals(monday, monday.plusDays(6), visits, jobs, clients, labourRate = 0.0, weeklyOverheads = 0.0)
        assertEquals(120.0, totals.visitIncome, 0.0)
        assertEquals(180.0, totals.scheduledIncome, 0.0) // £120 fixed + 2 h × £30
        assertEquals(totals.visitIncome + totals.scheduledIncome, totals.income, 0.001)
        assertEquals(300.0, totals.income, 0.0)
    }
}

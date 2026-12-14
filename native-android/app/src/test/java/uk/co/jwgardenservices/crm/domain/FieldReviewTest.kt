package uk.co.jwgardenservices.crm.domain

import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test
import uk.co.jwgardenservices.crm.data.model.*

class FieldReviewTest {
    private val day = LocalDate.of(2026, 12, 14)
    private val visit = Visit("v", "u", "c", day.toString(), hours = 2.0, amount = 100.0, materialsCost = 10.0)
    private val job = ScheduledJob("j", "u", "c", startsAt = "2026-12-14T08:00:00Z", durationMinutes = 120)

    @Test fun deductsJourneyAndLabourAndSkipsMissedWork() {
        val r = gardenResults(listOf(Client("c", "u", "Test")),
            listOf(visit, visit.copy(missed = true)), day, 10.0, 30, 5.0).single()
        assertEquals(24.0, r.hourly, 0.001)
        assertEquals(1, r.visits)
    }

    @Test fun rainMovesDoNotOverlap() {
        val rows = dryAlternatives(listOf(job, job.copy(id = "k")),
            mapOf(day to DayRain(90, 7.0), day.plusDays(1) to DayRain(0, 0.0)), day, ZoneOffset.UTC)
        assertEquals(day.plusDays(1).atTime(8, 0), rows.first().second)
        assertEquals(day.plusDays(1).atTime(10, 15), rows.last().second)
    }

    @Test fun unknownWeatherDoesNotCountAsDry() {
        assertNull(dryAlternatives(listOf(job), mapOf(day to DayRain(90, 7.0)), day, ZoneOffset.UTC).single().second)
    }

    @Test fun gapsRespectExistingJobsAndBuffers() {
        assertEquals(day.atTime(10, 15), diaryGaps(listOf(job), day, 1, ZoneOffset.UTC).single().start)
    }

    @Test fun outstandingUsesRemainingPounds() {
        val invoice = Invoice("i", "u", "c", "123", day.toString(), total = 110.0, received = 40.0, status = "sent")
        assertEquals(70.0, invoice.balance, 0.001)
        assertEquals(0.0, invoice.copy(status = "paid").balance, 0.001)
    }

    @Test fun billingUsesTheSamePeriodAndIncludesOneOffCosts() {
        val snapshot = buildBusinessSnapshot(emptyList(), listOf(visit, visit.copy(visitDate = "2026-10-01")),
            emptyList(), emptyList(), listOf(RunningCost("r", "u", "Tool", amount = 12.0,
                frequency = "one_off", spentOn = day.toString())), today = day)
        assertEquals(100.0, snapshot.monthUnbilled, 0.001)
        assertEquals(200.0, snapshot.unbilledTotal, 0.001)
        assertEquals(78.0, snapshot.netProfit, 0.001)
    }
}

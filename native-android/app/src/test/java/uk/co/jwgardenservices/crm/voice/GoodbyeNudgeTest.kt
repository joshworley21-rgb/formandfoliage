package uk.co.jwgardenservices.crm.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.co.jwgardenservices.crm.data.model.Client
import uk.co.jwgardenservices.crm.data.model.Invoice
import uk.co.jwgardenservices.crm.data.model.ScheduledJob
import java.time.ZoneId
import java.time.ZonedDateTime

class GoodbyeNudgeTest {
    private val zone = ZoneId.of("Europe/London")
    private val clients = listOf(Client(id = "c1", userId = "u", name = "Mrs Jones"), Client(id = "c2", userId = "u", name = "Simon"))

    private fun at(hour: Int) = ZonedDateTime.of(2026, 11, 27, hour, 0, 0, 0, zone).toInstant()
    private fun job(id: String, hour: Int, status: String = "scheduled") =
        ScheduledJob(id = id, userId = "u", clientId = "c2", startsAt = at(hour).toString(), status = status)
    private fun invoice(id: String, due: String, total: Double, status: String = "sent") =
        Invoice(id = id, userId = "u", clientId = "c1", number = "INV-$id", issueDate = "2026-10-01", dueDate = due, total = total, status = status)

    @Test
    fun unmarkedJobsLateInTheDay() {
        val nudge = GoodbyeNudge.pick(listOf(job("a", 9), job("b", 11), job("c", 13, "done")), emptyList(), clients, at(16), zone)
        assertEquals(GoodbyeNudge.Nudge.Unmarked(2), nudge)
        assertTrue(nudge!!.line, nudge.line.contains("two of today's jobs aren't"))
    }

    @Test
    fun noUnmarkedNudgeInTheMorningOrForLaterJobs() {
        assertNull(GoodbyeNudge.pick(listOf(job("a", 9)), emptyList(), clients, at(11), zone))
        assertNull(GoodbyeNudge.pick(listOf(job("a", 18)), emptyList(), clients, at(16), zone))
    }

    @Test
    fun biggestOverdueInvoice() {
        val nudge = GoodbyeNudge.pick(
            emptyList(),
            listOf(
                invoice("1", "2026-11-10", 80.0),
                invoice("2", "2026-11-05", 240.0),
                invoice("3", "2026-11-25", 999.0), // only two days late
                invoice("4", "2026-10-01", 500.0, status = "paid"),
            ),
            clients, at(10), zone,
        ) as GoodbyeNudge.Nudge.Overdue
        assertEquals("2", nudge.invoiceId)
        assertTrue(nudge.line, nudge.line.contains("Mrs Jones' invoice for £240.00 is three weeks overdue"))
        assertTrue(nudge.reminderMessage, nudge.reminderMessage.contains("was due on 5 November"))
    }

    @Test
    fun nothingWorthSaying() {
        assertNull(GoodbyeNudge.pick(emptyList(), listOf(invoice("1", "2026-11-24", 80.0)), clients, at(10), zone))
    }

    @Test
    fun interruptionWords() {
        assertEquals(Interruption.Kind.Hush, Interruption.classify("Stop.", justInterrupted = false, answerPending = false))
        assertEquals(Interruption.Kind.Hush, Interruption.classify("ok got it", justInterrupted = true, answerPending = false))
        assertNull(Interruption.classify("ok", justInterrupted = false, answerPending = false))
        assertNull(Interruption.classify("ok", justInterrupted = true, answerPending = true))
        assertEquals(Interruption.Kind.Resume, Interruption.classify("Sorry, go on", justInterrupted = true, answerPending = false))
        assertNull(Interruption.classify("go on", justInterrupted = false, answerPending = false))
        assertNull(Interruption.classify("stop the Smith job", justInterrupted = true, answerPending = false))
    }
}

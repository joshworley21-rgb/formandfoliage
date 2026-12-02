package uk.co.jwgardenservices.crm.voice

import uk.co.jwgardenservices.crm.data.model.Client
import uk.co.jwgardenservices.crm.data.model.Invoice
import uk.co.jwgardenservices.crm.data.model.ScheduledJob
import uk.co.jwgardenservices.crm.domain.money
import uk.co.jwgardenservices.crm.domain.parseDate
import uk.co.jwgardenservices.crm.domain.parseTimestamp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * One thing worth mentioning as the owner says goodbye, the way a secretary
 * would catch you at the door: jobs from today not yet marked, or an invoice
 * well past due. At most one per call, and only when it matters. Pure, so it
 * is tested.
 */
object GoodbyeNudge {

    sealed interface Nudge {
        val line: String

        /** Today's earlier jobs still showing as booked. */
        data class Unmarked(val count: Int) : Nudge {
            override val line: String
                get() = "Before you go — " +
                    (if (count == 1) "one of today's jobs isn't" else "${words(count)} of today's jobs aren't") +
                    " marked yet. Want to run through " + (if (count == 1) "it" else "them") + " now?"
        }

        /** A sent invoice at least [OVERDUE_DAYS] past its due date. */
        data class Overdue(
            val invoiceId: String,
            val clientName: String,
            val number: String,
            val amount: Double,
            val daysLate: Long,
            val dueDate: LocalDate,
        ) : Nudge {
            override val line: String
                get() = "Before you go — ${possessive(clientName)} invoice for ${money(amount)} is " +
                    "${lateness(daysLate)} overdue. Want me to send a reminder?"

            /** The note that goes with the re-sent invoice. */
            val reminderMessage: String
                get() = "Just a friendly reminder that invoice $number for ${money(amount)} was due on " +
                    "${dueDate.dayOfMonth} ${dueDate.month.getDisplayName(java.time.format.TextStyle.FULL, Locale.UK)}. " +
                    "If you've already paid, thank you and please ignore this."
        }
    }

    const val OVERDUE_DAYS = 7L

    /** Unmarked jobs only count late in the day, once there is time to sort them. */
    const val UNMARKED_FROM_HOUR = 15

    fun pick(
        jobs: List<ScheduledJob>,
        invoices: List<Invoice>,
        clients: List<Client>,
        now: Instant,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Nudge? {
        val local = now.atZone(zone)
        val today = local.toLocalDate()
        if (local.hour >= UNMARKED_FROM_HOUR) {
            val unmarked = jobs.count { job ->
                job.status == "scheduled" &&
                    parseTimestamp(job.startsAt)?.let { it.isBefore(now) && it.atZone(zone).toLocalDate() == today } == true
            }
            if (unmarked > 0) return Nudge.Unmarked(unmarked)
        }
        val names = clients.associateBy { it.id }
        return invoices
            .filter { it.status == "sent" && it.total > 0 && !it.id.startsWith("local-") }
            .mapNotNull { invoice ->
                val due = parseDate(invoice.dueDate) ?: return@mapNotNull null
                val late = ChronoUnit.DAYS.between(due, today)
                if (late < OVERDUE_DAYS) return@mapNotNull null
                Nudge.Overdue(invoice.id, names[invoice.clientId]?.name ?: "a client", invoice.number, invoice.total, late, due)
            }
            // The biggest debt is the one worth the call.
            .maxByOrNull { it.amount }
    }

    private fun words(n: Int): String = listOf("no", "one", "two", "three", "four", "five", "six").getOrElse(n) { n.toString() }

    private fun possessive(name: String): String = if (name.endsWith("s")) "$name'" else "$name's"

    internal fun lateness(days: Long): String = when {
        days < 14 -> "over a week"
        days < 21 -> "two weeks"
        days < 28 -> "three weeks"
        days < 60 -> "over a month"
        else -> "${days / 30} months"
    }
}

/**
 * What a few words straight after the owner talked over a reply mean: "stop"
 * and "got it" mean be quiet; "go on" means carry on with what was said.
 */
object Interruption {
    enum class Kind { Hush, Resume }

    private val ALWAYS_HUSH = setOf(
        "stop", "stop talking", "stop it", "shush", "shh", "quiet", "be quiet", "enough", "that's enough",
        "thats enough", "ok stop", "okay stop", "alright stop", "stop stop",
    )
    private val HUSH_AFTER_BARGE = setOf(
        "got it", "ok", "okay", "alright", "all right", "yeah yeah", "i know", "fine", "ok got it",
        "okay got it", "yeah got it", "right", "right ok", "right okay", "cheers", "ta", "thanks",
    )
    private val RESUME_AFTER_BARGE = setOf(
        "go on", "carry on", "sorry go on", "sorry carry on", "continue", "keep going", "sorry",
        "what were you saying", "you were saying", "sorry what were you saying", "go ahead", "sorry go ahead",
    )

    /**
     * [justInterrupted]: the owner cut the last reply off moments ago.
     * [answerPending]: a question is waiting, where "ok" is a real yes.
     */
    fun classify(text: String, justInterrupted: Boolean, answerPending: Boolean): Kind? {
        val plain = text.lowercase(Locale.UK).replace("’", "'").replace(Regex("[^a-z' ]"), " ")
            .replace(Regex("\\s+"), " ").trim()
        if (plain in ALWAYS_HUSH) return Kind.Hush
        if (!justInterrupted) return null
        if (plain in RESUME_AFTER_BARGE) return Kind.Resume
        if (!answerPending && plain in HUSH_AFTER_BARGE) return Kind.Hush
        return null
    }
}

package uk.co.jwgardenservices.crm.domain

import java.time.LocalDate
import java.time.LocalTime
import java.util.Locale
import uk.co.jwgardenservices.crm.data.model.Client
import uk.co.jwgardenservices.crm.data.model.ScheduledJob

/** Picking who to book in, and what a move of a run will do. */
object RotaBooking {

    data class Suggestion(val client: Client, val onRota: Boolean)

    /**
     * Clients matching what's been typed (any word of the name starting with
     * it, or the name containing it), those not on the rota yet first, then
     * by name. With nothing typed, the ones not on the rota yet.
     */
    fun suggestions(
        clients: List<Client>,
        jobs: List<ScheduledJob>,
        query: String,
        today: LocalDate,
        limit: Int = 6,
    ): List<Suggestion> {
        val upcoming = jobs.filter { job ->
            job.status != "done" && job.status != "cancelled" &&
                (parseTimestamp(job.startsAt)?.localDate()?.let { !it.isBefore(today) } ?: false)
        }.map { it.clientId }.toSet()
        val q = query.trim().lowercase(Locale.UK)
        val matched = clients.filter { client ->
            val name = client.name.lowercase(Locale.UK)
            q.isEmpty() || name.contains(q) || name.split(Regex("[^a-z0-9]+")).any { it.startsWith(q) }
        }
        val list = matched
            .map { Suggestion(it, it.id in upcoming) }
            .filter { q.isNotEmpty() || !it.onRota }
            .sortedWith(
                compareBy<Suggestion>(
                    { q.isNotEmpty() && !it.client.name.lowercase(Locale.UK).startsWith(q) },
                    { it.onRota },
                    { it.client.name.lowercase(Locale.UK) },
                ),
            )
        return list.take(limit)
    }

    /** Whether the typed name is already a client, so "add as new" isn't offered twice. */
    fun exactMatch(clients: List<Client>, query: String): Client? =
        clients.firstOrNull { it.name.trim().equals(query.trim(), ignoreCase = true) }

    /** The day the last visit of a run lands on. */
    fun lastVisit(start: LocalDate, frequency: Frequency, visits: Int): LocalDate =
        step(start, frequency, (visits - 1).coerceAtLeast(0))

    /** What moving a run does: a new weekday, a new time, both, or nothing. */
    data class RunMove(val weekday: java.time.DayOfWeek?, val timeChanged: Boolean) {
        val changes: Boolean get() = weekday != null || timeChanged
    }

    fun runMove(from: LocalDate, fromTime: String, to: LocalDate, toTime: String): RunMove {
        val sameTime = runCatching { LocalTime.parse(fromTime) == LocalTime.parse(toTime) }.getOrDefault(fromTime == toTime)
        return RunMove(to.dayOfWeek.takeIf { it != from.dayOfWeek }, !sameTime)
    }
}

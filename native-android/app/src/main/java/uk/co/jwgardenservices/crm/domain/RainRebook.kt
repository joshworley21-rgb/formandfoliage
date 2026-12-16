package uk.co.jwgardenservices.crm.domain

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The rain-day rebooking list: every visit booked on a wet day, where each one
 * is going, and who still needs telling. Moving a visit and telling the client
 * are separate steps, so a visit keeps its booking until a new date is saved,
 * and the list keeps showing a client until they've been messaged.
 */
object RainRebook {
    enum class Step { ToMove, ToTell, Done }

    data class Row(
        val jobId: String,
        val clientName: String,
        val time: String,
        /** The day it's on now: the wet day until it's moved. */
        val bookedOn: LocalDate,
        val moved: Boolean,
        val told: Boolean,
        val hasPhone: Boolean,
    ) {
        val step: Step get() = when {
            !moved -> Step.ToMove
            !told && hasPhone -> Step.ToTell
            else -> Step.Done
        }
    }

    private val day = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK)

    /** The date to suggest: the next dry day in the forecast, else the next weekday. */
    fun suggest(wet: LocalDate, forecast: Map<LocalDate, DayRain>): LocalDate =
        RainPlan.nextDryDay(wet, forecast) ?: generateSequence(wet.plusDays(1)) { it.plusDays(1) }
            .first { it.dayOfWeek.value <= 5 }

    /** The text to the client, for them to read and the owner to send. */
    fun message(firstName: String, wet: LocalDate, to: LocalDate, time: String): String {
        val hello = firstName.trim().ifBlank { "there" }
        val at = if (time.isBlank()) "" else " at $time"
        return "Hi $hello, rain is forecast for ${wet.format(day)}, so I've moved your garden visit to " +
            "${to.format(day)}$at. If that day doesn't suit, just let me know and I'll find another. Thanks"
    }

    /** "2 to move · 1 to tell" or "All rebooked and told". */
    fun summary(rows: List<Row>): String {
        val toMove = rows.count { it.step == Step.ToMove }
        val toTell = rows.count { it.step == Step.ToTell }
        if (toMove == 0 && toTell == 0) return "All rebooked and told"
        return listOfNotNull(
            "$toMove to move".takeIf { toMove > 0 },
            "$toTell to tell".takeIf { toTell > 0 },
        ).joinToString(" · ")
    }
}

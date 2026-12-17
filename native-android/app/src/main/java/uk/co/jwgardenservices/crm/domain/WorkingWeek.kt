package uk.co.jwgardenservices.crm.domain

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.TextStyle
import java.util.Locale
import uk.co.jwgardenservices.crm.data.model.Client
import uk.co.jwgardenservices.crm.data.model.Settings

/**
 * The owner's working week and a client's preferred start time, shared with
 * the team and the Telegram assistant through settings.working_days,
 * settings.day_start and clients.preferred_start.
 */
object WorkingWeek {
    val DEFAULT_DAYS: Set<DayOfWeek> = setOf(
        DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY,
        DayOfWeek.THURSDAY, DayOfWeek.FRIDAY, DayOfWeek.SATURDAY,
    )
    const val DEFAULT_START = "09:00"

    /** "1,2,3,4,5" -> Monday to Friday; anything unusable -> Monday to Saturday. */
    fun parseDays(raw: String?): Set<DayOfWeek> {
        val days = raw.orEmpty().split(",")
            .mapNotNull { it.trim().toIntOrNull() }
            .filter { it in 1..7 }
            .map { DayOfWeek.of(it) }
            .toSet()
        return days.ifEmpty { DEFAULT_DAYS }
    }

    fun encodeDays(days: Set<DayOfWeek>): String =
        days.map { it.value }.sorted().joinToString(",")

    /** "8:30" -> "08:30"; blank or nonsense -> null. */
    fun cleanTime(raw: String?): String? {
        val match = Regex("""^\s*(\d{1,2})[:.](\d{2})\s*$""").find(raw.orEmpty()) ?: return null
        val h = match.groupValues[1].toInt()
        val m = match.groupValues[2].toInt()
        if (h > 23 || m > 59) return null
        return "%02d:%02d".format(h, m)
    }

    fun days(settings: Settings?): Set<DayOfWeek> = parseDays(settings?.workingDays)

    fun start(settings: Settings?): String = cleanTime(settings?.dayStart) ?: DEFAULT_START

    fun preferredStart(client: Client?): String? = cleanTime(client?.preferredStart)

    /** The time a new booking for [client] should start at. */
    fun defaultTime(settings: Settings?, client: Client?): String =
        preferredStart(client) ?: start(settings)

    /**
     * Gentle warnings for a booking: a day off, or far from when the client
     * likes their visit. Empty when it all fits.
     */
    fun warnings(settings: Settings?, client: Client?, date: LocalDate?, time: String?): List<String> {
        val out = mutableListOf<String>()
        if (date != null && date.dayOfWeek !in days(settings)) {
            out += "${date.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.UK)} is a day off."
        }
        val wanted = preferredStart(client)
        val at = cleanTime(time)?.let { LocalTime.parse(it) }
        if (client != null && wanted != null && at != null) {
            val gap = kotlin.math.abs(at.toSecondOfDay() - LocalTime.parse(wanted).toSecondOfDay()) / 60
            if (gap >= 180) out += "${client.name.substringBefore(' ')} prefers $wanted."
        }
        return out
    }
}

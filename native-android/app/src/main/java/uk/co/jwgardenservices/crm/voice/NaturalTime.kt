package uk.co.jwgardenservices.crm.voice

import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

/**
 * When something is, said the way a person says it: "in about twenty
 * minutes", "at half past nine", "tomorrow at nine", "Thursday at two".
 * Pure, so it is tested.
 */
object NaturalTime {

    fun whenPhrase(starts: Instant, now: Instant, zone: ZoneId = ZoneId.systemDefault()): String {
        val minutes = Duration.between(now, starts).toMinutes()
        val day = starts.atZone(zone).toLocalDate()
        val today = now.atZone(zone).toLocalDate()
        val clock = clock(starts.atZone(zone).toLocalTime())
        return when {
            minutes in 0..4 -> "any minute now"
            minutes in 5..55 && day == today -> "in about ${roundedMinutes(minutes)}"
            day == today -> "at $clock"
            day == today.plusDays(1) -> "tomorrow at $clock"
            day.isBefore(today.plusDays(7)) -> "${day.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.UK)} at $clock"
            else -> "${day.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.UK)} the ${day.dayOfMonth}${suffix(day.dayOfMonth)} at $clock"
        }
    }

    /** "nine", "half past nine", "quarter to five", "ten past two", else digits. */
    fun clock(time: LocalTime): String {
        val hour = hourWord(time.hour)
        return when (time.minute) {
            0 -> hour
            5 -> "five past $hour"
            10 -> "ten past $hour"
            15 -> "quarter past $hour"
            20 -> "twenty past $hour"
            30 -> "half past $hour"
            40 -> "twenty to ${hourWord(time.hour + 1)}"
            45 -> "quarter to ${hourWord(time.hour + 1)}"
            50 -> "ten to ${hourWord(time.hour + 1)}"
            else -> {
                val h = (time.hour % 12).let { if (it == 0) 12 else it }
                "$h:${time.minute.toString().padStart(2, '0')}"
            }
        }
    }

    private fun roundedMinutes(minutes: Long): String {
        val rounded = ((minutes + 2) / 5 * 5).coerceAtLeast(5)
        return when (rounded) {
            5L -> "five minutes"
            10L -> "ten minutes"
            15L -> "a quarter of an hour"
            20L -> "twenty minutes"
            25L -> "twenty-five minutes"
            30L -> "half an hour"
            45L -> "three quarters of an hour"
            else -> "$rounded minutes"
        }
    }

    private fun hourWord(hour24: Int): String = listOf(
        "twelve", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven",
    )[((hour24 % 12) + 12) % 12]

    private fun suffix(day: Int): String = when {
        day in 11..13 -> "th"
        day % 10 == 1 -> "st"
        day % 10 == 2 -> "nd"
        day % 10 == 3 -> "rd"
        else -> "th"
    }
}

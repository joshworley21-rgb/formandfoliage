package uk.co.jwgardenservices.crm.domain

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/** The end-of-month invoicing nudge: when it fires and what it says. */
object MonthEnd {

    /** The last Monday–Friday of the month (bank holidays aside). */
    fun lastWorkingDay(date: LocalDate): LocalDate {
        var day = date.with(TemporalAdjusters.lastDayOfMonth())
        while (day.dayOfWeek == DayOfWeek.SATURDAY || day.dayOfWeek == DayOfWeek.SUNDAY) day = day.minusDays(1)
        return day
    }

    fun isLastWorkingDay(date: LocalDate): Boolean = date == lastWorkingDay(date)

    /** "4 clients have unbilled work, £1,240.00", or null with nothing to bill. */
    fun headline(clientCount: Int, total: Double): String? {
        if (clientCount == 0 || total <= 0) return null
        return "Month end: ${if (clientCount == 1) "1 client has" else "$clientCount clients have"} unbilled work, ${money(total)}"
    }
}

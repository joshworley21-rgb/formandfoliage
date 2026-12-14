package uk.co.jwgardenservices.crm.domain

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import uk.co.jwgardenservices.crm.data.model.Client
import uk.co.jwgardenservices.crm.data.model.ScheduledJob
import uk.co.jwgardenservices.crm.data.model.Visit

data class GardenResult(
    val client: Client, val hours: Double, val visits: Int, val contribution: Double,
    val time: Double, val last: LocalDate,
) {
    val hourly: Double get() = contribution / time
}

fun gardenResults(
    clients: List<Client>, visits: List<Visit>, today: LocalDate,
    labour: Double, minutes: Int = 0, journeyCost: Double = 0.0,
): List<GardenResult> {
    val customers = clients.associateBy { it.id }
    val start = today.minusDays(89)
    return visits.filter { v ->
        !v.missed && parseDate(v.visitDate)?.let { it in start..today } == true
    }.groupBy { it.clientId }.mapNotNull { (id, rows) ->
        val customer = customers[id] ?: return@mapNotNull null
        val hours = rows.sumOf { it.hours }
        if (hours <= 0 || rows.any { it.hours < 0 }) return@mapNotNull null
        val time = hours + rows.size * minutes / 60.0
        val contribution = rows.sumOf { it.amount - it.materialsCost } -
            labour.coerceAtLeast(0.0) * time - rows.size * journeyCost
        GardenResult(customer, hours, rows.size, round2(contribution), time,
            rows.mapNotNull { parseDate(it.visitDate) }.maxOrNull() ?: return@mapNotNull null)
    }.sortedBy { it.hourly }
}

data class Gap(val start: LocalDateTime, val minutes: Int)

// A suggestion only. Use local working hours and leave a buffer around other bookings.
fun diaryGaps(
    jobs: List<ScheduledJob>, from: LocalDate, days: Int = 14, zone: ZoneId = ZoneId.systemDefault(),
): List<Gap> {
    val booked = jobs.filter { it.status != "cancelled" }.mapNotNull { job ->
        val time = parseTimestamp(job.startsAt)?.atZone(zone)?.toLocalDateTime() ?: return@mapNotNull null
        time.minusMinutes(15) to time.plusMinutes(job.durationMinutes.coerceAtLeast(1).toLong() + 15)
    }.sortedBy { it.first }
    return buildList {
        repeat(days) { offset ->
            val date = from.plusDays(offset.toLong())
            if (date.dayOfWeek.value > 5) return@repeat
            var cursor = date.atTime(8, 0)
            val end = date.atTime(17, 0)
            fun gap(until: LocalDateTime) {
                val length = java.time.Duration.between(cursor, minOf(until, end)).toMinutes()
                if (length >= 15) add(Gap(cursor, length.toInt()))
            }
            for ((start, finish) in booked) {
                if (finish <= cursor) continue
                if (start >= end) break
                gap(start)
                cursor = maxOf(cursor, finish)
            }
            gap(end)
        }
    }
}

fun dryAlternatives(
    jobs: List<ScheduledJob>, forecast: Map<LocalDate, DayRain>, from: LocalDate,
    zone: ZoneId = ZoneId.systemDefault(),
): List<Pair<ScheduledJob, LocalDateTime?>> {
    val gaps = diaryGaps(jobs, from, 8, zone).filter { gap ->
        forecast[gap.start.toLocalDate()]?.let { !RainPlan.isWet(it) } == true
    }.toMutableList()
    return jobs.filter { it.status == "scheduled" }.sortedBy { it.startsAt }.mapNotNull { job ->
        val day = parseTimestamp(job.startsAt)?.atZone(zone)?.toLocalDate() ?: return@mapNotNull null
        if (day < from || !RainPlan.isWet(forecast[day])) return@mapNotNull null
        val index = gaps.indexOfFirst { it.start.toLocalDate() > day && it.minutes >= job.durationMinutes }
        val slot = if (index < 0) null else gaps.removeAt(index)
        if (slot != null && slot.minutes - job.durationMinutes >= 30) {
            val used = job.durationMinutes + 15
            gaps.add(index, Gap(slot.start.plusMinutes(used.toLong()), slot.minutes - used))
        }
        job to slot?.start
    }
}

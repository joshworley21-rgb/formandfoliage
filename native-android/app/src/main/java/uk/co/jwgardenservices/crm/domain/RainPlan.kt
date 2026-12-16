package uk.co.jwgardenservices.crm.domain

import java.time.LocalDate

/**
 * One day of the forecast: the chance of rain and how much is expected, plus
 * the day's high and its WMO weather code (for the little icon by the date)
 * when the forecast has them.
 */
data class DayRain(
    val chancePercent: Int,
    val millimetres: Double,
    val highC: Int? = null,
    val weatherCode: Int? = null,
    val lowC: Int? = null,
    /** Highest mean wind of the day, mph. */
    val windMph: Int? = null,
    /** Strongest gust of the day, mph. */
    val gustMph: Int? = null,
)

/**
 * Whether a day suits spraying weedkiller or feed: a guide only, from the
 * usual label advice: little rain, light wind (drift), and not frosty or hot.
 */
enum class Spray(val label: String) { Good("Good for spraying"), Marginal("Spraying: marginal"), Poor("Not for spraying") }

fun sprayFor(day: DayRain?): Spray? {
    if (day?.windMph == null) return null
    val wind = day.windMph
    val gust = day.gustMph ?: wind
    val tooCold = day.highC != null && day.highC < 5
    val tooHot = day.highC != null && day.highC > 27
    return when {
        day.chancePercent >= 60 || day.millimetres >= 2.0 || wind > 12 || gust > 25 || tooCold || tooHot -> Spray.Poor
        day.chancePercent >= 40 || wind > 8 || gust > 18 -> Spray.Marginal
        else -> Spray.Good
    }
}

/** What the sky is doing, from a WMO weather code, for the icon beside the date. */
enum class Sky { Clear, PartCloud, Cloud, Fog, Rain, Snow, Storm }

fun skyFor(code: Int?): Sky? = when (code) {
    null -> null
    0, 1 -> Sky.Clear
    2 -> Sky.PartCloud
    3 -> Sky.Cloud
    45, 48 -> Sky.Fog
    in 51..67, in 80..82 -> Sky.Rain
    in 71..77, 85, 86 -> Sky.Snow
    in 95..99 -> Sky.Storm
    else -> Sky.Cloud
}

/**
 * When a day is too wet for garden work, and where its jobs could go.
 * Plain logic so it can be tested without a network.
 */
object RainPlan {
    /** A wet day: rain is likely and there is enough of it to stop work. */
    fun isWet(day: DayRain?): Boolean =
        day != null && day.chancePercent >= 60 && day.millimetres >= 2.0

    /** The first day after [from] in the forecast that is not wet, or null if none is known. */
    fun nextDryDay(from: LocalDate, forecast: Map<LocalDate, DayRain>): LocalDate? =
        forecast.keys.sorted().firstOrNull { it.isAfter(from) && !isWet(forecast[it]) }

    /** A short phrase for a wet day: "80% chance, about 6 mm". */
    fun describe(day: DayRain): String =
        "${day.chancePercent}% chance, about ${"%.0f".format(day.millimetres)} mm"
}

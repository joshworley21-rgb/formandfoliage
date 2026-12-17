package uk.co.jwgardenservices.crm.data.weather

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import uk.co.jwgardenservices.crm.domain.DayRain
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.math.roundToInt

/**
 * Turns Open-Meteo's answer into one [DayRain] a day.
 *
 * Accuracy choices:
 * - Each value comes from the first model that has it (the Met Office first),
 *   hour by hour, so a gap in one model never blanks a day.
 * - Rain chance, rain amount, wind and gusts are for working hours
 *   ([WORK_START] to [WORK_END]), not the whole day: a wet night and a dry
 *   working day is a working day. If the hours are missing, the day's own
 *   figures are used.
 * - High, low and the sky are for the whole day.
 */
object ForecastParser {
    const val WORK_START = 8
    const val WORK_END = 17

    private val MODEL_SUFFIXES = listOf("_ukmo_seamless", "", "_best_match")

    fun parse(body: JsonObject): Map<LocalDate, DayRain> {
        val daily = body["daily"]?.jsonObject ?: return emptyMap()
        val hourly = body["hourly"]?.jsonObject
        val dates = daily["time"]?.jsonArray ?: return emptyMap()

        val hours = hourly?.get("time")?.jsonArray?.map { runCatching { LocalDateTime.parse(it.jsonPrimitive.content) }.getOrNull() }.orEmpty()
        val chanceH = hourly?.let { series(it, "precipitation_probability", hours.size) }
        val rainH = hourly?.let { series(it, "precipitation", hours.size) }
        val windH = hourly?.let { series(it, "wind_speed_10m", hours.size) }
        val gustH = hourly?.let { series(it, "wind_gusts_10m", hours.size) }

        val chanceD = series(daily, "precipitation_probability_max", dates.size)
        val rainD = series(daily, "precipitation_sum", dates.size)
        val highD = series(daily, "temperature_2m_max", dates.size)
        val lowD = series(daily, "temperature_2m_min", dates.size)
        val codeD = series(daily, "weather_code", dates.size)

        return dates.mapIndexedNotNull { i, d ->
            val date = runCatching { LocalDate.parse(d.jsonPrimitive.content) }.getOrNull() ?: return@mapIndexedNotNull null
            val working = hours.indices.filter { h ->
                val t = hours[h]
                t != null && t.toLocalDate() == date && t.hour in WORK_START until WORK_END
            }
            fun List<Double?>?.over(): List<Double> = if (this == null) emptyList() else working.mapNotNull { this[it] }

            val chance = chanceH.over().maxOrNull() ?: chanceD[i] ?: return@mapIndexedNotNull null
            val rainHours = rainH.over()
            val mm = if (rainHours.size >= (WORK_END - WORK_START) / 2) rainHours.sum() else rainD[i] ?: 0.0
            date to DayRain(
                chancePercent = chance.roundToInt(),
                millimetres = (mm * 10).roundToInt() / 10.0,
                highC = highD[i]?.roundToInt(),
                weatherCode = codeD[i]?.roundToInt(),
                lowC = lowD[i]?.roundToInt(),
                windMph = windH.over().maxOrNull()?.roundToInt(),
                gustMph = gustH.over().maxOrNull()?.roundToInt(),
            )
        }.toMap()
    }

    /**
     * One variable, merged across models: each slot takes the first model's
     * value that isn't null. Works whether the answer names the model on each
     * key ("_ukmo_seamless") or not (a single model).
     */
    internal fun series(block: JsonObject, name: String, size: Int): List<Double?> {
        val sources: List<JsonArray> = MODEL_SUFFIXES.mapNotNull { block["$name$it"]?.jsonArray }
        return List(size) { i ->
            sources.firstNotNullOfOrNull { arr -> arr.getOrNull(i)?.jsonPrimitive?.content?.toDoubleOrNull() }
        }
    }
}

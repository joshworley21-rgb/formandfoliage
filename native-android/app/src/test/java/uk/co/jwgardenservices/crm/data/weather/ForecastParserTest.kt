package uk.co.jwgardenservices.crm.data.weather

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class ForecastParserTest {
    private fun hours(day: String) = (0..23).joinToString(",") { "\"${day}T%02d:00\"".format(it) }

    /** 24 values: [night] outside working hours, [work] from 8 to 17. */
    private fun day(night: String, work: String) =
        (0..23).joinToString(",") { if (it in 8 until 17) work else night }

    private val body = Json.parseToJsonElement(
        """
        {
          "hourly": {
            "time": [${hours("2026-12-17")}, ${hours("2026-12-18")}],
            "precipitation_probability_ukmo_seamless": [${day("95", "20")}, ${day("null", "null")}],
            "precipitation_probability_best_match": [${day("90", "25")}, ${day("10", "70")}],
            "precipitation_ukmo_seamless": [${day("2.0", "0.0")}, ${day("null", "null")}],
            "precipitation_best_match": [${day("1.0", "0.1")}, ${day("0.0", "0.5")}],
            "wind_speed_10m_ukmo_seamless": [${day("20", "6")}, ${day("null", "null")}],
            "wind_speed_10m_best_match": [${day("18", "7")}, ${day("5", "14")}],
            "wind_gusts_10m_ukmo_seamless": [${day("40", "15")}, ${day("null", "null")}],
            "wind_gusts_10m_best_match": [${day("35", "16")}, ${day("8", "30")}]
          },
          "daily": {
            "time": ["2026-12-17", "2026-12-18"],
            "precipitation_probability_max_ukmo_seamless": [95, null],
            "precipitation_probability_max_best_match": [90, 70],
            "precipitation_sum_ukmo_seamless": [30.0, null],
            "precipitation_sum_best_match": [25.0, 4.5],
            "temperature_2m_max_ukmo_seamless": [9.4, null],
            "temperature_2m_max_best_match": [10.0, 7.6],
            "temperature_2m_min_ukmo_seamless": [3.6, null],
            "temperature_2m_min_best_match": [4.0, 1.2],
            "weather_code_ukmo_seamless": [61, null],
            "weather_code_best_match": [63, 80]
          }
        }
        """.trimIndent(),
    ).jsonObject

    @Test
    fun `a wet night and a dry working day reads as a working day`() {
        val today = ForecastParser.parse(body).getValue(LocalDate.of(2026, 12, 17))
        assertEquals(20, today.chancePercent)
        assertEquals(0.0, today.millimetres, 0.001)
        assertEquals(6, today.windMph)
        assertEquals(15, today.gustMph)
    }

    @Test
    fun `the Met Office comes first for the whole-day figures`() {
        val today = ForecastParser.parse(body).getValue(LocalDate.of(2026, 12, 17))
        assertEquals(9, today.highC)
        assertEquals(4, today.lowC)
        assertEquals(61, today.weatherCode)
    }

    @Test
    fun `a gap in the Met Office is filled from the blend`() {
        val tomorrow = ForecastParser.parse(body).getValue(LocalDate.of(2026, 12, 18))
        assertEquals(70, tomorrow.chancePercent)
        assertEquals(4.5, tomorrow.millimetres, 0.001)
        assertEquals(14, tomorrow.windMph)
        assertEquals(30, tomorrow.gustMph)
        assertEquals(8, tomorrow.highC)
        assertEquals(80, tomorrow.weatherCode)
    }

    @Test
    fun `a single-model answer without suffixes still works, daily figures used when hours are missing`() {
        val plain = Json.parseToJsonElement(
            """{"daily":{"time":["2026-12-17"],"precipitation_probability_max":[40],"precipitation_sum":[1.26],
               "temperature_2m_max":[8.5],"temperature_2m_min":[2.0],"weather_code":[3]}}""",
        ).jsonObject
        val day = ForecastParser.parse(plain).getValue(LocalDate.of(2026, 12, 17))
        assertEquals(40, day.chancePercent)
        assertEquals(1.3, day.millimetres, 0.001)
        assertNull(day.windMph)
    }

    @Test
    fun `finds a UK postcode in an address`() {
        assertEquals("HP20 1AA", RainForecast.ukPostcode("12 High St, Aylesbury, hp201aa"))
        assertEquals("SW1A 2AA", RainForecast.ukPostcode("10 Downing St\nLondon SW1A 2AA"))
        assertNull(RainForecast.ukPostcode("Aylesbury, Bucks"))
    }
}

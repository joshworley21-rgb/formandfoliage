package uk.co.jwgardenservices.crm.data.weather

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import uk.co.jwgardenservices.crm.core.CrashLog
import uk.co.jwgardenservices.crm.data.repository.ServiceLocator
import uk.co.jwgardenservices.crm.domain.DayRain
import java.net.URLEncoder
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/**
 * The next week's weather for the business, from Open-Meteo (free, no key),
 * using the Met Office's models. Rain and wind are for working hours (see
 * [ForecastParser]). Kept for an hour, and the last copy is saved so the Rota
 * still shows it with no signal.
 */
object RainForecast {
    private const val TAG = "RainForecast"
    private const val PREFS = "rain-forecast"
    private const val KEY = "days"
    private const val KEY_AT = "fetched_at"
    private const val KEY_PLACE = "place"
    private const val KEY_PLACE_FOR = "place_for"
    /** The Met Office's UK model updates hourly, so an hour-old forecast is stale. */
    private const val FRESH_MS = 60 * 60 * 1000L

    /**
     * The Met Office (2 km UK model for two days, then its global model) first,
     * as it's the most accurate for Britain; Open-Meteo's best blend fills any
     * gap, such as the eighth day.
     */
    private const val MODELS = "ukmo_seamless,best_match"

    private val _days = MutableStateFlow<Map<LocalDate, DayRain>>(emptyMap())
    val days: StateFlow<Map<LocalDate, DayRain>> = _days.asStateFlow()

    private val json = Json { ignoreUnknownKeys = true }
    private val client = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    /** The forecast, refreshed if it is more than a few hours old. Never throws. */
    suspend fun refresh(context: Context): Map<LocalDate, DayRain> = withContext(Dispatchers.IO) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val saved = decode(prefs.getString(KEY, null))
        if (_days.value.isEmpty() && saved.isNotEmpty()) _days.value = saved
        val age = System.currentTimeMillis() - prefs.getLong(KEY_AT, 0L)
        // A save from before the wind was fetched is refreshed at once.
        val complete = saved.values.any { it.windMph != null }
        if (age in 0 until FRESH_MS && saved.isNotEmpty() && complete) return@withContext saved
        val fetched = runCatching { fetch(context) }
            .onFailure { CrashLog.note(context, TAG, "forecast failed: ${it.message}") }
            .getOrNull()
        if (fetched.isNullOrEmpty()) return@withContext _days.value
        prefs.edit().putString(KEY, encode(fetched)).putLong(KEY_AT, System.currentTimeMillis()).apply()
        _days.value = fetched
        fetched
    }

    /**
     * Where to forecast for: the business postcode when the address has one
     * (exact to a street, from postcodes.io), else the town, else Aylesbury.
     * Kept once found, so it isn't looked up on every refresh.
     */
    private suspend fun place(context: Context): Pair<String, String>? {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val address = runCatching { ServiceLocator.crmRepository.observeSettings().first()?.address }.getOrNull().orEmpty()
        val cachedFor = prefs.getString(KEY_PLACE_FOR, null)
        val cached = prefs.getString(KEY_PLACE, null)?.split(',')
        if (cachedFor == address && cached?.size == 2) return cached[0] to cached[1]

        val found = ukPostcode(address)?.let { postcode ->
            get("https://api.postcodes.io/postcodes/${URLEncoder.encode(postcode, "UTF-8")}")
                ?.get("result")?.jsonObject
                ?.let { r -> r["latitude"]?.jsonPrimitive?.content to r["longitude"]?.jsonPrimitive?.content }
                ?.takeIf { it.first != null && it.second != null }
                ?.let { it.first!! to it.second!! }
        } ?: run {
            val town = address.split(',', '\n').map { it.trim() }
                .firstOrNull { part -> part.length > 2 && part.any { it.isLetter() } && part.none { it.isDigit() } }
            listOfNotNull(town, "Aylesbury").distinct().firstNotNullOfOrNull { candidate ->
                get(
                    "https://geocoding-api.open-meteo.com/v1/search?name=" +
                        "${URLEncoder.encode(candidate, "UTF-8")}&count=1&language=en&format=json&countryCode=GB",
                )?.get("results")?.jsonArray?.firstOrNull()?.jsonObject?.let { r ->
                    val lat = r["latitude"]?.jsonPrimitive?.content
                    val lon = r["longitude"]?.jsonPrimitive?.content
                    if (lat != null && lon != null) lat to lon else null
                }
            }
        } ?: return null
        prefs.edit().putString(KEY_PLACE_FOR, address).putString(KEY_PLACE, "${found.first},${found.second}").apply()
        return found
    }

    private suspend fun fetch(context: Context): Map<LocalDate, DayRain>? {
        val (lat, lon) = place(context) ?: return null
        val body = get(
            "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                "&models=$MODELS" +
                "&hourly=precipitation_probability,precipitation,wind_speed_10m,wind_gusts_10m" +
                "&daily=precipitation_probability_max,precipitation_sum,temperature_2m_max,temperature_2m_min,weather_code" +
                "&wind_speed_unit=mph&timezone=Europe%2FLondon&forecast_days=8",
        ) ?: return null
        return ForecastParser.parse(body).takeIf { it.isNotEmpty() }
    }

    private fun get(url: String): JsonObject? {
        val request = Request.Builder().url(url).header("User-Agent", "FormAndFoliage/2.0 (garden CRM)").build()
        return client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            runCatching { json.parseToJsonElement(response.body?.string().orEmpty()).jsonObject }.getOrNull()
        }
    }

    /** A UK postcode in [address], tidied ("HP20 1AA"), or null. */
    internal fun ukPostcode(address: String): String? =
        Regex("\\b([A-Z]{1,2}[0-9][A-Z0-9]?) ?([0-9][A-Z]{2})\\b", RegexOption.IGNORE_CASE)
            .find(address)?.let { "${it.groupValues[1]} ${it.groupValues[2]}".uppercase() }

    /** Screenshot tests show a forecast without the network. */
    internal fun showForTest(days: Map<LocalDate, DayRain>) {
        _days.value = days
    }

    internal fun encode(days: Map<LocalDate, DayRain>): String =
        days.entries.joinToString(";") { (d, r) ->
            "$d,${r.chancePercent},${r.millimetres},${r.highC ?: ""},${r.weatherCode ?: ""}," +
                "${r.lowC ?: ""},${r.windMph ?: ""},${r.gustMph ?: ""}"
        }

    internal fun decode(text: String?): Map<LocalDate, DayRain> =
        text.orEmpty().split(';').mapNotNull { row ->
            val parts = row.split(',')
            // Three fields from older saves, five once the high and weather code were
            // added, eight with the low and the wind.
            if (parts.size != 3 && parts.size != 5 && parts.size != 8) return@mapNotNull null
            val date = runCatching { LocalDate.parse(parts[0]) }.getOrNull() ?: return@mapNotNull null
            date to DayRain(
                parts[1].toIntOrNull() ?: 0,
                parts[2].toDoubleOrNull() ?: 0.0,
                parts.getOrNull(3)?.toIntOrNull(),
                parts.getOrNull(4)?.toIntOrNull(),
                parts.getOrNull(5)?.toIntOrNull(),
                parts.getOrNull(6)?.toIntOrNull(),
                parts.getOrNull(7)?.toIntOrNull(),
            )
        }.toMap()
}

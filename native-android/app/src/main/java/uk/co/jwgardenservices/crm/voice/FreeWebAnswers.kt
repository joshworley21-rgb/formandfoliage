package uk.co.jwgardenservices.crm.voice

import android.content.Context
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import uk.co.jwgardenservices.crm.core.CrashLog
import uk.co.jwgardenservices.crm.data.repository.ServiceLocator

/**
 * Free web answers, no API key and no account: Open-Meteo for weather and
 * Wikipedia for facts. DuckDuckGo's instant answers fill in simple
 * definitions. Anything they cannot answer falls through to the optional
 * OpenAI router, so this never makes the paid path worse.
 */
class FreeWebAnswers(private val context: Context) {

    private val client = OkHttpClient.Builder()
        .dns(uk.co.jwgardenservices.crm.core.FallbackDns)
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    private val json = Json { ignoreUnknownKeys = true }

    /** Search and page reads: a little more patience than the JSON services. */
    private val pageClient = OkHttpClient.Builder()
        .dns(uk.co.jwgardenservices.crm.core.FallbackDns)
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    /**
     * [deep] reads the top pages and has the clever model write the answer (typed
     * chat, where a minute is fine); otherwise the best search snippet is said
     * (a call, where the line cannot sit quiet). [onStatus] shows progress.
     */
    suspend fun answer(
        question: String,
        intent: SpokenIntent,
        deep: Boolean = false,
        onStatus: (String) -> Unit = {},
    ): String? =
        withContext(Dispatchers.IO) {
            val result = runCatching {
                when (intent) {
                    SpokenIntent.Weather -> weather(question)
                    SpokenIntent.Lookup -> lookup(question, deep, onStatus)
                    else -> null
                }
            }.onFailure {
                CrashLog.note(context, TAG, "free web failed: ${it.message}")
            }.getOrNull()
            CrashLog.note(
                context,
                TAG,
                "free web ${intent.wire}: ${if (result == null) "no answer" else result.take(80)}",
            )
            result
        }

    // --- weather ---------------------------------------------------------

    private suspend fun weather(question: String): String? {
        // Try the named place, then the business address, then a known town.
        // A postcode-only address otherwise makes geocoding return nothing.
        val candidates = listOfNotNull(placeFrom(question), defaultPlace(), "Aylesbury")
            .distinct()
        var hit: JsonObject? = null
        var fallback = "Aylesbury"
        for (candidate in candidates) {
            val geo = get(
                "https://geocoding-api.open-meteo.com/v1/search?name=" +
                    "${URLEncoder.encode(candidate, "UTF-8")}&count=1&language=en&format=json",
            )
            val found = geo?.jsonObject?.get("results")?.jsonArray?.firstOrNull()?.jsonObject
            if (found != null) {
                hit = found
                fallback = candidate
                break
            }
            CrashLog.note(context, TAG, "geocoding found nothing for \"$candidate\"")
        }
        val resolved = hit ?: return null
        val name = resolved["name"]?.jsonPrimitive?.content ?: fallback
        val latitude = resolved["latitude"]?.jsonPrimitive?.content ?: return null
        val longitude = resolved["longitude"]?.jsonPrimitive?.content ?: return null

        val forecast = get(
            "https://api.open-meteo.com/v1/forecast?latitude=$latitude&longitude=$longitude" +
                "&current=temperature_2m,weather_code,wind_speed_10m" +
                "&daily=weather_code,temperature_2m_max,temperature_2m_min," +
                "precipitation_probability_max&timezone=auto&forecast_days=7",
        ) ?: return null
        val current = forecast.jsonObject["current"]?.jsonObject
        val daily = forecast.jsonObject["daily"]?.jsonObject
        if (current == null || daily == null) {
            CrashLog.note(context, TAG, "weather payload missing current/daily")
            return null
        }
        val temp = current["temperature_2m"]?.jsonPrimitive?.content?.round() ?: return null
        val code = current["weather_code"]?.jsonPrimitive?.content?.toIntOrNull() ?: -1
        val wind = current["wind_speed_10m"]?.jsonPrimitive?.content?.toDoubleOrNull()
        val high = daily["temperature_2m_max"]?.jsonArray?.firstOrNull()
            ?.jsonPrimitive?.content?.round()
        val low = daily["temperature_2m_min"]?.jsonArray?.firstOrNull()
            ?.jsonPrimitive?.content?.round()
        val rain = daily["precipitation_probability_max"]?.jsonArray?.firstOrNull()
            ?.jsonPrimitive?.content?.toIntOrNull()

        val condition = conditionFor(code)
        val lower = question.lowercase()
        if (lower.contains("next week") || lower.contains("week ahead")) {
            val highs = daily["temperature_2m_max"]?.jsonArray ?: return null
            val rains = daily["precipitation_probability_max"]?.jsonArray
            val today = java.time.LocalDate.now()
            val start = today.with(
                java.time.temporal.TemporalAdjusters.nextOrSame(java.time.DayOfWeek.MONDAY),
            )
            val offset = java.time.temporal.ChronoUnit.DAYS.between(today, start).toInt()
            val parts = (offset until minOf(offset + 3, highs.size)).map { index ->
                val date = today.plusDays(index.toLong())
                val day = date.dayOfWeek.getDisplayName(
                    java.time.format.TextStyle.FULL,
                    Locale.UK,
                )
                val high = highs[index].jsonPrimitive.content.round()
                val rainChance = rains?.getOrNull(index)?.jsonPrimitive?.content
                    ?.toIntOrNull() ?: 0
                val wet = if (rainChance >= 40) " with rain" else ""
                "$day $high degrees$wet"
            }.filterNotNull()
            if (parts.isNotEmpty()) {
                return "Next week in $name: ${parts.joinToString(", then ")}."
            }
        }
        if (lower.contains("tomorrow")) {
            val codes = daily["weather_code"]?.jsonArray
            val highs = daily["temperature_2m_max"]?.jsonArray
            val lows = daily["temperature_2m_min"]?.jsonArray
            val rains = daily["precipitation_probability_max"]?.jsonArray
            val tomorrowHigh = highs?.getOrNull(1)?.jsonPrimitive?.content?.round()
            val tomorrowLow = lows?.getOrNull(1)?.jsonPrimitive?.content?.round()
            val tomorrowRain = rains?.getOrNull(1)?.jsonPrimitive?.content?.toIntOrNull()
            val tomorrowCode = codes?.getOrNull(1)?.jsonPrimitive?.content?.toIntOrNull()
            if (tomorrowHigh != null) {
                val tomorrowCondition = tomorrowCode?.let { conditionFor(it) } ?: condition
                return buildString {
                    append("Tomorrow in $name: $tomorrowCondition, top of $tomorrowHigh")
                    if (tomorrowLow != null) append(", down to $tomorrowLow")
                    append(".")
                    if (tomorrowRain != null && tomorrowRain >= 35) {
                        append(" About a $tomorrowRain per cent chance of rain.")
                    }
                }
            }
        }
        val opening = "It's $temp degrees and $condition in $name."
        val detail = buildString {
            if (high != null && low != null) append(" Today's top is $high, down to $low.")
            if (rain != null && rain >= 35) append(" About a $rain per cent chance of rain.")
            if (wind != null && wind >= 25) {
                append(" Wind's up around ${"%.0f".format(wind)} kilometres an hour.")
            }
        }
        return opening + detail
    }

    private fun placeFrom(question: String): String? {
        val match = Regex(
            "\\b(?:in|at|for)\\s+([a-z][a-z\\s'’-]{2,40}?)(?:\\s+today|\\s+tomorrow|\\s+this|\\s*[?.!]|$)",
            RegexOption.IGNORE_CASE,
        ).find(question) ?: return null
        val place = match.groupValues[1].trim()
        return place.takeIf {
            it.isNotBlank() &&
                it.lowercase() !in setOf(
                    "here", "the morning", "the afternoon", "today", "tomorrow",
                    "next week", "the next week", "this week", "the week ahead",
                    "the weekend", "next weekend",
                    "monday", "tuesday", "wednesday", "thursday", "friday",
                    "saturday", "sunday",
                )
        }
    }

    private suspend fun defaultPlace(): String? = runCatching {
        val address = ServiceLocator.crmRepository.observeSettings().first()?.address
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: return@runCatching null
        // "12 High Street, Aylesbury, HP20" -> Aylesbury: the town is the
        // useful geocoding term, not the house number or postcode.
        address.split(',', '\n')
            .map { it.trim() }
            .firstOrNull { part ->
                part.length > 2 && part.any { it.isLetter() } && part.none { it.isDigit() }
            }
            ?: address
    }.getOrNull()

    // --- facts -----------------------------------------------------------

    private suspend fun lookup(question: String, deep: Boolean, onStatus: (String) -> Unit): String? {
        val topic = topicFrom(question)
        if (topic.isBlank()) return null
        // "Who is…", "tell me about…" and short names suit an encyclopaedia; "how",
        // "when" and "should" questions want the web.
        return if (encyclopaediaFirst(question, topic)) {
            wikipedia(topic) ?: web(question, topic, deep, onStatus) ?: instant(topic)
        } else {
            web(question, topic, deep, onStatus) ?: wikipedia(topic) ?: instant(topic)
        }
    }

    private fun encyclopaediaFirst(question: String, topic: String): Boolean {
        val lower = question.lowercase(Locale.UK).trim()
        if (listOf("who is ", "who's ", "who was ", "tell me about ", "where is ").any { lower.startsWith(it) }) return true
        if (listOf("how ", "when ", "why ", "should ", "can ", "is it ", "best ", "which ").any { lower.startsWith(it) }) return false
        return topic.split(Regex("\\s+")).size <= 3 && (lower.startsWith("what is ") || lower.startsWith("what's "))
    }

    private fun wikipedia(topic: String): String? {
        // A stable, citable summary rather than a search page.
        val search = get(
            "https://en.wikipedia.org/w/api.php?action=query&list=search&format=json" +
                "&srlimit=1&srsearch=${URLEncoder.encode(topic, "UTF-8")}",
        )
        val title = search?.jsonObject?.get("query")?.jsonObject
            ?.get("search")?.jsonArray?.firstOrNull()?.jsonObject
            ?.get("title")?.jsonPrimitive?.content ?: return null
        val summary = get(
            "https://en.wikipedia.org/api/rest_v1/page/summary/" +
                URLEncoder.encode(title.replace(' ', '_'), "UTF-8"),
        )
        val extract = summary?.jsonObject?.get("extract")?.jsonPrimitive?.content
        return extract?.takeIf { it.isNotBlank() }?.let(::spokenSummary)
    }

    /** Instant answers cover sums, conversions and short definitions. */
    private fun instant(topic: String): String? {
        val instant = get(
            "https://api.duckduckgo.com/?format=json&no_html=1&skip_disambig=1&q=" +
                URLEncoder.encode(topic, "UTF-8"),
        )
        val abstract = instant?.jsonObject?.get("AbstractText")?.jsonPrimitive?.content
        return abstract?.takeIf { it.isNotBlank() }?.let(::spokenSummary)
    }

    // --- web search --------------------------------------------------------

    /** The last search's outcome, for the phone check. */
    @Volatile
    var lastSearchNote: String = "not tried"
        private set

    /** DuckDuckGo results for [query]; empty when it is unreachable or asks for a human check. */
    fun search(query: String): List<WebResult> {
        val started = System.currentTimeMillis()
        for (attempt in listOf("html", "lite")) {
            val request = if (attempt == "html") {
                Request.Builder()
                    .url(WebSearch.HTML_URL)
                    .post(FormBody.Builder().add("q", query).add("kl", "uk-en").build())
            } else {
                Request.Builder().url(WebSearch.LITE_URL + "?kl=uk-en&q=" + URLEncoder.encode(query, "UTF-8"))
            }.header("User-Agent", BROWSER).header("Accept-Language", "en-GB,en;q=0.8").build()
            val html = try {
                pageClient.newCall(request).execute().use { response -> response.body?.string().orEmpty() }
            } catch (error: Exception) {
                lastSearchNote = "unreachable (${error.message})"
                continue
            }
            if (WebSearch.isChallenge(html)) {
                lastSearchNote = "blocked: DuckDuckGo asked for a human check"
                CrashLog.note(context, TAG, "DuckDuckGo $attempt asked for a human check")
                continue
            }
            val results = WebSearch.parseResults(html)
            if (results.isNotEmpty()) {
                lastSearchNote = "works, ${results.size} results in ${System.currentTimeMillis() - started} ms"
                return results
            }
            lastSearchNote = "no results read from the $attempt page"
        }
        return emptyList()
    }

    private suspend fun web(question: String, topic: String, deep: Boolean, onStatus: (String) -> Unit): String? {
        onStatus("Searching the web…")
        CrashLog.note(context, TAG, "web search: $topic (deep=$deep)")
        val results = search(topic)
        if (results.isEmpty()) return null
        CrashLog.note(context, TAG, "web results: " + results.take(3).joinToString { it.site })
        val key = AssistantPreferences.openRouterKeyFlow(context).first()
        if (!deep) {
            // On a call: the big model can write a proper answer from the snippets in a few
            // seconds; without it (or if it is slow), the best snippet is said straight away.
            if (key.isNotBlank()) {
                onStatus("Writing the answer…")
                val snippets = results.take(5).filter { it.snippet.isNotBlank() }
                    .map { it to it.snippet }
                OpenRouterWeb.ask(key, sourcesPrompt(snippets, spoken = true), question, maxTokens = 160, timeoutSeconds = 8)
                    ?.let(ChatBrain::tidy)?.takeIf { it.isNotBlank() }?.let { return it }
            }
            val best = results.firstOrNull { it.snippet.length > 40 } ?: return null
            return "From ${best.site}: ${spokenSummary(best.snippet)}"
        }
        onStatus("Reading ${results.take(4).joinToString(", ") { it.site }}…")
        val sources = kotlinx.coroutines.coroutineScope {
            results.take(4).map { result ->
                async {
                    kotlinx.coroutines.withTimeoutOrNull(9_000) {
                        runCatching { readPage(result.url) }.getOrNull()
                    }?.let { WebSearch.readable(it, question) }?.takeIf { it.isNotBlank() }?.let { result to it }
                }
            }.awaitAll().filterNotNull().take(3)
        }
        if (sources.isEmpty()) {
            val best = results.firstOrNull { it.snippet.length > 40 } ?: return null
            return "From ${best.site}: ${spokenSummary(best.snippet)}"
        }
        onStatus("Writing the answer…")
        val system = sourcesPrompt(sources, spoken = false)
        // The large free model first when a key is set; the phone's own model otherwise or if it fails.
        val written = (if (key.isNotBlank()) OpenRouterWeb.ask(key, system, question) else null)
            ?.let(ChatBrain::tidy)?.takeIf { it.isNotBlank() }
            ?: LocalLlm.generate(context, system, question, maxTokens = 220, temperature = 0.2, smart = true)
                ?.let(ChatBrain::tidy)
                ?.takeIf { it.isNotBlank() }
        val cited = sources.joinToString(", ") { it.first.site }
        return if (written != null) {
            "$written\n\nSources: $cited"
        } else {
            // No model to hand: the first source's best paragraph.
            "From ${sources.first().first.site}: ${spokenSummary(sources.first().second)}"
        }
    }

    /**
     * "Find me the best price for laurel hedging": search UK shops, read the top
     * pages for prices, and list the cheapest with where they are. Typed chat reads
     * the pages; a call uses the search summaries. Null when nothing was found.
     */
    suspend fun shopping(item: String, deep: Boolean, onStatus: (String) -> Unit = {}): String? = withContext(Dispatchers.IO) {
        onStatus("Searching shops for $item…")
        CrashLog.note(context, TAG, "shopping search: $item (deep=$deep)")
        val results = runCatching { search("$item price UK buy") }.getOrDefault(emptyList())
        if (results.isEmpty()) return@withContext null
        val sources = mutableListOf<Pair<WebResult, String>>()
        if (deep) {
            onStatus("Checking ${results.take(6).joinToString(", ") { it.site }}…")
            // All at once, each given a few seconds: one slow shop must not hold up the rest.
            val read = kotlinx.coroutines.coroutineScope {
                results.take(6).map { result ->
                    async {
                        val text = kotlinx.coroutines.withTimeoutOrNull(9_000) {
                            runCatching { readPage(result.url) }.getOrNull()
                        }?.let { WebSearch.readable(it, "$item price", maxChars = 900, prices = true) }
                            ?.takeIf { WebSearch.hasPrice(it) }
                            ?: result.snippet.takeIf { WebSearch.hasPrice(it) }
                        text?.let { result to it }
                    }
                }.awaitAll().filterNotNull()
            }
            sources += read.take(4)
        } else {
            results.filter { WebSearch.hasPrice(it.snippet) }.take(5).forEach { sources += it to it.snippet }
        }
        if (sources.isEmpty()) {
            val sites = results.take(3).joinToString(", ") { it.site }
            return@withContext "I couldn't read prices for $item online. The top shops were $sites; " +
                "their prices may only show on the site itself."
        }
        lastOffers = item to (modelOffers(item, sources) ?: offersFrom(item, sources))
        CrashLog.note(context, TAG, "offers for $item: " + lastOffers.second.take(4).joinToString { "${it.site} £${it.price}" })
        onStatus("Comparing prices…")
        val system = buildString {
            appendLine("You compare prices for a UK gardener buying \"$item\". Use only the sources below.")
            appendLine("List up to four of the cheapest options: product and size, price, and the shop's website.")
            appendLine("Use the prices exactly as written; never invent or estimate one. Mention delivery if a source does.")
            appendLine(if (deep) "Short lines, cheapest first, then one sentence saying which looks best value." else "One or two spoken sentences, cheapest first, no symbols except £.")
            sources.forEachIndexed { index, (result, text) ->
                appendLine()
                appendLine("Source ${index + 1}: ${result.site} — ${result.title}")
                appendLine(text)
            }
        }
        val key = AssistantPreferences.openRouterKeyFlow(context).first()
        val written = (if (key.isNotBlank()) OpenRouterWeb.ask(key, system, "Best price for $item?", maxTokens = if (deep) 350 else 140, timeoutSeconds = if (deep) 30 else 8) else null)
            ?: if (deep) LocalLlm.generate(context, system, "Best price for $item?", maxTokens = 220, temperature = 0.1, smart = true) else null
        val tidy = written?.let(ChatBrain::tidy)?.takeIf { it.isNotBlank() }
        val cited = sources.joinToString(", ") { it.first.site }.let { "Sources: $it" }
        if (tidy != null) return@withContext if (deep) "$tidy\n\n$cited" else tidy
        // No model: the first prices as found.
        val lines = sources.take(3).joinToString("; ") { (result, text) ->
            val price = Regex("""£\s?[\d,]+(?:\.\d{2})?""").find(text)?.value ?: ""
            "${result.site} $price".trim()
        }
        "Prices I found for $item: $lines."
    }

    /** The offers found by the last shopping search, and what was searched for. */
    @Volatile
    var lastOffers: Pair<String, List<WebOffer>> = "" to emptyList()
        private set

    /** One offer per shop, cheapest first, read in code from the page text. */
    private fun offersFrom(item: String, sources: List<Pair<WebResult, String>>): List<WebOffer> =
        sources.mapNotNull { (result, text) ->
            WebSearch.offerIn(text, item)?.let { price ->
                WebOffer(WebSearch.productName(result.title).ifBlank { item }, price, result.site, result.url)
            }
        }.sortedBy { it.price }

    /**
     * With an OpenRouter key, the big model picks each shop's product and price; any
     * price it gives that is not written in that shop's text is thrown away.
     */
    private suspend fun modelOffers(item: String, sources: List<Pair<WebResult, String>>): List<WebOffer>? {
        val key = AssistantPreferences.openRouterKeyFlow(context).first()
        if (key.isBlank()) return null
        val system = buildString {
            appendLine("For each source, give the main product matching \"$item\" and its price, one per line:")
            appendLine("source number | product and size | price in pounds as written, digits only")
            appendLine("Skip a source with no clear price for it. Never invent a price. No other text.")
            sources.forEachIndexed { index, (result, text) ->
                appendLine()
                appendLine("Source ${index + 1}: ${result.site} — ${result.title}")
                appendLine(text)
            }
        }
        val reply = OpenRouterWeb.ask(key, system, "Prices for $item", maxTokens = 200, timeoutSeconds = 12) ?: return null
        val offers = reply.lines().mapNotNull { line ->
            val parts = line.split("|").map { it.trim() }
            if (parts.size < 3) return@mapNotNull null
            val source = sources.getOrNull((parts[0].filter { it.isDigit() }.toIntOrNull() ?: 0) - 1) ?: return@mapNotNull null
            val priceText = parts[2].removePrefix("£").replace(",", "").trim()
            val price = priceText.toDoubleOrNull() ?: return@mapNotNull null
            // Only a price that is really on that page.
            val written = Regex("""£\s?${Regex.escape(priceText).replace("\\.", "\\.?")}""")
            if (!written.containsMatchIn(source.second.replace(",", ""))) return@mapNotNull null
            WebOffer(parts[1].take(80).ifBlank { item }, price, source.first.site, source.first.url)
        }.sortedBy { it.price }
        return offers.ifEmpty { null }
    }

    /**
     * The cheapest readable offer for [item], searching if the last search was for
     * something else. Used to price a quote line when the supplier list has nothing.
     */
    suspend fun cheapestOffer(item: String, deep: Boolean, onStatus: (String) -> Unit = {}): WebOffer? {
        val (searched, offers) = lastOffers
        if (offers.isNotEmpty() && MemoryRecall.words(searched).intersect(MemoryRecall.words(item)).isNotEmpty()) {
            return offers.first()
        }
        shopping(item, deep, onStatus)
        return lastOffers.second.firstOrNull()
    }

    /** Instructions plus the sources; only public web text, never business data. */
    private fun sourcesPrompt(sources: List<Pair<WebResult, String>>, spoken: Boolean): String = buildString {
        appendLine("Answer the question using only the sources below, for a UK gardener.")
        if (spoken) {
            appendLine("One or two short spoken sentences, British spelling, no lists or symbols. Mention the source site once.")
        } else {
            appendLine("Two to four plain sentences, British spelling, no lists. Say which source you used in brackets, e.g. (rhs.org.uk).")
        }
        appendLine("If the sources do not answer it, say you couldn't find a clear answer.")
        sources.forEachIndexed { index, (result, text) ->
            appendLine()
            appendLine("Source ${index + 1}: ${result.site} — ${result.title}")
            appendLine(text)
        }
    }

    private fun readPage(url: String): String? {
        val request = Request.Builder().url(url)
            .header("User-Agent", BROWSER)
            .header("Accept-Language", "en-GB,en;q=0.8")
            .build()
        return pageClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val type = response.header("Content-Type").orEmpty()
            if (!type.contains("html", ignoreCase = true)) return null
            // Enough for the article; some pages are megabytes of script.
            response.body?.source()?.let { source ->
                source.request(MAX_PAGE_BYTES)
                source.buffer.readUtf8(minOf(source.buffer.size, MAX_PAGE_BYTES))
            }
        }
    }

    private fun topicFrom(question: String): String {
        val trimmed = question.trim().trimEnd('.', '!', '?')
        val prefixes = listOf(
            "look up ", "search for ", "search the web for ", "search online for ", "search the internet for ",
            "look online for ", "search ", "google ",
            "tell me about ", "find out about ", "what is ", "what's ",
            "who is ", "who's ", "where is ",
        )
        val lower = trimmed.lowercase(Locale.UK)
        prefixes.forEach { prefix ->
            if (lower.startsWith(prefix)) return trimmed.substring(prefix.length)
        }
        return trimmed
    }

    /** Two spoken sentences, not a Wikipedia paragraph. */
    private fun spokenSummary(text: String): String {
        val sentences = text.replace("\n", " ")
            .split(Regex("(?<=[.!?])\\s+"))
            .filter { it.isNotBlank() }
        val picked = sentences.take(2).joinToString(" ")
        return if (picked.length > 320) picked.take(317).trimEnd() + "…" else picked
    }

    // --- plumbing --------------------------------------------------------

    private fun get(url: String): JsonObject? {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "FormAndFoliage/2.0 (garden CRM assistant)")
            .build()
        return client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                CrashLog.note(context, TAG, "HTTP ${response.code} for ${url.take(60)}")
                return null
            }
            val body = response.body?.string() ?: return null
            runCatching { json.parseToJsonElement(body).jsonObject }
                .onFailure { CrashLog.note(context, TAG, "bad JSON: ${it.message}") }
                .getOrNull()
        }
    }

    private fun String.round(): String = toDoubleOrNull()
        ?.let { if (it % 1.0 == 0.0) it.toInt().toString() else "%.0f".format(it) }
        ?: this

    private fun conditionFor(code: Int): String = when (code) {
        0 -> "clear"
        1, 2 -> "mostly sunny"
        3 -> "cloudy"
        45, 48 -> "foggy"
        51, 53, 55, 56, 57 -> "drizzling"
        61, 63, 65, 66, 67 -> "raining"
        71, 73, 75, 77 -> "snowing"
        80, 81, 82 -> "showery"
        85, 86 -> "snow showers"
        95, 96, 99 -> "thundery"
        else -> "grey"
    }

    private companion object {
        const val TAG = "FreeWeb"
        const val MAX_PAGE_BYTES = 600_000L
        /** Search pages and many sites turn away anything that does not look like a phone browser. */
        const val BROWSER = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/124.0 Mobile Safari/537.36"
    }
}

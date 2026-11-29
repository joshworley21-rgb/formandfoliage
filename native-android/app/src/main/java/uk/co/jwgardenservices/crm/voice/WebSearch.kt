package uk.co.jwgardenservices.crm.voice

import java.net.URI
import java.net.URLDecoder
import java.util.Locale

/** A price read off a shop's page: what, how much, where. */
data class WebOffer(val product: String, val price: Double, val site: String, val url: String)

/** One search result: where it goes, its title and the search engine's snippet. */
data class WebResult(val url: String, val title: String, val snippet: String) {
    /** "rhs.org.uk", for saying where an answer came from. */
    val site: String get() = runCatching { URI(url).host.orEmpty().removePrefix("www.") }.getOrDefault("")
}

/**
 * Free web search with no key: DuckDuckGo's plain HTML results page, then the
 * pages themselves reduced to their readable paragraphs. Pure parsing here, so
 * it is tested against saved markup; the fetching lives in [FreeWebAnswers].
 */
object WebSearch {

    const val HTML_URL = "https://html.duckduckgo.com/html/"
    const val LITE_URL = "https://lite.duckduckgo.com/lite/"

    /** DuckDuckGo shows this instead of results when it thinks a robot is asking. */
    fun isChallenge(html: String): Boolean =
        html.contains("bots use DuckDuckGo too", ignoreCase = true) ||
            html.contains("anomaly-modal", ignoreCase = true)

    private val HTML_RESULT = Regex(
        """<a[^>]*class="result__a"[^>]*href="([^"]+)"[^>]*>(.*?)</a>(.*?)(?=<a[^>]*class="result__a"|$)""",
        RegexOption.DOT_MATCHES_ALL,
    )
    private val HTML_RESULT_HREF_FIRST = Regex(
        """<a[^>]*href="([^"]+)"[^>]*class="result__a"[^>]*>(.*?)</a>(.*?)(?=<a[^>]*class="result__a"|$)""",
        RegexOption.DOT_MATCHES_ALL,
    )
    private val HTML_SNIPPET = Regex("""class="result__snippet"[^>]*>(.*?)</(?:a|td|div)>""", RegexOption.DOT_MATCHES_ALL)
    private val LITE_RESULT = Regex(
        """<a[^>]*href="([^"]+)"[^>]*class=['"]result-link['"][^>]*>(.*?)</a>(.*?)(?=class=['"]result-link['"]|$)""",
        RegexOption.DOT_MATCHES_ALL,
    )
    private val LITE_SNIPPET = Regex("""class=['"]result-snippet['"][^>]*>(.*?)</td>""", RegexOption.DOT_MATCHES_ALL)

    /** Results from either DuckDuckGo page, adverts and repeats left out. */
    fun parseResults(html: String, limit: Int = 8): List<WebResult> {
        val fromHtml = (HTML_RESULT.findAll(html) + HTML_RESULT_HREF_FIRST.findAll(html)).map { match ->
            WebResult(
                url = realUrl(match.groupValues[1]),
                title = clean(match.groupValues[2]),
                snippet = HTML_SNIPPET.find(match.groupValues[3])?.groupValues?.get(1)?.let(::clean).orEmpty(),
            )
        }
        val fromLite = LITE_RESULT.findAll(html).map { match ->
            WebResult(
                url = realUrl(match.groupValues[1]),
                title = clean(match.groupValues[2]),
                snippet = LITE_SNIPPET.find(match.groupValues[3])?.groupValues?.get(1)?.let(::clean).orEmpty(),
            )
        }
        return (fromHtml + fromLite)
            .filter { it.url.startsWith("http") && it.title.isNotBlank() }
            .filterNot { isAdvert(it.url) }
            .distinctBy { it.url.substringBefore('#') }
            .take(limit)
            .toList()
    }

    /** DuckDuckGo wraps links as //duckduckgo.com/l/?uddg=<real address>. */
    internal fun realUrl(href: String): String {
        val decoded = href.replace("&amp;", "&")
        val wrapped = Regex("""[?&]uddg=([^&]+)""").find(decoded)?.groupValues?.get(1)
        val url = if (wrapped != null) URLDecoder.decode(wrapped, "UTF-8") else decoded
        return if (url.startsWith("//")) "https:$url" else url
    }

    private fun isAdvert(url: String): Boolean =
        url.contains("duckduckgo.com/y.js") || url.contains("ad_provider") || url.contains("bing.com/aclick")

    // ---- reading a page ------------------------------------------------------

    private val DROP_BLOCKS = Regex(
        """<(script|style|noscript|svg|nav|header|footer|aside|form|iframe|button|select)\b[^>]*>.*?</\1>""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
    )
    private val TEXT_BLOCK = Regex(
        """<(p|li|h1|h2|h3|h4|td|dd|blockquote)\b[^>]*>(.*?)</\1>""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
    )
    private val TITLE = Regex("""<title[^>]*>(.*?)</title>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))

    /**
     * The page's paragraphs that matter for [question], in page order, up to
     * [maxChars]. Menus, cookie notices and scripts are dropped; paragraphs
     * sharing the most words with the question are kept.
     */
    fun readable(html: String, question: String, maxChars: Int = 1_200, prices: Boolean = false): String {
        val body = DROP_BLOCKS.replace(html, " ")
        val blocks = TEXT_BLOCK.findAll(body)
            .map { clean(it.groupValues[2]).replace(Regex("""\[\s*(?:\d+|citation needed)\s*]"""), "").replace(Regex(" {2,}"), " ").trim() }
            .filter { it.length >= 40 && !looksLikeBoilerplate(it) }
            .distinct()
            .toList()
        if (blocks.isEmpty()) return ""
        val wanted = MemoryRecall.words(question)
        val scored = blocks.mapIndexed { index, text ->
            val words = MemoryRecall.words(text)
            // For shopping, a paragraph with a price in it is worth more than one without.
            val bonus = if (prices && PRICE.containsMatchIn(text)) 3 else 0
            Triple(index, text, words.count { it in wanted } + bonus)
        }
        val picked = mutableListOf<Triple<Int, String, Int>>()
        var used = 0
        for (block in scored.sortedWith(compareByDescending<Triple<Int, String, Int>> { it.third }.thenBy { it.first })) {
            if (used >= maxChars) break
            val text = if (block.second.length > maxChars) block.second.take(maxChars) + "…" else block.second
            picked += block.copy(second = text)
            used += text.length
        }
        return picked.sortedBy { it.first }.joinToString("\n") { it.second }.take(maxChars + 200)
    }

    private val PRICE = Regex("""£\s?\d""")
    private val PRICE_VALUE = Regex("""£\s?(\d{1,5}(?:,\d{3})*(?:\.\d{2})?)""")
    /** Prices that are not the product's: thresholds, savings, old prices, delivery. */
    private val NOT_A_PRICE = Regex("""(over|above|orders?|spend|save|saving|was|rrp|delivery|postage|shipping|off|from only|min(?:imum)?)\s*(?:of\s*)?$""")

    /** The product name from a page title: "Cherry Laurel Hedging | Hedges Direct" → "Cherry Laurel Hedging". */
    fun productName(title: String): String =
        title.split(" | ", " – ", " — ", " - ", " :: ").first().trim().take(80)

    /**
     * The product's price on a page: the first price in a paragraph that mentions
     * [item], skipping delivery thresholds, savings and crossed-out prices.
     */
    fun offerIn(text: String, item: String): Double? {
        val wanted = MemoryRecall.words(item)
        val paragraphs = text.split("\n").sortedByDescending { p -> MemoryRecall.words(p).count { it in wanted } }
        for (paragraph in paragraphs) {
            for (match in PRICE_VALUE.findAll(paragraph)) {
                val before = paragraph.substring(0, match.range.first).lowercase(Locale.UK).takeLast(25)
                if (NOT_A_PRICE.containsMatchIn(before)) continue
                val value = match.groupValues[1].replace(",", "").toDoubleOrNull() ?: continue
                if (value > 0) return value
            }
        }
        return null
    }

    /** True when [text] mentions a price in pounds. */
    fun hasPrice(text: String): Boolean = PRICE.containsMatchIn(text)

    fun pageTitle(html: String): String = TITLE.find(html)?.groupValues?.get(1)?.let(::clean).orEmpty()

    private fun looksLikeBoilerplate(text: String): Boolean {
        val lower = text.lowercase(Locale.UK)
        return listOf("cookie", "javascript", "subscribe", "newsletter", "sign up", "log in", "all rights reserved", "privacy policy")
            .any { lower.contains(it) } && text.length < 300
    }

    /** Tags and entities out, spaces tidied. */
    fun clean(html: String): String = html
        .replace(Regex("<[^>]+>"), " ")
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#x27;", "'")
        .replace("&#39;", "'")
        .replace("&#039;", "'")
        .replace("&rsquo;", "'")
        .replace("&lsquo;", "'")
        .replace("&ldquo;", "\"")
        .replace("&rdquo;", "\"")
        .replace("&ndash;", "–")
        .replace("&mdash;", "—")
        .replace("&pound;", "£")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace(Regex("&#(\\d+);")) { it.groupValues[1].toIntOrNull()?.toChar()?.toString().orEmpty() }
        .replace(Regex("\\s+"), " ")
        .trim()
}

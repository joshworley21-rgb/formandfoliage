package uk.co.jwgardenservices.crm.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebSearchTest {

    private val htmlPage = """
        <div class="result results_links results_links_deep web-result ">
          <div class="links_main links_deep result__body">
            <h2 class="result__title">
              <a rel="nofollow" class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fwww.rhs.org.uk%2Fplants%2Fwisteria%2Fpruning&amp;rut=abc">Wisteria pruning / <b>RHS</b> Gardening</a>
            </h2>
            <a class="result__snippet" href="//duckduckgo.com/l/?uddg=x">Prune <b>wisteria</b> twice a year, in July or August and again in February, to keep it flowering well.</a>
          </div>
        </div>
        <div class="result results_links results_links_deep web-result ">
            <h2 class="result__title">
              <a rel="nofollow" class="result__a" href="https://duckduckgo.com/y.js?ad_provider=bing">Buy wisteria now</a>
            </h2>
        </div>
        <div class="result results_links results_links_deep web-result ">
            <h2 class="result__title">
              <a rel="nofollow" class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fwww.gardenersworld.com%2Fhow-to%2Fprune-wisteria%2F&amp;rut=def">How to prune wisteria - Gardeners&#x27; World</a>
            </h2>
            <a class="result__snippet" href="x">Cut back the whippy green shoots to five or six leaves after flowering.</a>
        </div>
    """.trimIndent()

    private val litePage = """
        <tr><td valign="top">1.&nbsp;</td><td>
        <a rel="nofollow" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fwww.rhs.org.uk%2Fwisteria&amp;rut=1" class='result-link'>Wisteria / RHS</a>
        </td></tr>
        <tr><td>&nbsp;</td><td class='result-snippet'>Prune in summer and winter.</td></tr>
    """.trimIndent()

    @Test
    fun readsResultsFromTheHtmlPage() {
        val results = WebSearch.parseResults(htmlPage)
        assertEquals(2, results.size)
        assertEquals("https://www.rhs.org.uk/plants/wisteria/pruning", results[0].url)
        assertEquals("rhs.org.uk", results[0].site)
        assertEquals("Wisteria pruning / RHS Gardening", results[0].title)
        assertTrue(results[0].snippet.startsWith("Prune wisteria twice a year"))
        assertEquals("How to prune wisteria - Gardeners' World", results[1].title)
    }

    @Test
    fun readsResultsFromTheLitePage() {
        val results = WebSearch.parseResults(litePage)
        assertEquals(1, results.size)
        assertEquals("https://www.rhs.org.uk/wisteria", results[0].url)
        assertEquals("Prune in summer and winter.", results[0].snippet)
    }

    @Test
    fun spotsTheHumanCheck() {
        assertTrue(WebSearch.isChallenge("<p>Unfortunately, bots use DuckDuckGo too. Please complete the following challenge</p>"))
        assertFalse(WebSearch.isChallenge(htmlPage))
    }

    @Test
    fun keepsTheParagraphsThatAnswer() {
        val page = """
            <html><head><title>Pruning wisteria | RHS</title><script>var x = "prune wisteria prune wisteria";</script></head>
            <body><nav><a>Home</a><p>Plants, gardening advice and membership for every gardener</p></nav>
            <p>We use cookies to make this site work. Accept cookies to continue.</p>
            <p>Wisteria is a vigorous climber grown for its scented flowers in late spring and early summer.</p>
            <p>Prune wisteria twice a year: cut summer shoots back to five or six leaves in July or August, then shorten them to two or three buds in February.</p>
            <footer><p>All rights reserved by the publisher of this website, 2026.</p></footer></body></html>
        """.trimIndent()
        val text = WebSearch.readable(page, "When should I prune wisteria?", maxChars = 200)
        assertTrue(text, text.contains("Prune wisteria twice a year"))
        assertFalse(text, text.contains("cookies"))
        assertFalse(text, text.contains("var x"))
        assertFalse(text, text.contains("Home"))
        assertEquals("Pruning wisteria | RHS", WebSearch.pageTitle(page))
    }

    @Test
    fun shoppingPrefersParagraphsWithPrices() {
        val page = """
            <p>Laurel hedging is a fast-growing evergreen screen loved by gardeners across the UK.</p>
            <p>Cherry laurel 60-80cm, pot grown: £4.99 each, or £4.49 each when you buy 25 or more.</p>
        """.trimIndent()
        val text = WebSearch.readable(page, "laurel hedging price", maxChars = 90, prices = true)
        assertTrue(text, text.contains("£4.99"))
        assertTrue(WebSearch.hasPrice("from £ 12"))
        assertFalse(WebSearch.hasPrice("twelve pounds"))
    }

    @Test
    fun readsTheProductsPriceNotDeliveryOrSavings() {
        val text = """
            Free delivery on orders over £50. Save £10 this week.
            Cherry Laurel 60-80cm pot grown hedging: was £6.99, now £4.99 each.
        """.trimIndent()
        assertEquals(4.99, WebSearch.offerIn(text, "laurel hedging")!!, 0.001)
        assertEquals(null, WebSearch.offerIn("Free delivery over £50", "laurel"))
        assertEquals("Cherry Laurel Hedging", WebSearch.productName("Cherry Laurel Hedging | Prunus laurocerasus | Hedges Direct"))
    }
}

package uk.co.jwgardenservices.crm.data.prices

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

class PriceListTest {

    private val category = """
        <div class="cat-itm-sm" data-cat-id="1477">
        <a class="btn btn-primary" href="landscaping-sleepers-sleepers-c-1_1064_1477" role="button">View Products</a>
        <div class="cs-list">
        <div class="prod-itm">
        	<a href="/dura2-pine-sleeper-p-14909">
        	<div class="cs-text" title="DURA2 New Pine Sleeper"><h3 class="clamp-2">DURA2 New Pine Sleeper</h3></div></a>
        </div><div class="prod-itm">
        	<a href="/railway-sleeper-p-11766">
        </div>
    """.trimIndent()

    private val product = """
        <script type="application/ld+json">{"@context":"http://schema.org/","@type":"Product","@id":"#ORSSF","name":"New Oak Railway Sleeper 100 x 200mm x 2.4m (French)","model":"ORSSF","category":"Landscaping/Sleepers/Sleepers"}</script>
        <table class="children"><thead><tr><th>Model</th><th>Product</th><th></th><th>Price</th></tr></thead><tr><td>ORSSF</td><td><a href="/railway-sleeper-p-11766">100 x 200mm x 2.4m (French)</a></td><td><input type="number"></td><td><span class="dprice inc">&pound;36.95<span class="incexc"> (inc. VAT)</span></span><span class="dprice exc">&pound;30.79<span class="incexc"> (ex. VAT)</span></span></td></tr><tr><td>ORSS3</td><td><a href="/railway-sleeper-p-13216">100 x 200mm x 3m</a></td><td><input type="number"></td><td><span class="dprice inc">&pound;54.24<span class="incexc"> (inc. VAT)</span></span><span class="dprice exc">&pound;45.20<span class="incexc"> (ex. VAT)</span></span></td></tr><tr><td>ORS26</td><td><a href="/railway-sleeper-p-7335">130 x 220mm x 2.6m</a></td><td><input type="number"></td><td><span class="dprice inc">&pound;57.60<span class="incexc"> (inc. VAT)</span></span><span class="dprice exc">&pound;48.00<span class="incexc"> (ex. VAT)</span></span></td></tr></table>
    """.trimIndent()

    @Test
    fun readsCategoryLinksAndProducts() {
        assertEquals(listOf("landscaping-sleepers-sleepers-c-1_1064_1477"), SupplierParser.categoryLinks(category, "landscaping-sleepers-c-1_1064"))
        assertEquals(listOf("dura2-pine-sleeper-p-14909", "railway-sleeper-p-11766"), SupplierParser.productLinks(category))
    }

    @Test
    fun readsEverySizeOnAProductPage() {
        val prices = SupplierParser.productPrices(product, "railway-sleeper-p-11766", 1L)
        assertEquals(3, prices.size)
        assertEquals("New Oak Railway Sleeper", prices[2].name)
        val first = prices[0]
        assertEquals("New Oak Railway Sleeper", first.name)
        assertEquals("100 x 200mm x 2.4m (French)", first.size)
        assertEquals(36.95, first.priceIncVat, 0.001)
        assertEquals(30.79, first.priceExVat, 0.001)
        assertEquals("Landscaping/Sleepers/Sleepers", first.category)
        assertEquals("railway-sleeper-p-13216", prices[1].path)
        assertEquals(54.24, prices[1].priceIncVat, 0.001)
    }

    private fun item(name: String, size: String, price: Double, category: String = "Landscaping") =
        SupplierPrice("", name, size, category, price, price / 1.2, name.lowercase().replace(' ', '-') + size, 0L)

    private val items = listOf(
        item("New Oak Railway Sleeper", "100 x 200mm x 2.4m", 36.95, "Landscaping/Sleepers"),
        item("DURA2 New Pine Sleeper", "2.4m", 55.20, "Landscaping/Sleepers"),
        item("Ornamental Bark", "Bulk Bag", 89.00, "Landscaping/Bark, Soil & Turf"),
        item("Premium Topsoil", "Bulk Bag", 79.00, "Landscaping/Bark, Soil & Turf"),
        item("Sleeper Screws", "Box of 50", 12.50, "Landscaping/Sleepers/Screws & Fixings"),
    )

    @Test
    fun searchFindsPluralsAndRanksNamesFirst() {
        val found = PriceList.search(items, "sleepers")
        assertEquals("New Oak Railway Sleeper", found.first().name)
        assertEquals(3, found.size)
        assertEquals(listOf("New Oak Railway Sleeper"), PriceList.search(items, "oak sleepers").map { it.name })
        assertTrue(PriceList.search(items, "concrete").isEmpty())
    }

    @Test
    fun spotsMaterialQuestions() {
        assertEquals("sleepers", PriceList.materialAsked("How much are sleepers?"))
        assertEquals("a bulk bag of bark", PriceList.materialAsked("how much is a bulk bag of bark"))
        assertEquals("topsoil", PriceList.materialAsked("What does topsoil cost?"))
        assertEquals("oak sleepers", PriceList.materialAsked("price of oak sleepers"))
        assertEquals("bark", PriceList.materialAsked("bark prices"))
        assertNull(PriceList.materialAsked("how much does Mrs Smith owe"))
        assertNull(PriceList.materialAsked("how much did I earn last month"))
        assertNull(PriceList.materialAsked("book Smith in for Tuesday"))
    }

    @Test
    fun answersWithDateAndVat() {
        val snapshot = PriceSnapshot(finishedAt = 1_764_547_200_000L, items = items) // 1 December 2025
        val answer = PriceList.answer(snapshot, "bark", ZoneOffset.UTC)
        assertNotNull(answer)
        assertTrue(answer!!, answer.contains("checked 1 December"))
        assertTrue(answer, answer.contains("Ornamental Bark Bulk Bag, £89.00"))
        assertNull(PriceList.answer(snapshot, "concrete"))
    }

    @Test
    fun changesSinceLastMonth() {
        val before = PriceSnapshot(items = items)
        val after = PriceSnapshot(items = items.map { if (it.name == "Ornamental Bark") it.copy(priceIncVat = 97.90) else it })
        val changes = PriceList.changes(before, after)
        assertEquals(1, changes.size)
        assertEquals(10.0, changes[0].percent, 0.1)
    }

    @Test
    fun spotsShoppingSearches() {
        assertEquals("laurel hedging", PriceList.shoppingFor("Find me the best price for laurel hedging"))
        assertEquals("laurel hedging", PriceList.shoppingFor("find the cheapest price for laurel hedging online"))
        assertEquals("bark mulch", PriceList.shoppingFor("where can I buy bark mulch cheapest?"))
        assertEquals("railway sleepers", PriceList.shoppingFor("cheapest railway sleepers"))
        assertEquals("topsoil", PriceList.shoppingFor("compare prices for topsoil"))
        assertNull(PriceList.shoppingFor("how much are sleepers"))
        assertNull(PriceList.shoppingFor("find me the best price to charge Mrs Smith"))
        assertNull(PriceList.shoppingFor("book Smith in for Tuesday"))
    }

    @Test
    fun partialPricesFillInWhileACheckRuns() {
        val bark = SupplierPrice("", "Ornamental Bark", "60 Litre Bag", "Bark", 9.75, 8.13, "bark-p-1", 0L)
        val newer = bark.copy(priceIncVat = 10.25)
        val turf = SupplierPrice("", "Turf", "1 m2", "Turf", 4.0, 3.33, "turf-p-2", 0L)
        val merged = PriceList.merge(PriceSnapshot(finishedAt = 100L, items = listOf(bark)), listOf(newer, turf), startedAt = 500L)
        org.junit.Assert.assertEquals(2, merged.items.size)
        org.junit.Assert.assertEquals(10.25, merged.items.first { it.name == "Ornamental Bark" }.priceIncVat, 0.0)
        org.junit.Assert.assertEquals(100L, merged.finishedAt)
        // With no finished list yet, it dates from when the check began.
        org.junit.Assert.assertEquals(500L, PriceList.merge(PriceSnapshot(), listOf(turf), 500L).finishedAt)
    }
}

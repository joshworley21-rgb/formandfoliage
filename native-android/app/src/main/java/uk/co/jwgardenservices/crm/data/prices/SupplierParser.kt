package uk.co.jwgardenservices.crm.data.prices

/**
 * Reads Country Supplies' pages (countrysupplies.uk). They are plain server pages:
 * category pages link to sub-categories and product cards, and each product page
 * has a table with one row per size, priced with and without VAT. Pure functions,
 * so they are tested against saved snippets of the real markup.
 */
object SupplierParser {

    const val BASE = "https://countrysupplies.uk/"

    /** The top of each department, the crawl's starting points. */
    val DEPARTMENTS = listOf(
        "building-c-465",
        "decking-c-3",
        "fencing-gates-c-2",
        "landscaping-c-1",
        "garden-c-6",
        "paving-c-546",
        "tools-c-588",
    )

    private val SUB_CATEGORY = Regex("""class="btn btn-primary" href="/?([a-z0-9-]+-c-[0-9_]+)"""")
    private val PRODUCT_CARD = Regex("""<div class="prod-itm">\s*<a href="/?([a-z0-9-]+-p-\d+)"""")
    private val PAGE_LINK = Regex("""href="([^"]*[?&](?:amp;)?page=\d+[^"]*)"""")
    private val LD_NAME = Regex(""""@type":"Product","@id":"[^"]*","name":"((?:[^"\\]|\\.)*)"""")
    private val LD_CATEGORY = Regex(""""category":"((?:[^"\\]|\\.)*)"""")
    private val TABLE = Regex("""<table class="children">(.*?)</table>""", RegexOption.DOT_MATCHES_ALL)
    private val ROW = Regex("""<tr><td>([^<]*)</td><td><a href="/?([a-z0-9-]+-p-\d+)">([^<]*)</a>.*?</tr>""", RegexOption.DOT_MATCHES_ALL)
    private val PRICE_INC = Regex("""class="dprice inc">&pound;([0-9,]+\.[0-9]{2})""")
    private val PRICE_EXC = Regex("""class="dprice exc">&pound;([0-9,]+\.[0-9]{2})""")
    private val TITLE = Regex("""<h1[^>]*>([^<]*)</h1>""")

    /** Sub-category and next-page links on a category page, as paths. */
    fun categoryLinks(html: String, current: String): List<String> {
        val subs = SUB_CATEGORY.findAll(html).map { it.groupValues[1] }
        val pages = PAGE_LINK.findAll(html).map { match ->
            val link = match.groupValues[1].replace("&amp;", "&").removePrefix("/")
            if (link.startsWith("?")) current.substringBefore('?') + link else link
        }
        return (subs + pages).distinct().toList()
    }

    /** Product page paths from the cards on a category page. */
    fun productLinks(html: String): List<String> =
        PRODUCT_CARD.findAll(html).map { it.groupValues[1] }.distinct().toList()

    /**
     * One [SupplierPrice] per size on a product page. Pages without a size table
     * are read as a single item from the page title and its first price.
     */
    fun productPrices(html: String, path: String, checkedAt: Long): List<SupplierPrice> {
        val fullName = LD_NAME.find(html)?.groupValues?.get(1)?.let(::unescape)
            ?: TITLE.find(html)?.groupValues?.get(1)?.let(::unescapeHtml)?.trim()
            ?: return emptyList()
        val category = LD_CATEGORY.find(html)?.groupValues?.get(1)?.let(::unescape).orEmpty()
        val table = TABLE.find(html)?.groupValues?.get(1)
        if (table != null) {
            val matches = ROW.findAll(table).toList()
            // The page's name carries one size; take it off once and share the rest.
            val sizes = matches.map { unescapeHtml(it.groupValues[3]).trim() }
            val shared = sizes.firstOrNull { it.isNotBlank() && fullName.contains(it, ignoreCase = true) }
                ?.let { baseName(fullName, it) }
                ?: baseName(fullName, sizes.firstOrNull().orEmpty())
            val rows = matches.mapNotNull { row ->
                val cells = row.value
                val inc = PRICE_INC.find(cells)?.groupValues?.get(1)?.toMoney() ?: return@mapNotNull null
                val exc = PRICE_EXC.find(cells)?.groupValues?.get(1)?.toMoney()
                val size = unescapeHtml(row.groupValues[3]).trim()
                SupplierPrice(
                    code = row.groupValues[1].trim(),
                    name = shared,
                    size = size,
                    category = category,
                    priceIncVat = inc,
                    priceExVat = exc ?: (inc / 1.2).roundPence(),
                    path = row.groupValues[2],
                    checkedAt = checkedAt,
                )
            }.toList()
            if (rows.isNotEmpty()) return rows
        }
        val inc = PRICE_INC.find(html)?.groupValues?.get(1)?.toMoney() ?: return emptyList()
        val exc = PRICE_EXC.find(html)?.groupValues?.get(1)?.toMoney()
        return listOf(
            SupplierPrice(
                code = "",
                name = fullName,
                size = "",
                category = category,
                priceIncVat = inc,
                priceExVat = exc ?: (inc / 1.2).roundPence(),
                path = path,
                checkedAt = checkedAt,
            ),
        )
    }

    /** "New Oak Railway Sleeper 100 x 200mm x 2.4m (French)" less its size → "New Oak Railway Sleeper". */
    internal fun baseName(fullName: String, size: String): String {
        if (size.isBlank()) return fullName
        val at = fullName.indexOf(size, ignoreCase = true)
        if (at > 0) return fullName.substring(0, at).trim().trimEnd('-', ',', '–').trim()
        // The first size's words often start where the name ends.
        val firstWord = size.substringBefore(' ')
        val cut = fullName.indexOf(" $firstWord ", ignoreCase = true)
        return if (cut > 0) fullName.substring(0, cut).trim() else fullName
    }

    private fun String.toMoney(): Double? = replace(",", "").toDoubleOrNull()

    private fun Double.roundPence(): Double = Math.round(this * 100) / 100.0

    private fun unescape(text: String): String =
        unescapeHtml(text.replace("\\/", "/").replace("\\\"", "\"").replace(Regex("""\\u([0-9a-fA-F]{4})""")) {
            it.groupValues[1].toInt(16).toChar().toString()
        })

    private fun unescapeHtml(text: String): String = text
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&#039;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&pound;", "£")
        .replace("&nbsp;", " ")
}

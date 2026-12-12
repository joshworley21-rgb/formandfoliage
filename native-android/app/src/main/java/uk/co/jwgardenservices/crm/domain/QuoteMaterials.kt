package uk.co.jwgardenservices.crm.domain

import uk.co.jwgardenservices.crm.data.prices.SupplierPrice
import java.util.Locale

/**
 * "Add 8 oak sleepers to the Smith quote": a materials line priced from the
 * supplier list plus the owner's markup. Pure, so it is tested.
 */
object QuoteMaterials {

    data class Request(val quantity: Double, val item: String, val quoteOf: String) {
        /** "20 of the cheapest", "those", "them": whatever the last price search found. */
        val meansLastSearch: Boolean
            get() = Regex("""^(?:of )?(?:the )?(?:cheapest(?: one| ones)?|those|them|these|that one|best one|best value)$""").matches(item)
    }

    /** A price to put on a quote, from the supplier list or a shop online. */
    data class Priced(val label: String, val priceIncVat: Double, val priceExVat: Double, val source: String)

    fun fromSupplier(item: SupplierPrice): Priced = Priced(item.label, item.priceIncVat, item.priceExVat, "Country Supplies")

    /** Shop prices online include VAT. */
    fun fromWeb(product: String, price: Double, site: String): Priced = Priced(product, price, round2(price / 1.2), site)

    private val WORDS = mapOf(
        "a" to 1.0, "an" to 1.0, "one" to 1.0, "two" to 2.0, "three" to 3.0, "four" to 4.0, "five" to 5.0,
        "six" to 6.0, "seven" to 7.0, "eight" to 8.0, "nine" to 9.0, "ten" to 10.0, "eleven" to 11.0,
        "twelve" to 12.0, "fifteen" to 15.0, "twenty" to 20.0, "thirty" to 30.0, "forty" to 40.0,
        "fifty" to 50.0, "a dozen" to 12.0, "a couple of" to 2.0, "a pair of" to 2.0,
    )

    private val PATTERNS = listOf(
        // "add 8 oak sleepers to the Smith quote", "put two bulk bags of bark on Mrs Jones's quote"
        Regex("""^(?:please |can you |could you )?(?:add|put|include) (.+?) (?:to|on|onto|in|into) (?:the )?(.+?)(?:'s|s')? quote$"""),
        // "add 8 oak sleepers to the quote for the Smiths"
        Regex("""^(?:please |can you |could you )?(?:add|put|include) (.+?) (?:to|on|onto|in|into) (?:the |a )?(?:new )?quote for (?:the )?(.+)$"""),
    )

    fun parse(text: String): Request? {
        val lower = text.lowercase(Locale.UK).trim().trimEnd('.', '!', '?').replace("’", "'")
        val match = PATTERNS.firstNotNullOfOrNull { it.find(lower) } ?: return null
        val (amount, item) = quantityAndItem(match.groupValues[1]) ?: return null
        val quoteOf = match.groupValues[2].trim().removePrefix("the ").trim()
        if (item.isBlank() || quoteOf.isBlank()) return null
        return Request(amount, item, quoteOf)
    }

    private fun quantityAndItem(phrase: String): Pair<Double, String>? {
        val trimmed = phrase.trim()
        Regex("""^(\d+(?:\.\d+)?)\s*(?:x\s+|×\s*)?(.+)$""").find(trimmed)?.let {
            return it.groupValues[1].toDouble() to it.groupValues[2].trim().removePrefix("of ").trim()
        }
        WORDS.entries.sortedByDescending { it.key.length }.firstOrNull { trimmed.startsWith(it.key + " ") }?.let {
            return it.value to trimmed.removePrefix(it.key).trim().removePrefix("of ").trim()
        }
        return null
    }

    /**
     * The quote's unit price: the list price plus [markupPercent]. A VAT-registered
     * business adds VAT on the quote itself, so it starts from the price without VAT.
     */
    fun unitPrice(item: SupplierPrice, markupPercent: Double, vatRegistered: Boolean): Double =
        unitPrice(fromSupplier(item), markupPercent, vatRegistered)

    fun unitPrice(item: Priced, markupPercent: Double, vatRegistered: Boolean): Double {
        val cost = if (vatRegistered) item.priceExVat else item.priceIncVat
        return round2(cost * (1 + markupPercent / 100.0))
    }

    /** The line as it appears on the quote. */
    fun description(item: SupplierPrice): String = item.label
}

package uk.co.jwgardenservices.crm.domain

import uk.co.jwgardenservices.crm.data.prices.PriceList
import uk.co.jwgardenservices.crm.data.prices.SupplierPrice
import java.util.Locale
import kotlin.math.ceil

/**
 * "How much bark for 20 square metres at 7.5 cm?": the volume and weight, how many
 * bags or bulk bags that is from the supplier price list, and what it costs.
 * Densities are typical loose figures; the answer says when a size is a guess.
 */
object Materials {

    enum class Kind(
        val label: String,
        val words: List<String>,
        /** Tonnes per cubic metre, loose. */
        val density: Double,
        val defaultDepthM: Double,
        /** Extra for settling and compaction. */
        val extra: Double = 0.1,
        /** What a bulk bag with no stated size usually holds, in cubic metres. */
        val bulkBagM3: Double,
    ) {
        Bark("bark", listOf("bark", "mulch", "chip", "chips", "woodchip"), 0.3, 0.075, bulkBagM3 = 1.0),
        Topsoil("topsoil", listOf("topsoil", "soil"), 1.3, 0.15, bulkBagM3 = 0.75),
        Compost("compost", listOf("compost", "manure"), 0.6, 0.05, bulkBagM3 = 1.0),
        Gravel("gravel", listOf("gravel", "shingle", "chippings", "pebbles", "slate"), 1.5, 0.05, bulkBagM3 = 0.55),
        Mot("MOT type 1", listOf("mot", "type 1", "type one", "hardcore", "sub base", "sub-base", "crushed limestone"), 1.9, 0.1, extra = 0.2, bulkBagM3 = 0.45),
        SoftSand("soft sand", listOf("soft sand", "building sand"), 1.6, 0.05, bulkBagM3 = 0.55),
        // Plain "sand" for paving means sharp sand.
        SharpSand("sharp sand", listOf("sharp sand", "grit sand", "sand"), 1.6, 0.05, bulkBagM3 = 0.55),
        Ballast("ballast", listOf("ballast"), 1.7, 0.1, bulkBagM3 = 0.5),
        ;

        /** Words to search the price list with. */
        val searchWords: String
            get() = when (this) {
                Mot -> "MOT type 1"
                SharpSand -> "sharp sand"
                SoftSand -> "soft sand"
                else -> label
            }
    }

    data class Request(val kind: Kind, val areaM2: Double, val depthM: Double, val depthGiven: Boolean)

    data class Estimate(val request: Request, val volumeM3: Double, val tonnes: Double)

    data class Option(val item: SupplierPrice, val units: Int, val unitM3: Double?, val total: Double?, val sizeGuessed: Boolean)

    private val NUMBER = """(\d+(?:\.\d+)?)"""
    private val AREA = Regex("""$NUMBER\s*(?:m2|m²|sq\.?\s?m|square met(?:re|er)s?|sqm|metres? squared|meters? squared)""")
    private val SIDES = Regex("""$NUMBER\s*m?(?:etres?|eters?)?\s*(?:by|x|×)\s*$NUMBER\s*m(?:etres?|eters?)?\b""")
    private val SIDES_BARE = Regex("""$NUMBER\s*(?:by|x|×)\s*$NUMBER\b""")
    private val DEPTH = Regex("""$NUMBER\s*(mm|millimet(?:re|er)s?|cm|centimet(?:re|er)s?|inch(?:es)?|in\b|"|m\b)""")

    /** A materials question, or null when the sentence is something else. */
    fun parse(text: String): Request? {
        val lower = text.lowercase(Locale.UK).replace(",", "")
        // "Price up bark for 72m2", "what would it cost", "work out compost for…"
        // are the same question as "how much bark".
        val asks = Regex(
            """\b(how much|how many|what do i need|what would i need|quantity|enough|price|prices|pricing|priced|""" +
                """cost|costs|costing|quote|work out|calculate|estimate)\b""",
        ).containsMatchIn(lower)
        if (!asks) return null
        val kind = Kind.entries.firstOrNull { kind -> kind.words.any { Regex("\\b${Regex.escape(it)}\\b").containsMatchIn(lower) } }
            ?: return null
        val area = AREA.find(lower)?.groupValues?.get(1)?.toDoubleOrNull()
            ?: SIDES.find(lower)?.let { it.groupValues[1].toDouble() * it.groupValues[2].toDouble() }
            ?: SIDES_BARE.find(lower)?.let { it.groupValues[1].toDouble() * it.groupValues[2].toDouble() }
            ?: return null
        // The depth is the measurement that is not part of the area.
        val areaText = AREA.find(lower)?.value ?: SIDES.find(lower)?.value ?: SIDES_BARE.find(lower)?.value.orEmpty()
        val depth = DEPTH.findAll(lower.replace(areaText, " ")).firstNotNullOfOrNull { match ->
            val value = match.groupValues[1].toDouble()
            when {
                match.groupValues[2].startsWith("mm") || match.groupValues[2].startsWith("milli") -> value / 1000
                match.groupValues[2].startsWith("cm") || match.groupValues[2].startsWith("centi") -> value / 100
                match.groupValues[2].startsWith("in") || match.groupValues[2] == "\"" -> value * 0.0254
                match.groupValues[2] == "m" && value <= 1 -> value
                else -> null
            }
        }
        if (area <= 0 || area > 100_000) return null
        return Request(kind, area, depth ?: kind.defaultDepthM, depthGiven = depth != null)
    }

    fun estimate(request: Request): Estimate {
        val volume = request.areaM2 * request.depthM * (1 + request.kind.extra)
        return Estimate(request, volume, volume * request.kind.density)
    }

    /** How much one unit of [item] holds, in cubic metres, and whether that is a guess. */
    internal fun unitVolume(item: SupplierPrice, kind: Kind): Pair<Double, Boolean>? {
        val text = (item.size + " " + item.name).lowercase(Locale.UK)
        Regex("""(\d+(?:\.\d+)?)\s*(?:m3|m³|cubic met)""").find(text)?.let { return it.groupValues[1].toDouble() to false }
        Regex("""(\d+(?:\.\d+)?)\s*(?:kg|kilo)""").find(text)?.let {
            return it.groupValues[1].toDouble() / 1000 / kind.density to false
        }
        Regex("""(\d+(?:\.\d+)?)\s*(?:tonne|ton)\b""").find(text)?.let { return it.groupValues[1].toDouble() / kind.density to false }
        Regex("""(\d+)\s*(?:l|lt|ltr|litre|liter)s?\b""").find(text)?.let { return it.groupValues[1].toDouble() / 1000 to false }
        if ("bulk bag" in text || "jumbo" in text) return kind.bulkBagM3 to true
        return null
    }

    /** Price-list options for the estimate, cheapest total first. */
    fun options(estimate: Estimate, items: List<SupplierPrice>): List<Option> {
        val kind = estimate.request.kind
        return PriceList.search(items, kind.searchWords, limit = 30)
            .filter { item -> kind.words.any { word -> (item.name + " " + item.category).lowercase(Locale.UK).contains(word) } }
            .map { item ->
                val unit = unitVolume(item, kind)
                if (unit == null) {
                    Option(item, 0, null, null, sizeGuessed = false)
                } else {
                    val units = ceil(estimate.volumeM3 / unit.first - 1e-9).toInt().coerceAtLeast(1)
                    Option(item, units, unit.first, units * item.priceIncVat, unit.second)
                }
            }
            .sortedWith(compareBy<Option> { it.total == null }.thenBy { it.total ?: Double.MAX_VALUE })
    }

    private fun Double.trim(places: Int = 2): String =
        String.format(Locale.UK, "%.${places}f", this).trimEnd('0').trimEnd('.')

    /** The spoken or typed answer. */
    fun answer(estimate: Estimate, options: List<Option>, supplier: String?, checked: String?): String {
        val request = estimate.request
        val depthCm = request.depthM * 100
        val depthText = if (request.depthGiven) "${depthCm.trim(1)} cm" else "${depthCm.trim(1)} cm (the usual depth for ${request.kind.label})"
        val extraPct = (request.kind.extra * 100).toInt()
        val base = "${request.areaM2.trim(1)} m² at $depthText needs about ${estimate.volumeM3.trim()} m³ of ${request.kind.label}" +
            " (${estimate.tonnes.trim(1)} tonnes), including $extraPct% extra for settling."
        val priced = options.filter { it.total != null }.take(2)
        if (priced.isEmpty()) {
            val listed = options.firstOrNull()
            return if (listed != null) {
                "$base ${listed.item.label} is ${PriceList.money(listed.item.priceIncVat)} at $supplier, but its size isn't stated, so I can't count how many."
            } else {
                base
            }
        }
        val lines = priced.joinToString("; or ") { option ->
            val guess = if (option.sizeGuessed) ", assuming about ${option.unitM3!!.trim()} m³ a bag" else ""
            "${option.units} × ${option.item.label} at ${PriceList.money(option.item.priceIncVat)} = ${PriceList.money(option.total!!)}$guess"
        }
        return "$base From $supplier (checked $checked, including VAT): $lines."
    }
}

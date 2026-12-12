package uk.co.jwgardenservices.crm.voice

import java.util.Locale
import uk.co.jwgardenservices.crm.domain.round2

/**
 * A one-off invoice asked for in words: work that was never a logged visit.
 *
 *   "invoice Peter £450 for fencing"
 *   "raise a one-off invoice for Dan and Amy, £120 for hedge trimming"
 *   "bill Peter 6 fence panels at £45 each and £60 for waste removal"
 *   "charge Hazel 80 quid for the delivery"
 *
 * Only reads the money and what it is for; the client is found by the runner
 * from the names it knows (and must already be a client). An amount is what
 * tells this apart from "raise an invoice for Peter", which bills his
 * unbilled visits.
 */
object OneOffInvoiceRequests {

    data class Item(val description: String, val quantity: Double, val unitPrice: Double) {
        val amount: Double get() = round2(quantity * unitPrice)
    }

    private const val MONEY = """(?:£\s?(\d[\d,]*(?:\.\d{1,2})?)|(\d[\d,]*(?:\.\d{1,2})?)\s*(?:pounds?|quid))"""

    /** "raise / do / make a (one-off) invoice", "invoice X", "bill X", "charge X". */
    private val ASKS = Regex(
        """^(?:(?:hi|hey|right|ok|okay|so)\b[ ,]*)?(?:(?:can|could|would) you |please |i need to |i want to |let's )?""" +
            """(?:(?:raise|do|make|create|draft|write|draw up|put together|send|start)\s+(?:me\s+)?(?:a|an)\s+(?:one[- ]?off\s+)?invoice|""" +
            """(?:a|an)\s+one[- ]?off\s+invoice|invoice|bill|charge)\b""",
    )
    private val ONE_OFF = Regex("""\bone[- ]?off\b""")

    /** "6 fence panels at £45 (each)" */
    private val AT_EACH = Regex(
        """(\d+(?:\.\d+)?)\s+([a-z][a-z' -]*?)\s+(?:at|@)\s+$MONEY(?:\s*(?:each|a piece|per \w+))?""",
    )

    /** "£450 for fencing", "80 quid for the delivery" */
    private val FOR_AFTER = Regex("""$MONEY\s+(?:for|of)\s+(.+?)(?=\s*(?:,|\band\b\s*(?:£|\d)|$))""")

    /** "for fencing, £450" / "for the fence £450" */
    private val FOR_BEFORE = Regex("""\bfor\s+([a-z][a-z' -]*?)[\s,:-]+$MONEY""")

    fun parse(text: String): List<Item>? {
        val lower = text.lowercase(Locale.UK).replace("’", "'").replace(Regex("\\s+"), " ").trim().trimEnd('.', '!', '?')
        if (!ASKS.containsMatchIn(lower) && !ONE_OFF.containsMatchIn(lower)) return null
        if (!Regex(MONEY).containsMatchIn(lower)) return null
        // Questions about money owed are not invoices to raise.
        if (Regex("""\b(has|have|did|does|owe|owes|owed|paid)\b""").containsMatchIn(lower)) return null

        val items = mutableListOf<Item>()
        var rest = lower
        AT_EACH.findAll(lower).forEach { m ->
            val quantity = m.groupValues[1].toDoubleOrNull() ?: return@forEach
            val price = money(m.groupValues[3], m.groupValues[4]) ?: return@forEach
            items += Item(tidy(m.groupValues[2]), quantity, price)
            rest = rest.replace(m.value, " ")
        }
        FOR_AFTER.findAll(rest).forEach { m ->
            val price = money(m.groupValues[1], m.groupValues[2]) ?: return@forEach
            val description = tidy(m.groupValues[3])
            if (description.isNotEmpty()) items += Item(description, 1.0, price)
        }
        if (items.isEmpty()) {
            FOR_BEFORE.findAll(rest).forEach { m ->
                val price = money(m.groupValues[2], m.groupValues[3]) ?: return@forEach
                // "for Dan and Amy for the fence £300": what it's for is after the last "for".
                val description = tidy(" ${m.groupValues[1]}".substringAfterLast(" for "))
                if (description.isNotEmpty()) items += Item(description, 1.0, price)
            }
        }
        return items.filter { it.unitPrice > 0 && it.description.isNotEmpty() }.takeIf { it.isNotEmpty() }
    }

    private fun money(pounds: String, words: String): Double? =
        (pounds.ifEmpty { words }).replace(",", "").toDoubleOrNull()?.let { round2(it) }

    /** "the new fence please" → "New fence"; drops a trailing "to Peter's invoice" or "for Peter". */
    private fun tidy(raw: String): String {
        var text = raw.trim()
            .replace(Regex("""\s+(?:to|on)\s+(?:the\s+|their\s+|his\s+|her\s+)?\S*\s*(?:invoice|bill)\b.*$"""), "")
            .replace(Regex("""\s+(?:please|thanks|thank you|cheers|each|a piece)$"""), "")
            .replace(Regex("""^(?:the|some|a|an)\s+"""), "")
            .trim(' ', ',', '.', '-')
        if (text.length > 80) text = text.take(80).trimEnd()
        return text.replaceFirstChar { it.uppercase() }
    }

    fun total(items: List<Item>): Double = round2(items.sumOf { it.amount })

    /** "Fence panels 6 at £45, Waste removal £60": for the read-back. */
    fun describe(items: List<Item>, money: (Double) -> String): String =
        items.joinToString(", ") { item ->
            if (item.quantity == 1.0) {
                "${item.description} ${money(item.unitPrice)}"
            } else {
                val qty = if (item.quantity % 1.0 == 0.0) item.quantity.toLong().toString() else item.quantity.toString()
                "${item.description}, $qty at ${money(item.unitPrice)}"
            }
        }
}

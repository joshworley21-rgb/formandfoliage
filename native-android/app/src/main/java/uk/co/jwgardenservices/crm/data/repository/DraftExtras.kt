package uk.co.jwgardenservices.crm.data.repository

import kotlinx.coroutines.flow.first
import uk.co.jwgardenservices.crm.data.model.VisitDraft
import uk.co.jwgardenservices.crm.domain.round2
import java.util.Locale

/**
 * Adding something to an invoice already in drafts ("add £62 for plants to
 * Hazel's invoice"). A draft's lines come from its visits, and a visit's
 * materials become their own named line, so the charge goes onto the latest
 * visit on the invoice as materials, and the invoice is rebuilt.
 */
object DraftExtras {

    data class Request(val amount: Double, val note: String)

    private val ADD = Regex(
        """\b(?:add|put|include|stick|chuck)\s+(?:on\s+)?(?:another\s+|an extra\s+|extra\s+)?£\s?(\d+(?:\.\d{1,2})?)""" +
            """(?:\s*(?:pounds?|quid))?(?:\s+(?:for|of|on|towards))?\s*(.*)$""",
    )
    private val TAIL = Regex(
        """\s+(?:to|on|onto|into|in)\s+(?:the\s+|their\s+|his\s+|her\s+)?(?:.*?)(?:invoice|draft|bill)\b.*$""",
    )

    /** "add £62 for plants to Hazel's invoice" → £62, "plants". Null when it isn't one. */
    fun parse(text: String): Request? {
        val lower = text.lowercase(Locale.UK).replace("’", "'").replace(",", " ").replace(Regex("\\s+"), " ").trim()
        if (!Regex("""\b(invoice|draft|drafted|bill)\b""").containsMatchIn(lower)) return null
        val m = ADD.find(lower) ?: return null
        val amount = m.groupValues[1].toDoubleOrNull()?.takeIf { it > 0 } ?: return null
        val note = TAIL.replace(" " + m.groupValues[2], "").trim().trim('.', '!', '?')
            .removePrefix("the ").removePrefix("some ").trim()
        return Request(round2(amount), note.ifBlank { "extras" })
    }

    /** "Un-draft it", "put it back to unbilled": turn the draft back into unbilled work. */
    fun wantsUndraft(text: String): Boolean =
        Regex("""\b(un ?draft|undraft|un-draft|back to unbilled|back into unbilled|cancel the draft|scrap the draft|delete the draft|bin the draft)\b""")
            .containsMatchIn(text.lowercase(Locale.UK))

    /** What happened, for the reply. */
    data class Outcome(val visitDate: String, val rebuilt: Boolean, val newTotal: Double?)

    /**
     * Put [request] on the latest visit of draft [invoiceId], then rebuild it
     * ([sync] first, so the server has the change). Not rebuilt (no signal)
     * leaves the visit changed and the invoice to catch up on Rebuild.
     */
    suspend fun addToDraft(
        repository: CrmRepository,
        invoiceId: String,
        request: Request,
        sync: suspend () -> Unit,
    ): Outcome {
        val invoice = repository.observeInvoices().first().firstOrNull { it.id == invoiceId }
            ?: error("That invoice isn't here any more")
        require(invoice.status == "draft") { "${invoice.number} has been sent, so it can't be changed" }
        val visit = repository.observeVisits().first()
            .filter { it.invoiceId == invoiceId && !it.missed }
            .maxByOrNull { it.visitDate }
            ?: error("${invoice.number} has no visits to add it to")
        val note = listOfNotNull(visit.materialsNote?.trim()?.takeIf { it.isNotEmpty() }, request.note)
            .joinToString(", ")
        repository.saveVisit(
            VisitDraft(
                id = visit.id,
                clientId = visit.clientId,
                visitDate = visit.visitDate,
                hours = visit.hours,
                materialsCost = round2(visit.materialsCost + request.amount),
                materialsNote = note,
                description = visit.description,
                amount = round2(visit.amount + request.amount),
                missed = visit.missed,
            ),
        )
        val rebuilt = runCatching {
            sync()
            repository.rebuildInvoice(invoiceId)
        }.getOrNull()
        return Outcome(visit.visitDate, rebuilt != null, rebuilt?.total)
    }
}

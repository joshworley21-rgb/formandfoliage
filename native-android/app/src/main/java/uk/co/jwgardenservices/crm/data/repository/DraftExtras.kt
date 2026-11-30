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
        val rest = m.groupValues[2].trim().trimEnd('.', '!', '?')
        // "for plants" straight after the amount, or after the invoice
        // ("add £62 to Hazel's invoice in drafts for plants").
        val raw = if (Regex("""^(?:to|on|onto|into|in)\b""").containsMatchIn(rest)) {
            Regex("""\b(?:for|of)\s+(.+)$""").find(rest)?.groupValues?.get(1).orEmpty()
        } else {
            rest
        }
        val note = TAIL.replace(" $raw", "").trim().trim('.', '!', '?')
            .removePrefix("the ").removePrefix("some ").trim()
        return Request(round2(amount), note.ifBlank { "extras" })
    }

    /** "Change the extras to plants for trough": relabel a line on a draft. */
    data class Rename(val from: String, val to: String)

    private val RENAME = Regex(
        """^(?:can you |could you |please |just )?(?:change|rename|relabel|call|make|update) (?:the )?(.+?) (?:line |item )?(?:to|into|as) (?:say |read |be )?(.+?)(?: on (?:the |their |his |her )?.*?(?:invoice|draft))?$""",
    )

    fun parseRename(text: String): Rename? {
        val lower = text.lowercase(Locale.UK).replace("’", "'").trim().trimEnd('.', '!', '?')
        val m = RENAME.find(lower) ?: return null
        val from = m.groupValues[1].removeSuffix(" line").removeSuffix(" item").trim()
        val to = m.groupValues[2].trim()
        if (from.isBlank() || to.isBlank() || from.split(' ').size > 4 || to.split(' ').size > 8) return null
        return Rename(from, to)
    }

    /**
     * Relabel the materials named [rename.from] on a draft's visits (the draft
     * with exactly one such line, or [invoiceId] when given). Null when no
     * draft line has that name, so the sentence can mean something else.
     */
    suspend fun renameOnDraft(
        repository: CrmRepository,
        rename: Rename,
        invoiceId: String?,
        sync: suspend () -> Unit,
    ): Pair<String, Boolean>? {
        val drafts = repository.observeInvoices().first().filter { it.status == "draft" }.associateBy { it.id }
        val matches = repository.observeVisits().first().filter { v ->
            v.invoiceId != null && v.invoiceId in drafts && (invoiceId == null || v.invoiceId == invoiceId) &&
                v.materialsNote?.lowercase(Locale.UK)?.contains(rename.from) == true
        }
        val invoiceIds = matches.mapNotNull { it.invoiceId }.distinct()
        if (invoiceIds.size != 1) return null
        val target = invoiceIds.single()
        val to = rename.to.replaceFirstChar { it.uppercase() }
        for (visit in matches) {
            val note = visit.materialsNote!!.replace(Regex(Regex.escape(rename.from), RegexOption.IGNORE_CASE), to)
            repository.saveVisit(
                VisitDraft(
                    id = visit.id, clientId = visit.clientId, visitDate = visit.visitDate, hours = visit.hours,
                    materialsCost = visit.materialsCost, materialsNote = note, description = visit.description,
                    amount = visit.amount, missed = visit.missed,
                ),
            )
        }
        val rebuilt = runCatching { sync(); repository.rebuildInvoice(target) }.isSuccess
        return (drafts[target]?.number ?: "the draft") to rebuilt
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

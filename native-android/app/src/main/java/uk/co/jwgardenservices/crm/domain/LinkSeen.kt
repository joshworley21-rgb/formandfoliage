package uk.co.jwgardenservices.crm.domain

import uk.co.jwgardenservices.crm.data.model.Invoice
import java.time.Duration
import java.time.Instant

/** Whether the client has opened the invoice link: "Seen 2h ago · opened 3 times". */
data class LinkSeen(val label: String, val seen: Boolean)

/** Null for drafts, paid invoices and ones never sent as a link. */
fun linkSeen(invoice: Invoice, now: Instant = Instant.now()): LinkSeen? {
    if (invoice.status != "sent" || !invoice.linkCreated) return null
    val last = parseTimestamp(invoice.linkLastOpenedAt) ?: return LinkSeen("Not opened yet", seen = false)
    val parts = mutableListOf("Seen ${agoLabel(Duration.between(last, now))}")
    if (invoice.linkOpenCount > 1) parts += "opened ${invoice.linkOpenCount} times"
    if (invoice.linkPdfAt != null) parts += "PDF saved"
    return LinkSeen(parts.joinToString(" · "), seen = true)
}

internal fun agoLabel(gap: Duration): String {
    val mins = gap.toMinutes().coerceAtLeast(0)
    return when {
        mins < 5 -> "just now"
        mins < 60 -> "$mins min ago"
        mins < 24 * 60 -> "${mins / 60}h ago"
        mins < 48 * 60 -> "yesterday"
        else -> "${mins / (24 * 60)} days ago"
    }
}

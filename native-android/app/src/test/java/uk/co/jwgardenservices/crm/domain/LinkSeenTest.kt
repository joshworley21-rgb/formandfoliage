package uk.co.jwgardenservices.crm.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import uk.co.jwgardenservices.crm.data.model.Invoice
import java.time.Instant

class LinkSeenTest {
    private val now = Instant.parse("2026-12-20T12:00:00Z")
    private fun invoice(status: String = "sent", link: Boolean = true, last: String? = null, count: Int = 0, pdf: String? = null) =
        Invoice(
            id = "i1", userId = "u", clientId = "c", number = "JW-1", issueDate = "2026-12-20", status = status,
            linkCreated = link, linkLastOpenedAt = last, linkOpenCount = count, linkPdfAt = pdf,
        )

    @Test fun notOpened() = assertEquals(LinkSeen("Not opened yet", false), linkSeen(invoice(), now))

    @Test fun seenWithDetail() = assertEquals(
        LinkSeen("Seen 2h ago · opened 3 times · PDF saved", true),
        linkSeen(invoice(last = "2026-12-20T09:55:00+00:00", count = 3, pdf = "2026-12-20T09:56:00Z"), now),
    )

    @Test fun seenDaysAgo() = assertEquals("Seen 4 days ago", linkSeen(invoice(last = "2026-12-16T10:00:00Z", count = 1), now)?.label)

    @Test fun nothingForDraftsPaidOrEmailOnly() {
        assertNull(linkSeen(invoice(status = "draft"), now))
        assertNull(linkSeen(invoice(status = "paid", last = "2026-12-19T10:00:00Z"), now))
        assertNull(linkSeen(invoice(link = false), now))
    }
}

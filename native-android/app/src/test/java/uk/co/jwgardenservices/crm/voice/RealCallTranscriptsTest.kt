package uk.co.jwgardenservices.crm.voice

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Sentences exactly as the recogniser wrote them on real calls, with what
 * they should have meant. Each one here was misread once; this keeps them
 * from coming back. Add to it whenever a call goes wrong.
 */
class RealCallTranscriptsTest {
    private val cases = listOf(
        // 30 Nov: the WhatsApp request went to "who owes me".
        "Can you draft a message for Invoice to LOUISA and GEORGE via WHATSAPP" to SpokenIntent.RaiseInvoice,
        // 30 Nov: "unbilled visits" read the list instead of raising.
        "Can, you raise an invoice for all umvisited, all unbilled visits to LOUISA and GEORGE" to SpokenIntent.RaiseInvoice,
        // 30 Nov: statements about the invoice in drafts.
        "SO, there is an invoice for LOUISA and GEORGE" to SpokenIntent.RaiseInvoice,
        "I haven't sent them an invoice, yet" to SpokenIntent.RaiseInvoice,
        "It's in draft invoices" to SpokenIntent.RaiseInvoice,
        // Still what they always were.
        "who owes me money" to SpokenIntent.CheckDebtors,
        "what's unbilled" to SpokenIntent.Unbilled, // was a web search before 30 Nov
        "what's outstanding" to SpokenIntent.CheckDebtors,
        "raise an invoice for Simon" to SpokenIntent.RaiseInvoice,
    )

    @Test
    fun realTranscriptsMeanWhatTheOwnerMeant() {
        val wrong = cases.mapNotNull { (said, meant) ->
            val got = IntentRules.classify(said).intent
            if (got == meant) null else "\"$said\" -> $got (wanted $meant)"
        }
        assertEquals(wrong.joinToString("\n"), 0, wrong.size)
    }

    @Test
    fun draftingANewInvoiceIsNotTakenForAnOldOne() {
        assertEquals(false, InvoiceRequests.wantsExistingInvoice("draft an invoice for Simon"))
        assertEquals(true, InvoiceRequests.wantsExistingInvoice("it's in draft invoices"))
    }
}

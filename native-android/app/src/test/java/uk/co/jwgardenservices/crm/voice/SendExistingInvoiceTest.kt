package uk.co.jwgardenservices.crm.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SendExistingInvoiceTest {
    @Test
    fun theOwnersWordsFindTheDraft() {
        assertTrue(InvoiceRequests.wantsExistingInvoice("Can you draft a message for Invoice to LOUISA and GEORGE via WHATSAPP"))
        assertTrue(InvoiceRequests.wantsExistingInvoice("send Louisa and George their invoice"))
        assertTrue(InvoiceRequests.wantsExistingInvoice("email the invoice to Simon"))
    }

    @Test
    fun raisingANewOneIsLeftAlone() {
        assertFalse(InvoiceRequests.wantsExistingInvoice("raise an invoice for Simon and send it"))
        assertFalse(InvoiceRequests.wantsExistingInvoice("make a new invoice for Simon"))
        assertFalse(InvoiceRequests.wantsExistingInvoice("who owes me money"))
    }
}

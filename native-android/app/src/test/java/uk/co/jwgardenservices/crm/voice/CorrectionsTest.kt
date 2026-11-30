package uk.co.jwgardenservices.crm.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CorrectionsTest {
    @Test
    fun noIMeantRedoesWithWhatWasMeant() {
        assertEquals(Corrections.Correction.Redo("send it on whatsapp"), Corrections.parse("No, I meant send it on WhatsApp."))
        assertEquals(Corrections.Correction.Redo("raise an invoice for simon"), Corrections.parse("no no I said raise an invoice for Simon"))
        assertEquals(Corrections.Correction.Redo("check what simon owes"), Corrections.parse("What I meant was check what Simon owes"))
    }

    @Test
    fun thatsNotWhatIMeantAsks() {
        assertEquals(Corrections.Correction.AskWhat, Corrections.parse("That's not what I meant"))
        assertEquals(Corrections.Correction.AskWhat, Corrections.parse("no, you misheard"))
    }

    @Test
    fun ordinarySentencesAreNotCorrections() {
        assertNull(Corrections.parse("log three hours, I mean four"))
        assertNull(Corrections.parse("I meant it"))
        assertNull(Corrections.parse("no"))
        assertNull(Corrections.parse("what's on today"))
    }

    @Test
    fun invoiceTopicPhrases() {
        assertEquals(InvoiceRequests.TopicAction.WhatsApp, InvoiceRequests.topicAction("WhatsApp it to them"))
        assertEquals(InvoiceRequests.TopicAction.Email, InvoiceRequests.topicAction("send it"))
        assertEquals(InvoiceRequests.TopicAction.Leave, InvoiceRequests.topicAction("leave it in drafts"))
        assertNull(InvoiceRequests.topicAction("send Simon a message about the hedge tomorrow morning please"))
        assertNull(InvoiceRequests.topicAction("send a text"))
    }

    @Test
    fun onlyAnInvoiceWordIsAGuess() {
        assertTrue(IntentRules.isInvoiceGuess("the invoice for Simon", SpokenIntent.CheckDebtors))
        assertFalse(IntentRules.isInvoiceGuess("has Simon paid his invoice", SpokenIntent.CheckDebtors))
        assertFalse(IntentRules.isInvoiceGuess("who owes me", SpokenIntent.CheckDebtors))
        assertFalse(IntentRules.isInvoiceGuess("the invoice for Simon", SpokenIntent.RaiseInvoice))
    }
}

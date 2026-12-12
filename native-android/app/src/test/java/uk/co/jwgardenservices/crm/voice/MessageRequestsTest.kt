package uk.co.jwgardenservices.crm.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageRequestsTest {
    @Test
    fun whoTheMessageIsFor() {
        // 30 Nov, as the recogniser wrote it.
        assertEquals("louisa and george", MessageRequests.recipient("Send me, a message to send to LOUISA and GEORGE"))
        assertEquals("simon", MessageRequests.recipient("draft a WhatsApp for Simon"))
        assertEquals("smiths", MessageRequests.recipient("write a text to the Smiths please"))
        assertEquals("mrs jones", MessageRequests.recipient("message Mrs Jones on WhatsApp"))
        assertEquals("louisa", MessageRequests.recipient("can you send a message to Louisa via WhatsApp"))
    }

    @Test
    fun notAMessageForSomeone() {
        assertNull(MessageRequests.recipient("send it on WhatsApp"))
        assertNull(MessageRequests.recipient("WhatsApp the invoice to Louisa"))
        assertNull(MessageRequests.recipient("what's on today"))
        assertNull(MessageRequests.recipient("send me a message"))
    }

    @Test
    fun clientQuestions() {
        assertTrue(ClientQuestions.asksAboutClient("what's happening with LOUISA and GEORGE"))
        assertTrue(ClientQuestions.asksAboutClient("how are the Smiths doing"))
        assertTrue(ClientQuestions.asksAboutClient("catch me up on Simon"))
        assertFalse(ClientQuestions.asksAboutClient("what's the capital of France"))
    }

    @Test
    fun clientQuestionsAreNotWebLookupsInTheRules() {
        // The rules still say Lookup; the service checks for a client before going online.
        assertEquals(SpokenIntent.Lookup, IntentRules.classify("what's happening with Louisa and George").intent)
    }
}

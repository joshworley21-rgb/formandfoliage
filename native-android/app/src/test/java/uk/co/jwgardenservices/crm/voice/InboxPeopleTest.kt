package uk.co.jwgardenservices.crm.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InboxPeopleTest {
    @Test
    fun `system senders are automatic, people are not`() {
        assertTrue(InboxPeople.automatedSender("noreply@screwfix.com"))
        assertTrue(InboxPeople.automatedSender("no-reply@accounts.google.com"))
        assertTrue(InboxPeople.automatedSender("notifications@stripe.com"))
        assertTrue(InboxPeople.automatedSender("MAILER-DAEMON@mail.example.com"))
        assertFalse(InboxPeople.automatedSender("sarah.jones@gmail.com"))
        assertFalse(InboxPeople.automatedSender("newman@btinternet.com"))
        assertFalse(InboxPeople.automatedSender(null))
    }

    @Test
    fun `a client is always a conversation, paperwork is not`() {
        assertTrue(InboxPeople.isConversation("c1", "noreply@x.com", "invoice"))
        assertTrue(InboxPeople.isConversation(null, "sarah@gmail.com", "enquiry"))
        assertTrue(InboxPeople.isConversation(null, "sarah@gmail.com", null))
        assertFalse(InboxPeople.isConversation(null, "accounts@supplier.co.uk", "supplier"))
        assertFalse(InboxPeople.isConversation(null, "sarah@gmail.com", "spam"))
        assertFalse(InboxPeople.isConversation(null, "noreply@council.gov.uk", "customer"))
    }

    @Test
    fun `the same person groups together`() {
        assertEquals("client:c1", InboxPeople.personKey("c1", "a@b.com", null, "x"))
        assertEquals(
            InboxPeople.personKey(null, "Sarah@Gmail.com ", null, "x"),
            InboxPeople.personKey(null, "sarah@gmail.com", null, "y"),
        )
        assertEquals(
            InboxPeople.personKey(null, null, "+44 7700 900123", "x"),
            InboxPeople.personKey(null, null, "07700900123", "y"),
        )
        assertEquals("web-1", InboxPeople.personKey(null, null, null, "web-1"))
    }
}

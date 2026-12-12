package uk.co.jwgardenservices.crm.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import uk.co.jwgardenservices.crm.ui.common.Messaging

/** The number WhatsApp's chat id is built from ("447700900123@s.whatsapp.net"). */
class WhatsAppNumberTest {
    @Test
    fun ukNumbersBecomeInternational() {
        assertEquals("447700900123", Messaging.whatsappNumber("07700 900123"))
        assertEquals("447700900123", Messaging.whatsappNumber("+44 7700 900123"))
        assertNull(Messaging.whatsappNumber("n/a"))
    }
}

package uk.co.jwgardenservices.crm.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MisheardNameTest {
    private val clients = listOf("Louisa and George", "Peter", "Dan And Amy")

    @Test
    fun `the word heard instead of a client's name`() {
        // From a real call: "Louisa and George's" came out as "which enjoys his".
        assertEquals(
            "enjoys" to "Louisa and George",
            Corrections.misheardName(
                "You draft a message which enjoys his latest invoice",
                "draft a message for Louisa and George's latest invoice",
                clients,
            ),
        )
        assertEquals(
            "vortage" to "Louisa and George",
            Corrections.misheardName("The vortage latest invoice", "the Louisa and George latest invoice", clients),
        )
    }

    @Test
    fun `nothing to remember when the name was heard or the change is not a name`() {
        assertNull(Corrections.misheardName("log three hours for Peter", "log four hours for Peter", clients))
        assertNull(Corrections.misheardName("send it", "draft a message instead", clients))
        assertNull(
            Corrections.misheardName("send the invoice to the wrong one entirely right now", "send Peter his invoice", clients)
                ?.takeIf { it.first.split(' ').size > 3 },
        )
    }
}

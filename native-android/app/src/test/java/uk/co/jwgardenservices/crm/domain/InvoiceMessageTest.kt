package uk.co.jwgardenservices.crm.domain

import org.junit.Assert.assertEquals
import org.junit.Test
import uk.co.jwgardenservices.crm.data.model.Client
import java.time.LocalDate

class InvoiceMessageTest {
    private val today = LocalDate.of(2026, 11, 30)
    private fun client(name: String, greeting: String? = null) = Client(id = "c", userId = "u", name = name, greetingName = greeting)

    @Test
    fun greetingWorkedOutFromTheName() {
        assertEquals("Simon", InvoiceMessage.suggestedGreeting("Simon Price"))
        assertEquals("Louisa and George", InvoiceMessage.suggestedGreeting("Louisa and George"))
        assertEquals("Louisa and George", InvoiceMessage.suggestedGreeting("Louisa Smith & George Smith"))
        assertEquals("Mrs Jones", InvoiceMessage.suggestedGreeting("Mrs Jones"))
        assertEquals("Hazel", InvoiceMessage.suggestedGreeting("Hazel"))
    }

    @Test
    fun aSavedGreetingWins() {
        assertEquals("Lou and George", InvoiceMessage.greetingName(client("Louisa and George", "Lou and George")))
        assertEquals("Simon", InvoiceMessage.greetingName(client("Simon Price", "  ")))
    }

    @Test
    fun monthsTheVisitsFallIn() {
        assertEquals("November", InvoiceMessage.monthsLabel(listOf(LocalDate.of(2026, 11, 5), LocalDate.of(2026, 11, 26)), today))
        assertEquals("October and November", InvoiceMessage.monthsLabel(listOf(LocalDate.of(2026, 11, 5), LocalDate.of(2026, 10, 29)), today))
        assertEquals("December 2025 and January", InvoiceMessage.monthsLabel(listOf(LocalDate.of(2025, 12, 20), LocalDate.of(2026, 1, 8)), today))
    }

    @Test
    fun theWholeMessage() {
        val text = InvoiceMessage.forClient(client("Louisa and George"), listOf(LocalDate.of(2026, 11, 5)), "Josh", today)
        assertEquals(
            "Hi Louisa and George\n\nPlease find attached my invoice for November.\n\n" +
                "Any questions please let me know.\nSee you soon.\nThanks Josh.",
            text,
        )
    }

    @Test
    fun linkReplacesTheAttachmentLine() {
        val text = InvoiceMessage.text("Hazel", "December", "Josh")
        val linked = InvoiceMessage.withLink(text, "https://x.co/i?t=abc")
        assertEquals(
            "Hi Hazel\n\nHere's my invoice for December:\nhttps://x.co/i?t=abc\n\n" +
                "Any questions please let me know.\nSee you soon.\nThanks Josh.",
            linked,
        )
    }

    @Test
    fun linkGoesAtTheEndOfAHandWrittenMessage() {
        assertEquals(
            "Hi Tom, here you go.\n\nYour invoice: https://x.co/i?t=abc",
            InvoiceMessage.withLink("Hi Tom, here you go.  ", "https://x.co/i?t=abc"),
        )
    }
}

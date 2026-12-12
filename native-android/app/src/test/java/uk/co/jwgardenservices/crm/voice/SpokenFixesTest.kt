package uk.co.jwgardenservices.crm.voice

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

/** Lines from real call recordings (Nov 2026), car kit and earbuds. */
class SpokenFixesTest {
    private fun fix(text: String) = SpokenFixes.fix(text)

    @Test
    fun `drop and draw before a message mean draft`() {
        assertEquals("Can you draft me a message", fix("Can you drop me a message"))
        assertEquals("Any draft a message for Louisa", fix("Any draw a message for Louisa"))
        assertEquals("draft an invoice", fix("draw up an invoice"))
    }

    @Test
    fun `what that after via or on means WhatsApp`() {
        assertEquals(
            "Hi, can you raise a message on WhatsApp Louisa and George's invoice",
            fix("Hi, can you raise a message on what that Louisa and George is invoice"),
        )
        assertEquals("send it via WhatsApp", fix("send it via what's up"))
        assertEquals("Any draft a WhatsApp it", fix("Any draft of water sat it"))
        assertEquals("Via WhatsApp.", fix("Bye, WhatsApp."))
    }

    @Test
    fun `invoice misheard next to latest or their`() {
        assertEquals(
            "Can he draft a message for Louisa and George, his latest invoice for some bar?",
            fix("Can he draw a message for Louisa and George, his latest employees for some bar?"),
        )
        assertEquals("for the Reiser and George's latest invoice.", fix("for the Reiser and George's latest step voice."))
        assertEquals(
            "a message to send to Louisa and George with their invoice.",
            fix("a message to send to Louisa and George with their reports."),
        )
    }

    @Test
    fun `a client's possessive heard as is or his`() {
        assertEquals("Louisa and George's latest invoice", fix("Louisa and George his latest invoice"))
        assertEquals("send Dave's invoice", fix("send Dave is invoice"))
        assertEquals("This is invoice twelve", fix("This is invoice twelve"))
    }

    @Test
    fun `please find attached`() {
        assertEquals("Hi Louisa please find attached for the last month", fix("Hi Louisa please find a touchdown for the last month"))
        assertEquals("please find attached your invoice", fix("please find a touch to your invoice"))
    }

    @Test
    fun `ordinary sentences are left alone`() {
        listOf(
            "What's up with Louisa and George",
            "Drop off the green waste on Tuesday",
            "Can you draft a message for invoice to Louisa and George via WhatsApp",
            "I can see there's three visits logged for Louisa and George",
            "Send me the reports for November",
            "So there is an invoice for Louisa and George",
        ).forEach { assertEquals(it, fix(it)) }
    }

    @Test
    fun `fixing twice changes nothing more`() {
        val once = fix("Can you drop me a message on what that with their reports")
        assertEquals(once, fix(once))
    }

    @Test
    fun `cleanup applies the fixes to every transcript`() {
        assertEquals("can you draft me a message", TranscriptCleanup.clean("um can you drop me a message"))
    }

    @Test
    fun `fixed streaming text is understood as a message request`() {
        val names = listOf("Louisa and George")
        val today = LocalDate.of(2026, 11, 30)
        val raw = "Hi, can you raise a message on what that Louisa and George is invoice"
        val fixed = TranscriptCleanup.clean(raw)
        assert(TranscriptChooser.score(fixed, names, today) >= TranscriptChooser.score(raw, names, today))
    }
}

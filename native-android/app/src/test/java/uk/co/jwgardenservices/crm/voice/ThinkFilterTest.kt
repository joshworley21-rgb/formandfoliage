package uk.co.jwgardenservices.crm.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class ThinkFilterTest {
    @Test
    fun `a think block and stray tags are removed`() {
        assertEquals("Friday at 9 works.", ThinkFilter.clean("<think>\nThe customer wants Friday.\n</think>\n\nFriday at 9 works."))
        assertEquals("Friday at 9 works.", ThinkFilter.clean("</think>Friday at 9 works."))
        assertEquals("Friday at 9 works.", ThinkFilter.clean("<think>\n\n</think>Friday at 9 works."))
    }

    @Test
    fun `an unfinished think block shows nothing`() {
        assertEquals("", ThinkFilter.clean("<think>Let me work out the price"))
    }

    @Test
    fun `plain replies and look-alike text are untouched`() {
        assertEquals("Hedge trimmed, £40.", ThinkFilter.clean("Hedge trimmed, £40."))
        assertEquals("I think <thinking> is fine", ThinkFilter.clean("I think <thinking> is fine"))
        assertEquals("a < b", ThinkFilter.clean("a < b"))
    }

    @Test
    fun `tags split across streamed pieces are still caught`() {
        val filter = ThinkFilter()
        val pieces = listOf("<thi", "nk>pondering", " more</th", "ink>Hel", "lo <", "there")
        val out = pieces.joinToString("") { filter.feed(it) } + filter.finish()
        assertEquals("Hello <there", out)
    }

    @Test
    fun `text before a tag is let through straight away`() {
        val filter = ThinkFilter()
        assertEquals("Yes, ", filter.feed("Yes, <"))
        assertEquals("", filter.feed("/think>"))
        assertEquals("Friday.", filter.feed("Friday.") + filter.finish())
    }
}

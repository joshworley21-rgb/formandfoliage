package uk.co.jwgardenservices.crm.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.co.jwgardenservices.crm.data.repository.DraftExtras
import uk.co.jwgardenservices.crm.voice.VoiceLines

class DraftExtrasTest {
    @Test
    fun addingToADraft() {
        // 30 Nov, typed in the chat.
        assertEquals(
            DraftExtras.Request(62.0, "plants"),
            DraftExtras.parse("un draft Hazel Badgers oak invoice and add £62 for plants"),
        )
        assertEquals(DraftExtras.Request(62.0, "plants"), DraftExtras.parse("add £62 for plants to Hazel's invoice"))
        assertEquals(DraftExtras.Request(45.5, "skip hire"), DraftExtras.parse("put £45.50 for skip hire on the Smiths' draft"))
        assertEquals(DraftExtras.Request(30.0, "extras"), DraftExtras.parse("add £30 to Simon's invoice"))
    }

    @Test
    fun notAboutADraft() {
        assertNull(DraftExtras.parse("add £40 for green waste")) // the last visit, not an invoice
        assertNull(DraftExtras.parse("raise an invoice for Simon"))
    }

    @Test
    fun undraft() {
        assertTrue(DraftExtras.wantsUndraft("un draft Hazel's invoice"))
        assertTrue(DraftExtras.wantsUndraft("put Simon's invoice back to unbilled"))
        assertFalse(DraftExtras.wantsUndraft("draft an invoice for Simon"))
    }

    @Test
    fun replyAfterALeadIn() {
        assertEquals("it's ready", VoiceLines.continueSentence("It's ready"))
        assertEquals("Hazel's invoice is in drafts", VoiceLines.continueSentence("Hazel's invoice is in drafts"))
    }

    @Test
    fun jointNamesAreNotCutToOnePerson() {
        assertEquals(
            "It's ready for Louisa and George.",
            VoiceLines.mirrorNames("It's ready for Louisa and George.", "send louisa her invoice", listOf("Louisa and George")),
        )
    }
}

package uk.co.jwgardenservices.crm.voice

import org.junit.Assert.assertEquals
import org.junit.Test

/** From the 30 Nov call: the live recogniser heard nothing, Whisper invented these. */
class InventedTranscriptTest {
    private val clients = listOf("Louisa and George", "Simon Price")

    @Test
    fun inventionsOnSilenceAreDropped() {
        assertEquals("", TranscriptChooser.choose("", "Thank you.", clients))
        assertEquals("", TranscriptChooser.choose("", "Okay.", clients))
        assertEquals("", TranscriptChooser.choose("", "I have several more words.", clients))
        assertEquals("", TranscriptChooser.choose("", "The The The The The The The The", clients))
    }

    @Test
    fun aRealCommandTheLiveRecogniserMissedStillCounts() {
        assertEquals("log three hours at Simon's", TranscriptChooser.choose("", "log three hours at Simon's", clients))
        assertEquals("what's on tomorrow", TranscriptChooser.choose("", "what's on tomorrow", clients))
    }

    @Test
    fun whenBothHeardSomethingNothingChanges() {
        assertEquals("thank you", TranscriptChooser.choose("thank you", "Thank you.", clients))
    }
}

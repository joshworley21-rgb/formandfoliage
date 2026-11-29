package uk.co.jwgardenservices.crm.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceLinesTest {
    @Test
    fun greetingFitsTheTimeOfDay() {
        repeat(30) {
            assertFalse(VoiceLines.pickup(hour = 15).startsWith("Morning"))
            assertFalse(VoiceLines.pickup(hour = 9).startsWith("Afternoon"))
            assertFalse(VoiceLines.pickup(hour = 20).startsWith("Morning"))
        }
        assertEquals("Evening", VoiceLines.partOfDay(19))
    }

    @Test
    fun fillersSayWhatItIsDoing() {
        assertEquals(VoiceLines.FillerTopic.Diary, VoiceLines.fillerTopic("what's on tomorrow"))
        assertEquals(VoiceLines.FillerTopic.Money, VoiceLines.fillerTopic("who owes me money"))
        assertEquals(VoiceLines.FillerTopic.Price, VoiceLines.fillerTopic("how much are oak sleepers"))
        assertEquals(VoiceLines.FillerTopic.Web, VoiceLines.fillerTopic("when should I prune wisteria"))
        assertEquals(VoiceLines.FillerTopic.Action, VoiceLines.fillerTopic("log 3 hours for Smith"))
        assertTrue(VoiceLines.filler(VoiceLines.FillerTopic.Diary, 0).lowercase().let { "diary" in it || "booked" in it || "week" in it })
    }

    @Test
    fun followUpFillersNeverRepeatBackToBack() {
        var last = ""
        repeat(20) {
            val next = VoiceLines.filler(VoiceLines.FillerTopic.General, 1)
            assertNotEquals(last, next)
            last = next
        }
    }
}

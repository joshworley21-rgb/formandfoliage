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

    @org.junit.Test
    fun afterWorkStaysQuietMostOfTheTime() {
        org.junit.Assert.assertNull(VoiceLines.afterWork(5, 0, 900.0, roll = 1))
        org.junit.Assert.assertNull(VoiceLines.afterWork(1, 2, 20.0, roll = 0))
    }

    @org.junit.Test
    fun afterWorkNotesTheLastJobAndBusyDays() {
        val last = VoiceLines.afterWork(2, 0, 50.0, roll = 0)!!
        org.junit.Assert.assertTrue(last, last.contains("today") || last.contains("day done"))
        val busy = VoiceLines.afterWork(4, 2, 50.0, roll = 0)!!
        org.junit.Assert.assertTrue(busy, busy.contains("4"))
        val week = VoiceLines.afterWork(1, 1, 1234.0, roll = 0)!!
        org.junit.Assert.assertTrue(week, week.contains("£1,234"))
    }

    @org.junit.Test
    fun briefingGreetingAsksOnlyWhenTheBriefingDoesNot() {
        val plain = VoiceLines.briefingGreeting("Next up is Simon at 9am.", hour = 8)
        org.junit.Assert.assertTrue(plain, plain.startsWith("Morning") && plain.trimEnd().endsWith("?"))
        val asks = VoiceLines.briefingGreeting("Just wrapping up at Simon's, or onto the next one?", hour = 15)
        org.junit.Assert.assertTrue(asks, asks.endsWith("next one?"))
    }

    @org.junit.Test
    fun pickupAgainIsNotAFreshHello() {
        repeat(10) { org.junit.Assert.assertFalse(VoiceLines.pickupAgain().startsWith("Morning")) }
    }
}

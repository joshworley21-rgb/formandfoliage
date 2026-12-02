package uk.co.jwgardenservices.crm.voice

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class HumanTouchTest {
    private val zone = ZoneId.of("Europe/London")
    private fun at(day: Int, hour: Int, minute: Int = 0) = ZonedDateTime.of(2026, 11, day, hour, minute, 0, 0, zone).toInstant()

    @After
    fun reset() {
        TtsProsody.saysQuid = false
    }

    @Test
    fun whenPhrasesSoundSpoken() {
        val now = at(30, 9, 0) // a Monday
        assertEquals("any minute now", NaturalTime.whenPhrase(at(30, 9, 3), now, zone))
        assertEquals("in about twenty minutes", NaturalTime.whenPhrase(at(30, 9, 19), now, zone))
        assertEquals("in about half an hour", NaturalTime.whenPhrase(at(30, 9, 31), now, zone))
        assertEquals("at half past two", NaturalTime.whenPhrase(at(30, 14, 30), now, zone))
        assertEquals("tomorrow at nine", NaturalTime.whenPhrase(ZonedDateTime.of(2026, 12, 1, 9, 0, 0, 0, zone).toInstant(), now, zone))
        assertEquals("Thursday at quarter to five", NaturalTime.whenPhrase(ZonedDateTime.of(2026, 12, 3, 16, 45, 0, 0, zone).toInstant(), now, zone))
        assertEquals("ten to ten", NaturalTime.clock(LocalTime.of(9, 50)))
        assertEquals("12:07", NaturalTime.clock(LocalTime.of(12, 7)))
    }

    @Test
    fun shortAnswerToAQuestionIsNotSatOn() {
        assertEquals(SmartEndpointing.FAST_MS, SmartEndpointing.waitMs("the smiths", answerPending = true))
        assertEquals(SmartEndpointing.NORMAL_MS, SmartEndpointing.waitMs("the smiths", answerPending = false))
        // A trailing "and" is still a person mid-thought.
        assertEquals(SmartEndpointing.PATIENT_MS, SmartEndpointing.waitMs("two hours and", answerPending = true))
    }

    @Test
    fun moneyFollowsTheOwnersWord() {
        TtsProsody.saysQuid = true
        val round = TtsProsody.forPhonon("That's £180.")
        assertTrue(round, round.contains("180 quid"))
        val pence = TtsProsody.forPhonon("That's £87.50.")
        assertTrue(pence, pence.contains("87 pounds fifty"))
        TtsProsody.saysQuid = false
        assertTrue(TtsProsody.forPhonon("That's £180.").contains("180 pounds"))
    }

    @Test
    fun repliesUseTheNameTheOwnerUsed() {
        val clients = listOf("Simon Price", "Jane Jones", "Mrs Patel")
        assertEquals(
            "Thursday at nine — that's Simon.",
            VoiceLines.mirrorNames("Thursday at nine — that's Simon Price.", "when's simon next", clients),
        )
        assertEquals(
            "Mrs Jones is paid up.",
            VoiceLines.mirrorNames("Jane Jones is paid up.", "has mrs jones paid", clients),
        )
        // Said in full, or not said at all: left as it is.
        assertEquals(
            "Simon Price is next.",
            VoiceLines.mirrorNames("Simon Price is next.", "what's next", clients),
        )
        assertEquals(
            "Simon Price is next.",
            VoiceLines.mirrorNames("Simon Price is next.", "is simon price next", clients),
        )
    }

    @Test
    fun quietMomentNamesTheTopic() {
        repeat(5) { assertTrue(VoiceLines.stillThinking("Thursday").contains("Thursday")) }
    }
}

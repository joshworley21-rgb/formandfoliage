package uk.co.jwgardenservices.crm.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FollowUpTest {
    @Test
    fun swapsTheDay() {
        assertEquals("What's on tomorrow?", FollowUp.expand("And tomorrow?", "What's on today?", null))
        assertEquals("What have I got on thursday?", FollowUp.expand("what about Thursday", "What have I got on Monday?", null))
        assertEquals("How much did I make last week?", FollowUp.expand("And last week?", "How much did I make this week?", null))
    }

    @Test
    fun swapsTheClient() {
        assertEquals(
            "How much has simon paid this year?",
            FollowUp.expand("What about Simon?", "How much has Mrs Jones paid this year?", "Mrs Jones"),
        )
        assertEquals(
            "When is simon's next visit?",
            FollowUp.expand("how about simon", "When is Jones's next visit?", "Mrs Jones"),
        )
    }

    @Test
    fun leavesOrdinarySentencesAlone() {
        assertNull(FollowUp.expand("And tomorrow?", null, null))
        assertNull(FollowUp.expand("Log three hours at Simon's", "What's on today?", null))
        assertNull(FollowUp.expand("And add a note about the gate code being changed", "What's on today?", null))
        assertNull(FollowUp.expand("What about Simon?", "What's on today?", null))
        assertNull(FollowUp.expand("And today?", "What's on today?", null))
        assertNull(FollowUp.expand("what about that one", "How much has Mrs Jones paid?", "Mrs Jones"))
    }
}

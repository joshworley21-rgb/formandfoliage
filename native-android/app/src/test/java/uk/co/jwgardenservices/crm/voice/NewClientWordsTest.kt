package uk.co.jwgardenservices.crm.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import uk.co.jwgardenservices.crm.domain.Frequency
import java.time.DayOfWeek

/** 30 Nov: "can you add client called Peter, in Wilstone. Tuesdays weekly for 4 hours". */
class NewClientWordsTest {
    private val said = "can you add client called Peter, in Wilstone. Tuesdays weekly for 4 hours"

    @Test
    fun nameStopsAtTheComma() {
        assertEquals("Peter", VoiceSlots.newClientName(said))
        assertEquals("Mrs Bell", VoiceSlots.newClientName("new client called Mrs Bell in Tring"))
        assertEquals("Louisa and George", VoiceSlots.newClientName("add a new client Louisa and George"))
    }

    @Test
    fun placeBecomesTheAddress() {
        assertEquals("Wilstone", VoiceSlots.placeIn(said))
        assertEquals("Aston Clinton", VoiceSlots.placeIn("add client called Sue in Aston Clinton every Friday"))
        assertNull(VoiceSlots.placeIn("add client called Sue"))
    }

    @Test
    fun aRepeatingRun() {
        assertEquals(VoiceSlots.Repeat(Frequency.WEEKLY, DayOfWeek.TUESDAY), VoiceSlots.repeatIn(said))
        assertEquals(VoiceSlots.Repeat(Frequency.FORTNIGHTLY, DayOfWeek.FRIDAY), VoiceSlots.repeatIn("fortnightly on Fridays"))
        assertEquals(VoiceSlots.Repeat(Frequency.WEEKLY, DayOfWeek.MONDAY), VoiceSlots.repeatIn("every Monday for 2 hours"))
        assertNull(VoiceSlots.repeatIn("book Simon on Tuesday"))
    }

    // 30 Nov chat: became a client called "In Four Ashes Road".
    private val danAndAmy = "add Dan and Amy as a new client in Four ashes road. 2 hours every fortnight, £35 per hour. starting on the 13th November"

    @Test
    fun addXAsANewClient() {
        assertEquals("Dan and Amy", VoiceSlots.newClientName(danAndAmy))
        assertEquals("Four Ashes Road", VoiceSlots.placeIn(danAndAmy))
        assertEquals(35.0, VoiceSlots.rateIn(danAndAmy)!!, 0.001)
        assertEquals(VoiceSlots.Repeat(Frequency.FORTNIGHTLY, null), VoiceSlots.repeatIn(danAndAmy))
    }
}

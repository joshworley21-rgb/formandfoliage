package uk.co.jwgardenservices.crm.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryRecallTest {

    private val facts = (1..12).map { "Note number $it about nothing" } +
        listOf("Mrs Smith's gate code is 4321", "Van MOT due in March")

    @Test
    fun matchingNotesComeFirst() {
        val picked = MemoryRecall.pick(facts, "What's the gate code at the Smiths?", max = 3)
        assertTrue(picked.contains("Mrs Smith's gate code is 4321"))
        assertEquals(3, picked.size)
    }

    @Test
    fun recentMessagesCountToo() {
        val picked = MemoryRecall.pick(facts, "when is it due?", recent = listOf("my van"), max = 2)
        assertTrue(picked.contains("Van MOT due in March"))
    }

    @Test
    fun newestFillTheRest() {
        val picked = MemoryRecall.pick(facts, "hello there", max = 2)
        assertEquals(listOf("Mrs Smith's gate code is 4321", "Van MOT due in March"), picked)
    }

    @Test
    fun shortListsPassThrough() {
        assertEquals(listOf("a b"), MemoryRecall.pick(listOf("a b"), "anything"))
    }

    @Test
    fun notesAreFoundInDifferentPhrasings() {
        assertEquals("the Smiths have a dog", MemoryRecall.noteIn("Remember that the Smiths have a dog"))
        assertEquals("the Smiths have a dog", MemoryRecall.noteIn("remember the Smiths have a dog."))
        assertEquals("Jones pays cash", MemoryRecall.noteIn("Make a note that Jones pays cash"))
        assertEquals("the van is booked Tuesday", MemoryRecall.noteIn("please don't forget that the van is booked Tuesday"))
    }

    @Test
    fun workAndQuestionsAreNotNotes() {
        assertNull(MemoryRecall.noteIn("note 3 hours at the Smiths"))
        assertNull(MemoryRecall.noteIn("What do you remember?"))
        assertNull(MemoryRecall.noteIn("can you remember what the gate code is"))
        assertNull(MemoryRecall.noteIn("remember"))
    }

    @Test
    fun recallByTopic() {
        assertEquals("the Smiths", MemoryRecall.recallTopic("What do you remember about the Smiths?"))
        assertNull(MemoryRecall.recallTopic("what do you know about the Smiths"))
        assertEquals(listOf("Mrs Smith's gate code is 4321"), MemoryRecall.about(facts, "the Smiths"))
    }
}

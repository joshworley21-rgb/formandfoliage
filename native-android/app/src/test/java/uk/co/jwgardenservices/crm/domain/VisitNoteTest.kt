package uk.co.jwgardenservices.crm.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VisitNoteTest {
    @Test
    fun `the example from the gate`() {
        val note = VisitNote.parse("Two hours at Mrs Smith's, £18 in compost, pruned the wisteria, check the ties next visit.")
        assertEquals(2.0, note.hours!!, 0.0)
        assertEquals(18.0, note.materials!!, 0.0)
        assertEquals("compost", note.materialsNote)
        assertEquals("Pruned the wisteria", note.workDone)
        assertEquals("Check the ties", note.nextTime)
    }

    @Test
    fun `hours said different ways`() {
        assertEquals(2.5, VisitNote.parse("two and a half hours, mowing").hours!!, 0.0)
        assertEquals(1.5, VisitNote.parse("an hour and a half hedge trimming").hours!!, 0.0)
        assertEquals(0.5, VisitNote.parse("half an hour weeding").hours!!, 0.0)
        assertEquals(2.5, VisitNote.parse("2h 30 on the borders").hours!!, 0.0)
        assertEquals(1.5, VisitNote.parse("90 minutes, cut the lawn").hours!!, 0.0)
        assertEquals(3.0, VisitNote.parse("3 hrs").hours!!, 0.0)
    }

    @Test
    fun `several materials add up, and 'next time' can lead`() {
        val note = VisitNote.parse("1.5 hours. £12 of bark and £6.50 for bags. Next time bring the long hedge cutter")
        assertEquals(18.5, note.materials!!, 0.0)
        assertEquals("bark, bags", note.materialsNote)
        assertEquals("Bring the long hedge cutter", note.nextTime)
        assertEquals("", note.workDone)
    }

    @Test
    fun `nothing recognised stays as work done`() {
        val note = VisitNote.parse("tidied the front beds")
        assertNull(note.hours)
        assertNull(note.materials)
        assertNull(note.nextTime)
        assertEquals("Tidied the front beds", note.workDone)
    }

    @Test
    fun `the hours box takes what people type`() {
        assertEquals(2.5, VisitNote.parseHours("2.5")!!, 0.0)
        assertEquals(2.5, VisitNote.parseHours("2,5")!!, 0.0)
        assertEquals(2.5, VisitNote.parseHours("2½")!!, 0.0)
        assertEquals(2.5, VisitNote.parseHours("2:30")!!, 0.0)
        assertEquals(2.5, VisitNote.parseHours("2h 30")!!, 0.0)
        assertEquals(2.5, VisitNote.parseHours("2h30m")!!, 0.0)
        assertEquals(1.75, VisitNote.parseHours("1h 45m")!!, 0.0)
        assertEquals(2.5, VisitNote.parseHours("150m")!!, 0.0)
        assertEquals(1.5, VisitNote.parseHours("90 mins")!!, 0.0)
        assertEquals(1.5, VisitNote.parseHours("1 1/2")!!, 0.0)
        assertEquals(3.0, VisitNote.parseHours("3 hours")!!, 0.0)
        assertNull(VisitNote.parseHours(""))
        assertNull(VisitNote.parseHours("abc"))
        assertNull(VisitNote.parseHours("0"))
        assertNull(VisitNote.parseHours("30"))
    }
}

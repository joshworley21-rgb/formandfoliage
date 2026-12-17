package uk.co.jwgardenservices.crm.data.garden

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class GardenNotesTest {
    private val now = Instant.parse("2026-12-16T10:00:00Z")

    @Test
    fun `entries from before syncing get an id once, and go up`() {
        val old = GardenNotes.decode("""[{"client":"c1","note":"Pruned the wisteria","date":"2026-06-12","due":"2027-01-10"}]""")
        var n = 0
        val withIds = GardenNotes.withIds(old, now) { "id-${++n}" }
        assertEquals("id-1", withIds[0].id)
        assertEquals(now.toString(), withIds[0].changedAt)
        assertEquals(listOf("id-1"), GardenNotes.toUpload(withIds).map { it.id })
        // Run again: the id stays, nothing new is made.
        assertEquals(withIds, GardenNotes.withIds(withIds, now) { "id-${++n}" })
    }

    @Test
    fun `a new phone gets everything from the server`() {
        val merged = GardenNotes.merge(
            emptyList(),
            listOf(GardenNotes.ServerRow("a", "c1", "Fed the roses", "2026-05-01", null, false, "2026-05-01T09:00:00+00:00")),
        )
        assertEquals(1, merged.size)
        assertEquals("Fed the roses", merged[0].note)
        assertTrue(GardenNotes.toUpload(merged).isEmpty())
    }

    @Test
    fun `the newest change wins, and a phone-only entry is kept`() {
        val local = listOf(
            GardenNotes.Entry("a", "c1", "Fed the roses (edited here)", "2026-05-01", "", true, "2026-12-16T09:00:00Z", false),
            GardenNotes.Entry("b", "", "Mower serviced", "2026-12-01", "2027-06-01", false, "", false),
            GardenNotes.Entry("c", "c2", "Not uploaded yet", "2026-12-15", "", false, "2026-12-15T10:00:00Z", false),
        )
        val server = listOf(
            GardenNotes.ServerRow("a", "c1", "Fed the roses", "2026-05-01", null, false, "2026-12-01T09:00:00+00:00"),
            GardenNotes.ServerRow("b", null, "Mower serviced (from the other phone)", "2026-12-01", "2027-06-01", false, "2026-12-10T09:00:00+00:00"),
        )
        val merged = GardenNotes.merge(local, server).associateBy { it.id }
        assertEquals("Fed the roses (edited here)", merged["a"]!!.note)
        assertEquals("Mower serviced (from the other phone)", merged["b"]!!.note)
        assertEquals("Not uploaded yet", merged["c"]!!.note)
        assertEquals(setOf("a", "c"), GardenNotes.toUpload(merged.values.toList()).map { it.id }.toSet())
    }

    @Test
    fun `the upload has equipment as no client and no due date as null`() {
        val payload = GardenNotes.payload(GardenNotes.Entry("x", "", "Strimmer line", "2026-12-16", "", false, "t", false))
        assertEquals("null", payload["client_id"].toString())
        assertEquals("null", payload["due_on"].toString())
        assertEquals("\"Strimmer line\"", payload["note"].toString())
    }
}

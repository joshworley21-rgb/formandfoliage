package uk.co.jwgardenservices.crm.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.co.jwgardenservices.crm.data.model.Client
import uk.co.jwgardenservices.crm.data.model.Visit
import java.time.LocalDate

class ChatHistoryTest {

    private val today = LocalDate.of(2026, 11, 29)

    @Test
    fun readsPeriods() {
        val june = ChatHistory.periods("How much did I make in June?", today).single()
        assertEquals(LocalDate.of(2026, 6, 1), june.from)
        assertEquals(LocalDate.of(2026, 6, 30), june.to)
        val compare = ChatHistory.periods("compare June with June 2025", today)
        assertEquals(listOf(2026, 2025), compare.map { it.from.year })
        val spring = ChatHistory.periods("what did I earn last spring", today).single()
        assertEquals(LocalDate.of(2025, 3, 1), spring.from)
        assertEquals(LocalDate.of(2025, 5, 31), spring.to)
        val thisSpring = ChatHistory.periods("how was spring", today).single()
        assertEquals(LocalDate.of(2026, 3, 1), thisSpring.from)
        val ago = ChatHistory.periods("how busy was I this time last year", today).single()
        assertEquals(LocalDate.of(2025, 11, 1), ago.from)
        assertEquals("2024", ChatHistory.periods("takings for 2024", today).single().label)
        val dec = ChatHistory.periods("what about December", today).single()
        assertEquals(2025, dec.from.year)
        assertTrue(ChatHistory.periods("I may be late", today).isEmpty())
    }

    private val jones = Client(id = "c1", userId = "u", name = "Mr Jones")
    private val smith = Client(id = "c2", userId = "u", name = "Mrs Smith")
    private fun visit(id: String, client: Client, date: String, amount: Double, hours: Double, what: String?) =
        Visit(id = id, userId = "u", clientId = client.id, visitDate = date, hours = hours, amount = amount, description = what)

    private val visits = listOf(
        visit("1", jones, "2026-06-03", 90.0, 3.0, "Hedge cut front and back"),
        visit("2", smith, "2026-06-10", 60.0, 2.0, "Lawn mow"),
        visit("3", jones, "2025-06-12", 75.0, 2.5, "Lawn and edges"),
        visit("4", jones, "2025-09-20", 120.0, 4.0, "Hedge reduction"),
    )

    @Test
    fun totalsForAPeriodAndAClient() {
        val june = ChatHistory.periods("June", today).single()
        val all = ChatHistory.periodLine(june, visits, listOf(jones, smith))
        assertTrue(all, all.contains("£150.00 from 2 visits"))
        assertTrue(all, all.contains("Top: Mr Jones £90.00"))
        val one = ChatHistory.periodLine(june, visits, listOf(jones, smith), jones)
        assertTrue(one, one.contains("for Mr Jones: £90.00 from 1 visits"))
        val years = ChatHistory.yearsLine(jones, visits)!!
        assertTrue(years, years.contains("2025 £195.00 (2 visits); 2026 £90.00 (1 visits)"))
    }

    @Test
    fun findsVisitsByWhatWasDone() {
        val hits = ChatHistory.visitsMatching("When did I last cut the Joneses' hedge?", visits, listOf(jones, smith), jones)
        assertNotNull(hits)
        assertTrue(hits!!, hits.startsWith("Visits mentioning hedge (2 in all"))
        assertTrue(hits, hits.indexOf("3 Jun 2026") < hits.indexOf("2025"))
        assertNull(ChatHistory.visitsMatching("how much did I earn", visits, listOf(jones, smith)))
    }

    @Test
    fun findsEarlierChatsOnlyWhenAsked() {
        val turns = listOf(
            AssistantTurn(true, "The Taylors want a new fence in spring", at = 0L),
            AssistantTurn(false, "Noted.", at = 0L),
        )
        assertNotNull(ChatHistory.chatsMatching("What did I say about the Taylors' fence?", turns))
        assertNull(ChatHistory.chatsMatching("How much is a fence?", turns))
    }

    @Test
    fun snapshotRecognisesFamilyNames() {
        val found = ChatSnapshot.clientsMentioned("When did I last cut the Joneses' hedge?", listOf(jones, smith))
        assertEquals(listOf(jones), found)
        val snapshot = ChatSnapshot.format(
            ChatSnapshot.Data(today = today, clients = listOf(jones, smith), visits = visits),
            "When did I last cut the Joneses' hedge?",
        )
        assertTrue(snapshot, snapshot.contains("Visits mentioning hedge"))
        assertTrue(snapshot, snapshot.contains("Mr Jones by year"))
    }
}

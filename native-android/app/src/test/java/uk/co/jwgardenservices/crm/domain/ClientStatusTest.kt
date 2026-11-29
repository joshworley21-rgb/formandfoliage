package uk.co.jwgardenservices.crm.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import uk.co.jwgardenservices.crm.data.model.Client
import uk.co.jwgardenservices.crm.data.model.Invoice
import uk.co.jwgardenservices.crm.data.model.ScheduledJob
import uk.co.jwgardenservices.crm.data.model.Visit
import java.time.LocalDate
import java.time.ZoneId

class ClientStatusTest {
    private val today = LocalDate.of(2026, 11, 29)
    private val a = Client(id = "a", userId = "u", name = "Adams")
    private val b = Client(id = "b", userId = "u", name = "Brown")
    private val c = Client(id = "c", userId = "u", name = "Clark")

    private val statuses = ClientStatuses.of(
        listOf(a, b, c),
        visits = listOf(
            Visit(id = "1", userId = "u", clientId = "a", visitDate = "2026-11-21", amount = 50.0),
            Visit(id = "2", userId = "u", clientId = "b", visitDate = "2026-11-28", amount = 50.0),
            Visit(id = "3", userId = "u", clientId = "b", visitDate = "2026-11-29", amount = 0.0, missed = true),
        ),
        jobs = listOf(
            ScheduledJob(id = "j", userId = "u", clientId = "c",
                startsAt = today.plusDays(1).atTime(9, 0).atZone(ZoneId.systemDefault()).toOffsetDateTime().toString()),
        ),
        invoices = listOf(
            Invoice(id = "i", userId = "u", clientId = "a", number = "1", issueDate = "2026-11-01", total = 175.0, status = "sent"),
            Invoice(id = "d", userId = "u", clientId = "b", number = "2", issueDate = "2026-11-01", total = 99.0, status = "draft"),
        ),
        today = today,
    )

    @Test
    fun summarisesEachClient() {
        assertEquals(LocalDate.of(2026, 11, 21), statuses["a"]!!.lastVisit)
        assertEquals(175.0, statuses["a"]!!.owed, 0.0)
        assertEquals(LocalDate.of(2026, 11, 28), statuses["b"]!!.lastVisit) // the missed day doesn't count
        assertEquals(0.0, statuses["b"]!!.owed, 0.0) // drafts aren't owed yet
        assertEquals("Next tomorrow", ClientStatuses.line(statuses["c"], today))
        assertEquals("Last yesterday", ClientStatuses.line(statuses["b"], today))
        assertNull(ClientStatuses.line(ClientStatus(null, null, 0.0), today))
    }

    @Test
    fun sorts() {
        val all = listOf(c, b, a)
        assertEquals(listOf("a", "b", "c"), ClientStatuses.sort(all, statuses, ClientSort.Name).map { it.id })
        assertEquals("a", ClientStatuses.sort(all, statuses, ClientSort.Owes).first().id)
        assertEquals("b", ClientStatuses.sort(all, statuses, ClientSort.Recent).first().id)
        assertEquals("c", ClientStatuses.sort(all, statuses, ClientSort.Next).first().id)
    }
}

class ShortAddressTest {
    @Test
    fun keepsFirstLineAndPostcode() {
        assertEquals("4 Mill Lane, HP22 5DF", uk.co.jwgardenservices.crm.ui.clients.shortAddress("4 Mill Lane, Bierton, Aylesbury HP22 5DF"))
        assertEquals("Badgers Oak", uk.co.jwgardenservices.crm.ui.clients.shortAddress("Badgers Oak, Wendover"))
        assertEquals("HP22 5DF", uk.co.jwgardenservices.crm.ui.clients.shortAddress("HP22 5DF"))
        assertNull(uk.co.jwgardenservices.crm.ui.clients.shortAddress("  "))
    }
}

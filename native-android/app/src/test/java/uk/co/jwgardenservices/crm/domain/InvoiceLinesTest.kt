package uk.co.jwgardenservices.crm.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The same cases as supabase/functions/_shared/invoice-lines.test.ts. */
class InvoiceLinesTest {

    private fun visit(
        id: String = "v1",
        date: String = "2026-08-12",
        hours: Double = 3.0,
        description: String? = "Mow, edge, hedge front",
        materials: Double = 0.0,
        note: String? = null,
        amount: Double = 90.0,
    ) = InvoiceLines.VisitIn(id, date, hours, description, materials, note, amount)

    @Test
    fun hourlyVisitIsOneLineThatMultipliesOut() {
        val lines = InvoiceLines.linesForVisit(visit(), fixedPrice = false, hourlyRate = 30.0)
        assertEquals(1, lines.size)
        assertEquals(3.0, lines[0].quantity, 0.0)
        assertEquals(30.0, lines[0].unitPrice, 0.0)
    }

    @Test
    fun materialsGetTheirOwnNamedLine() {
        val lines = InvoiceLines.linesForVisit(visit(materials = 18.0, amount = 108.0, note = "2 bags compost, bark"), false, 30.0)
        assertEquals(2, lines.size)
        assertEquals(90.0, lines[0].amount, 0.0)
        assertEquals("Materials — 2 bags compost, bark", lines[1].description)
        assertEquals("Materials", InvoiceLines.linesForVisit(visit(materials = 4.0, amount = 94.0, note = "  "), false, 30.0)[1].description)
    }

    @Test
    fun dayRateAndMovedRatesBillOneUnit() {
        val fixed = InvoiceLines.linesForVisit(visit(materials = 20.0, amount = 200.0), fixedPrice = true, hourlyRate = 0.0)
        assertEquals(1.0, fixed[0].quantity, 0.0)
        assertEquals(180.0, fixed[0].unitPrice, 0.0)
        val moved = InvoiceLines.linesForVisit(visit(), fixedPrice = false, hourlyRate = 35.0)
        assertEquals(1.0, moved[0].quantity, 0.0)
        assertEquals(90.0, moved[0].unitPrice, 0.0)
        assertEquals("Garden maintenance", InvoiceLines.linesForVisit(visit(description = null), false, 30.0)[0].description)
        assertEquals("Garden maintenance visit", InvoiceLines.linesForVisit(visit(description = " "), true, 0.0)[0].description)
    }

    @Test
    fun repeatVisitsGroupWithTheirDates() {
        val visits = listOf("2026-11-05", "2026-11-12", "2026-11-19", "2026-11-26").mapIndexed { i, d ->
            visit(id = "v$i", date = d, hours = 8.0, description = null, amount = 270.0)
        }
        val lines = InvoiceLines.groupLines(visits.flatMap { InvoiceLines.linesForVisit(it, false, 33.75) })
        assertEquals(1, lines.size)
        // Charged by the hour, so the quantity is the hours and the words say both.
        assertEquals("Garden maintenance — 4 visits, 32 hrs: 5, 12, 19, 26 Nov", lines[0].description)
        assertEquals(32.0, lines[0].quantity, 0.0)
        assertEquals(33.75, lines[0].unitPrice, 0.0)
        assertEquals(1080.0, lines[0].amount, 0.0)
        assertTrue(lines[0].grouped)
    }

    @Test
    fun datesLabelShortensLongRuns() {
        assertEquals("5 Aug, 2 Sep", InvoiceLines.datesLabel(listOf("2026-09-02", "2026-08-05")))
        assertEquals("1 Jan to 1 Dec", InvoiceLines.datesLabel((1..12).map { "2026-%02d-01".format(it) }))
    }

    @Test
    fun loggingNotesNeverReachTheInvoice() {
        val visits = listOf("2026-11-05", "2026-11-12", "2026-11-19", "2026-11-26").mapIndexed { i, d ->
            visit(id = "v$i", date = d, hours = 8.0, amount = 270.0,
                description = listOf(null, "Completed by voice", "Filled in by voice", "Completed by voice")[i])
        }
        val lines = InvoiceLines.groupLines(visits.flatMap { InvoiceLines.linesForVisit(it, true, 0.0) })
        assertEquals(1, lines.size)
        assertEquals("Garden maintenance visit — 4 visits: 5, 12, 19, 26 Nov", lines[0].description)
        assertEquals(1080.0, lines[0].amount, 0.0)
    }

    @Test
    fun dueDaysFollowThePaymentTerms() {
        assertEquals(7, InvoiceLines.dueDaysFromTerms("Payment due within 7 days."))
        assertEquals(30, InvoiceLines.dueDaysFromTerms("30 days net"))
        assertEquals(0, InvoiceLines.dueDaysFromTerms("Due on receipt"))
        assertEquals(null, InvoiceLines.dueDaysFromTerms("Bank transfer please"))
        assertEquals(null, InvoiceLines.dueDaysFromTerms(null))
    }

    @Test
    fun savedLinesReadAsTheWork() {
        assertEquals("Garden maintenance", InvoiceLines.customerText("Logged by voice", fixedPrice = false))
        assertEquals("Garden maintenance visit — 2 visits: 12, 26 Nov", InvoiceLines.customerText("Completed by voice — 2 visits: 12, 26 Nov", fixedPrice = true))
        assertEquals("Hedge cut", InvoiceLines.customerText("Hedge cut", fixedPrice = false))
        assertEquals("Garden maintenance", InvoiceLines.customerText("filled in by voice", fixedPrice = false))
    }

    @Test
    fun hourlyVisitsOfDifferentLengthsBecomeOneLineOfHours() {
        val visits = listOf("2026-11-05" to 3.0, "2026-11-12" to 2.5, "2026-11-19" to 3.0, "2026-11-26" to 2.5)
            .mapIndexed { i, (d, h) -> visit(id = "v$i", date = d, hours = h, description = null, amount = h * 30) }
        val lines = InvoiceLines.groupLines(visits.flatMap { InvoiceLines.linesForVisit(it, false, 30.0) })
        assertEquals(1, lines.size)
        assertEquals("Garden maintenance — 4 visits, 11 hrs: 5, 12, 19, 26 Nov", lines[0].description)
        assertEquals(11.0, lines[0].quantity, 0.0)
        assertEquals(330.0, lines[0].amount, 0.0)
    }

    @Test
    fun materialsComeAfterTheWork() {
        val lines = InvoiceLines.groupLines(
            listOf(
                visit(id = "a", date = "2026-11-05", materials = 62.0, note = "plants", amount = 152.0),
                visit(id = "b", date = "2026-11-12"),
                visit(id = "c", date = "2026-11-19", materials = 18.0, note = "compost", amount = 108.0),
            ).flatMap { InvoiceLines.linesForVisit(it, false, 30.0) },
        )
        assertEquals(
            listOf("Mow, edge, hedge front — 3 visits, 9 hrs: 5, 12, 19 Nov", "Materials — plants", "Materials — compost"),
            lines.map { it.description },
        )
        assertEquals(350.0, lines.sumOf { it.amount }, 0.001)
    }

    @Test
    fun dayRateRoundStaysApartFromOtherWorkAtTheSamePrice() {
        val visits = listOf(
            visit(id = "a", date = "2026-08-05", description = "Garden maintenance visit", amount = 270.0),
            visit(id = "b", date = "2026-08-12", description = "Garden maintenance visit", amount = 270.0),
            visit(id = "c", date = "2026-08-19", description = "Hedge reduction", amount = 270.0),
        )
        val lines = InvoiceLines.groupLines(visits.flatMap { InvoiceLines.linesForVisit(it, true, 0.0) })
        assertEquals(listOf("Garden maintenance visit — 2 visits: 5, 12 Aug", "Hedge reduction"), lines.map { it.description })
        assertEquals(2.0, lines[0].quantity, 0.0)
    }
}

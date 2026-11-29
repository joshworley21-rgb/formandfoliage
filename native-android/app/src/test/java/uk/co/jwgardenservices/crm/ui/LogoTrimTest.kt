package uk.co.jwgardenservices.crm.ui

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Test
import uk.co.jwgardenservices.crm.ui.invoices.InvoicePdf

/** Plain JVM test: no Robolectric, so CI never has to download an Android jar. */
class LogoTrimTest {
    private val white = 0xFFFFFFFF.toInt()
    private val green = 0xFF287832.toInt()

    @Test
    fun trimsBlankBorderAroundTheMark() {
        // 100×60 white logo with a 40×20 green mark at (30, 25).
        val w = 100
        val h = 60
        val pixels = IntArray(w * h) { white }
        for (x in 30 until 70) for (y in 25 until 45) pixels[y * w + x] = green
        assertArrayEquals(intArrayOf(30, 25, 40, 20), InvoicePdf.trimBox(pixels, w, h))
    }

    @Test
    fun trimsTransparentBorder() {
        val w = 20
        val h = 20
        val pixels = IntArray(w * h)
        for (x in 5 until 15) for (y in 2 until 18) pixels[y * w + x] = green
        assertArrayEquals(intArrayOf(5, 2, 10, 16), InvoicePdf.trimBox(pixels, w, h))
    }

    @Test
    fun leavesAnUntrimmableLogoAlone() {
        assertNull(InvoicePdf.trimBox(IntArray(50 * 30) { green }, 50, 30))
        assertNull(InvoicePdf.trimBox(IntArray(50 * 30), 50, 30))
    }
}

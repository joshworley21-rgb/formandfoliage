package uk.co.jwgardenservices.crm.ui

import android.graphics.Bitmap
import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import uk.co.jwgardenservices.crm.ui.invoices.InvoicePdf

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class LogoTrimTest {
    @Test
    fun trimsBlankBorderAroundTheMark() {
        // 100×60 white logo with a 40×20 green mark at (30, 25).
        val logo = Bitmap.createBitmap(100, 60, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        for (x in 30 until 70) for (y in 25 until 45) logo.setPixel(x, y, Color.rgb(40, 120, 50))
        val trimmed = InvoicePdf.trimMargins(logo)
        assertEquals(40, trimmed.width)
        assertEquals(20, trimmed.height)
    }

    @Test
    fun leavesAnUntrimmableLogoAlone() {
        val logo = Bitmap.createBitmap(50, 30, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(40, 120, 50)) }
        assertEquals(50, InvoicePdf.trimMargins(logo).width)
        val blank = Bitmap.createBitmap(50, 30, Bitmap.Config.ARGB_8888)
        assertEquals(50, InvoicePdf.trimMargins(blank).width)
    }
}

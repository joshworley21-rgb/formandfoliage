package uk.co.jwgardenservices.crm.data.repository

import android.graphics.Bitmap
import io.github.jan.supabase.storage.storage
import io.ktor.http.ContentType
import java.io.ByteArrayOutputStream
import uk.co.jwgardenservices.crm.core.Branding
import uk.co.jwgardenservices.crm.ui.invoices.InvoicePdf

/**
 * Keeps a copy of the logo beside the invoices in storage
 * (<user>/branding/logo.png), so an invoice drawn on the server, for the
 * Telegram assistant's Send button, carries the same logo as one drawn here.
 * Uploaded trimmed, exactly as InvoicePdf draws it; only when it has changed.
 */
suspend fun CrmRepository.syncLogo() {
    val context = ServiceLocator.appContext
    val prefs = context.getSharedPreferences("app-branding", android.content.Context.MODE_PRIVATE)
    val file = Branding.logoFile(context)
    val path = "${userId()}/branding/logo.png"
    val bucket = client.storage.from("invoices")
    if (!file.isFile) {
        if (prefs.getString("uploaded", null) != null) {
            runCatching { bucket.delete(path) }
            prefs.edit().remove("uploaded").apply()
        }
        return
    }
    val stamp = "${file.length()}:${file.lastModified()}"
    if (prefs.getString("uploaded", null) == stamp) return
    val logo = Branding.load(context) ?: return
    val trimmed = InvoicePdf.trimMargins(logo)
    val bytes = ByteArrayOutputStream().use { out ->
        trimmed.compress(Bitmap.CompressFormat.PNG, 100, out)
        out.toByteArray()
    }
    bucket.upload(path, bytes) {
        upsert = true
        contentType = ContentType.Image.PNG
    }
    prefs.edit().putString("uploaded", stamp).apply()
}

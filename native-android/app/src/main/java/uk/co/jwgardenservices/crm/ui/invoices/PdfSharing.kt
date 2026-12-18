package uk.co.jwgardenservices.crm.ui.invoices

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File

/** Hand the generated PDF to whichever app the phone uses for files or email. */
object PdfSharing {
    fun share(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file,
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(Intent.createChooser(intent, "Share invoice"))
    }

    private fun pdfIntent(context: Context, file: File, message: String): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file,
        )
        return Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TEXT, message)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    /**
     * Send the PDF straight into WhatsApp (or WhatsApp Business) with the
     * message prefilled — the user just picks the chat. No WhatsApp API, no
     * server work: it is the same share WhatsApp itself handles when a PDF is
     * shared from the Files app. Falls back to the generic chooser when
     * neither WhatsApp variant is installed.
     */
    /**
     * The share into WhatsApp (or Business), or the chooser when neither is
     * installed. With the client's [phone], it goes straight into their chat
     * (WhatsApp's "jid" extra: unofficial but long-standing; if WhatsApp
     * ignores it, the usual chat picker appears instead).
     */
    fun whatsAppIntent(context: Context, file: File, message: String, phone: String? = null): Intent {
        val jid = phone?.let { uk.co.jwgardenservices.crm.ui.common.Messaging.whatsappNumber(it) }
            ?.let { "$it@s.whatsapp.net" }
        for (target in listOf("com.whatsapp", "com.whatsapp.w4b")) {
            val direct = pdfIntent(context, file, message).apply {
                setPackage(target)
                if (jid != null) putExtra("jid", jid)
            }
            if (direct.resolveActivity(context.packageManager) != null) return direct
        }
        return Intent.createChooser(pdfIntent(context, file, message), "Share invoice via WhatsApp")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /** A text message into WhatsApp's chat picker (no number saved for the client). */
    fun shareTextToWhatsApp(context: Context, text: String): Boolean {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        for (target in listOf("com.whatsapp", "com.whatsapp.w4b")) {
            try {
                context.startActivity(Intent(send).setPackage(target))
                return true
            } catch (error: ActivityNotFoundException) {
                // Try WhatsApp Business, then any app.
            }
        }
        return try {
            context.startActivity(Intent.createChooser(send, "Send invoice").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (error: ActivityNotFoundException) {
            false
        }
    }

    /** Into the client's own chat when [phone] is known, else the chat picker. */
    fun shareViaWhatsApp(context: Context, file: File, message: String, phone: String? = null) {
        val intent = whatsAppIntent(context, file, message, phone)
        try {
            context.startActivity(intent)
            return
        } catch (error: ActivityNotFoundException) {
            // Fall through to the older lookup below.
        }
        shareViaWhatsAppLegacy(context, file, message)
    }

    private fun shareViaWhatsAppLegacy(context: Context, file: File, message: String) {
        for (target in listOf("com.whatsapp", "com.whatsapp.w4b")) {
            try {
                context.startActivity(pdfIntent(context, file, message).apply { setPackage(target) })
                return
            } catch (error: ActivityNotFoundException) {
                // Try the next WhatsApp variant, then the chooser.
            }
        }
        context.startActivity(
            Intent.createChooser(pdfIntent(context, file, message), "Share invoice via WhatsApp"),
        )
    }
}

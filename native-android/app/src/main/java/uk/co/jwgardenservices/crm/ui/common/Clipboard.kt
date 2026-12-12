package uk.co.jwgardenservices.crm.ui.common

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context

/**
 * WhatsApp drops any text shared with a document (it only takes captions with
 * photos and videos), so the message goes on the clipboard as WhatsApp opens,
 * ready to paste into the caption box.
 */
object Clipboard {
    fun copy(context: Context, label: String, text: String): Boolean = runCatching {
        context.getSystemService(ClipboardManager::class.java)
            ?.setPrimaryClip(ClipData.newPlainText(label, text)) != null
    }.getOrDefault(false)
}

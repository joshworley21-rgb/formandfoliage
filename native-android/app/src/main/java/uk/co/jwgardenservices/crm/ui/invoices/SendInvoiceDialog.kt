package uk.co.jwgardenservices.crm.ui.invoices

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Chat
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import uk.co.jwgardenservices.crm.data.model.Client
import uk.co.jwgardenservices.crm.data.model.Invoice
import uk.co.jwgardenservices.crm.domain.money
import uk.co.jwgardenservices.crm.ui.common.DialogTitle
import uk.co.jwgardenservices.crm.ui.common.JwDialog

/**
 * The message that goes with the invoice, shown before anything is sent:
 * edit it, then send it by email or WhatsApp. The PDF goes with either.
 */
@Composable
fun SendInvoiceDialog(
    invoice: Invoice,
    client: Client,
    defaultMessage: String,
    /** A message already written (by the secretary), else the usual one. */
    initialMessage: String? = null,
    onDismiss: () -> Unit,
    onEmail: (String) -> Unit,
    onWhatsApp: (String) -> Unit,
) {
    JwDialog(onDismissRequest = onDismiss) {
        SendInvoiceContent(invoice, client, defaultMessage, initialMessage, onDismiss, onEmail, onWhatsApp)
    }
}

/** The Send screen's contents, on their own so they can be drawn in a test. */
@Composable
internal fun ColumnScope.SendInvoiceContent(
    invoice: Invoice,
    client: Client,
    defaultMessage: String,
    initialMessage: String?,
    onDismiss: () -> Unit,
    onEmail: (String) -> Unit,
    onWhatsApp: (String) -> Unit,
) {
    var message by remember(invoice.id, defaultMessage, initialMessage) {
        mutableStateOf(initialMessage?.takeIf { it.isNotBlank() } ?: defaultMessage)
    }
    val hasEmail = !client.email.isNullOrBlank()
    run {
        DialogTitle(
            title = "Send ${invoice.number}",
            description = "${client.name} · ${money(invoice.total)}. The invoice PDF is attached either way.",
        )
        OutlinedTextField(
            value = message,
            onValueChange = { message = it },
            label = { Text("Message") },
            minLines = 7,
            modifier = Modifier.fillMaxWidth(),
        )
        if (message != defaultMessage) {
            TextButton(onClick = { message = defaultMessage }) {
                Icon(Icons.Outlined.Restore, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Back to the usual message")
            }
        }
        Text(
            text = (if (hasEmail) "Email goes to ${client.email}." else "No email address for ${client.name} — add one on their details to email it.") +
                " WhatsApp opens their chat with this message and a link to the invoice, ready to send." +
                if (client.phone.isNullOrBlank()) " Add a mobile number to go straight to their chat." else "",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = { onWhatsApp(message.trim()) },
                enabled = message.isNotBlank(),
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Icon(Icons.Outlined.Chat, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("WhatsApp", maxLines = 1, softWrap = false)
            }
            Button(
                onClick = { onEmail(message.trim()) },
                enabled = hasEmail && message.isNotBlank(),
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Email", maxLines = 1, softWrap = false)
            }
        }
        TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
    }
}

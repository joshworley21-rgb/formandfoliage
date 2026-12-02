package uk.co.jwgardenservices.crm.ui.invoices

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import uk.co.jwgardenservices.crm.data.model.Client
import uk.co.jwgardenservices.crm.data.model.NewInvoiceInput
import uk.co.jwgardenservices.crm.domain.OneOffInvoice
import uk.co.jwgardenservices.crm.domain.money
import uk.co.jwgardenservices.crm.domain.parseDate
import uk.co.jwgardenservices.crm.domain.round2
import uk.co.jwgardenservices.crm.ui.common.DateField
import uk.co.jwgardenservices.crm.ui.common.DialogTitle
import uk.co.jwgardenservices.crm.ui.common.JwDialog
import uk.co.jwgardenservices.crm.ui.common.OptionPicker
import uk.co.jwgardenservices.crm.ui.theme.JwTokens

/**
 * An invoice for work that was never a logged visit: a fencing job, a
 * delivery, a one-off tidy. Typed lines (what, how many, price each), the day
 * the work was done, a due date and notes.
 */
@Composable
internal fun OneOffInvoiceDialog(
    clients: List<Client>,
    vatRate: Double,
    saving: Boolean,
    errorMessage: String?,
    onDismiss: () -> Unit,
    onCreate: (NewInvoiceInput) -> Unit,
) {
    var clientId by remember { mutableStateOf("") }
    var rows by remember { mutableStateOf(listOf(OneOffInvoice.Row())) }
    var workDate by remember { mutableStateOf(LocalDate.now().toString()) }
    var dueDate by remember { mutableStateOf(LocalDate.now().plusDays(14).toString()) }
    var notes by remember { mutableStateOf("") }

    JwDialog(onDismissRequest = onDismiss, maxHeight = 820.dp) {
        OneOffInvoiceContent(
            clients = clients,
            clientId = clientId,
            onClient = { clientId = it },
            rows = rows,
            onRows = { rows = it },
            workDate = workDate,
            onWorkDate = { workDate = it },
            dueDate = dueDate,
            onDueDate = { dueDate = it },
            notes = notes,
            onNotes = { notes = it },
            vatRate = vatRate,
            saving = saving,
            errorMessage = errorMessage,
            onDismiss = onDismiss,
            onCreate = {
                onCreate(OneOffInvoice.input(clientId, rows, workDate, dueDate, notes))
            },
        )
    }
}

/** The form, out of the popup so it can be looked at in a screenshot test. */
@Composable
internal fun ColumnScope.OneOffInvoiceContent(
    clients: List<Client>,
    clientId: String,
    onClient: (String) -> Unit,
    rows: List<OneOffInvoice.Row>,
    onRows: (List<OneOffInvoice.Row>) -> Unit,
    workDate: String,
    onWorkDate: (String) -> Unit,
    dueDate: String,
    onDueDate: (String) -> Unit,
    notes: String,
    onNotes: (String) -> Unit,
    vatRate: Double,
    saving: Boolean,
    errorMessage: String?,
    onDismiss: () -> Unit,
    onCreate: () -> Unit,
) {
    val subtotal = OneOffInvoice.subtotal(rows)
    val vat = round2(subtotal * vatRate / 100.0)
    val unfinished = OneOffInvoice.unfinished(rows)
    val datesValid = (workDate.isBlank() || parseDate(workDate) != null) &&
        (dueDate.isBlank() || parseDate(dueDate) != null)
    val canCreate = OneOffInvoice.canCreate(clientId, rows) && datesValid && !saving

    DialogTitle(
        "One-off invoice",
        "For work that wasn't a logged visit. Add what you did and what it costs.",
    )

    OptionPicker(
        options = clients,
        selected = clients.find { it.id == clientId },
        label = { it?.name ?: "Choose client" },
        onSelect = { onClient(it.id) },
    )

    Text("What it's for", style = MaterialTheme.typography.titleSmall)
    rows.forEachIndexed { index, row ->
        fun update(changed: OneOffInvoice.Row) = onRows(rows.toMutableList().also { it[index] = changed })
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = row.description,
                    onValueChange = { update(row.copy(description = it)) },
                    label = { Text("Description") },
                    placeholder = { Text("Fence panels fitted") },
                    singleLine = true,
                    isError = index in unfinished && row.description.isBlank(),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier.weight(1f),
                )
                if (rows.size > 1) {
                    IconButton(onClick = { onRows(rows.toMutableList().also { it.removeAt(index) }) }) {
                        Icon(Icons.Outlined.Close, contentDescription = "Remove line ${index + 1}")
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = row.quantity,
                    onValueChange = { update(row.copy(quantity = it)) },
                    label = { Text("Qty") },
                    singleLine = true,
                    isError = index in unfinished && (OneOffInvoice.amount(row.quantity) ?: 0.0) <= 0.0,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(0.8f),
                )
                OutlinedTextField(
                    value = row.price,
                    onValueChange = { update(row.copy(price = it)) },
                    label = { Text("£ each") },
                    singleLine = true,
                    isError = index in unfinished && OneOffInvoice.amount(row.price) == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1.3f),
                )
                val lineTotal = OneOffInvoice.line(row, null)?.let { round2(it.quantity * it.unitPrice) }
                Text(
                    lineTotal?.let { money(it) } ?: "—",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                    softWrap = false,
                )
            }
        }
        if (index < rows.lastIndex) HorizontalDivider()
    }
    TextButton(onClick = { onRows(rows + OneOffInvoice.Row()) }) {
        Icon(Icons.Outlined.Add, contentDescription = null)
        Spacer(Modifier.width(6.dp))
        Text("Add another line")
    }

    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        DateField(value = workDate, onValueChange = onWorkDate, label = "Work done", modifier = Modifier.weight(1f))
        DateField(value = dueDate, onValueChange = onDueDate, label = "Due date", modifier = Modifier.weight(1f))
    }

    OutlinedTextField(
        value = notes,
        onValueChange = onNotes,
        label = { Text("Invoice notes") },
        minLines = 2,
        modifier = Modifier.fillMaxWidth(),
    )

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(JwTokens.smallRadius),
        color = MaterialTheme.colorScheme.secondary,
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(
                text = if (vat > 0) "Before VAT: ${money(subtotal)}" else "Total: ${money(subtotal)}",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (vat > 0) FontWeight.Normal else FontWeight.SemiBold,
            )
            if (vat > 0) {
                Text(
                    text = "Total incl. VAT: ${money(subtotal + vat)}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }

    if (unfinished.isNotEmpty()) {
        Text(
            text = "Finish line ${unfinished.first() + 1}: it needs a description, a quantity and a price.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
    if (errorMessage != null) {
        Text(text = errorMessage, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }

    HorizontalDivider()
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = onDismiss, enabled = !saving) { Text("Cancel") }
        Spacer(Modifier.width(6.dp))
        Button(enabled = canCreate, onClick = onCreate) { Text("Create draft") }
    }
}

package uk.co.jwgardenservices.crm.ui.invoices

import androidx.compose.material3.Icon
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.outlined.Add
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import uk.co.jwgardenservices.crm.ui.common.friendly
import android.util.Base64
import android.widget.Toast
import uk.co.jwgardenservices.crm.data.repository.isNetworkFailure
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import uk.co.jwgardenservices.crm.ui.common.JwAlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import uk.co.jwgardenservices.crm.ui.common.SegmentedPillTabs
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import uk.co.jwgardenservices.crm.domain.annualRunningCosts
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uk.co.jwgardenservices.crm.data.model.Client
import uk.co.jwgardenservices.crm.data.model.Invoice
import uk.co.jwgardenservices.crm.data.model.InvoiceEmailEvent
import uk.co.jwgardenservices.crm.data.model.NewInvoiceInput
import uk.co.jwgardenservices.crm.data.model.Settings
import uk.co.jwgardenservices.crm.data.model.Visit
import uk.co.jwgardenservices.crm.domain.formatDateTime
import uk.co.jwgardenservices.crm.domain.daysOverdue
import uk.co.jwgardenservices.crm.domain.formatDayMonth
import uk.co.jwgardenservices.crm.domain.hoursLabel
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.heightIn
import uk.co.jwgardenservices.crm.domain.formatDayMonthYear
import uk.co.jwgardenservices.crm.core.TaxReservePrefs
import uk.co.jwgardenservices.crm.domain.taxReserveAmount
import uk.co.jwgardenservices.crm.domain.money
import uk.co.jwgardenservices.crm.domain.parseDate
import uk.co.jwgardenservices.crm.domain.parseTimestamp
import uk.co.jwgardenservices.crm.ui.CrmViewModel
import uk.co.jwgardenservices.crm.ui.common.DateField
import uk.co.jwgardenservices.crm.ui.common.EmptyState
import uk.co.jwgardenservices.crm.ui.common.ErrorState
import uk.co.jwgardenservices.crm.ui.common.DialogTitle
import uk.co.jwgardenservices.crm.ui.common.JwDialog
import uk.co.jwgardenservices.crm.ui.common.LoadingState
import uk.co.jwgardenservices.crm.ui.common.OptionPicker
import uk.co.jwgardenservices.crm.ui.common.StatusChip
import uk.co.jwgardenservices.crm.ui.theme.JwTheme
import uk.co.jwgardenservices.crm.ui.theme.JwTokens
import uk.co.jwgardenservices.crm.ui.common.CompactScreenHeader
import uk.co.jwgardenservices.crm.ui.common.ForestCard
import uk.co.jwgardenservices.crm.ui.common.JwCard
import uk.co.jwgardenservices.crm.ui.common.PillButton
import uk.co.jwgardenservices.crm.ui.common.PillStyle
import uk.co.jwgardenservices.crm.ui.common.SectionLabel
import uk.co.jwgardenservices.crm.ui.common.StatusTile

// New and draft invoice dialogs, the bill preview and the Ready to bill card, split out of InvoicesScreen.

@Composable
internal fun NewInvoiceDialog(
    clients: List<Client>,
    visits: List<Visit>,
    settings: Settings?,
    saving: Boolean,
    errorMessage: String?,
    onDismiss: () -> Unit,
    onCreate: (NewInvoiceInput) -> Unit,
) {
    val initialClient = remember {
        clients.firstOrNull { client ->
            visits.any { it.clientId == client.id && !it.billed && it.invoiceId == null && !it.missed }
        } ?: clients.firstOrNull()
    }
    var clientId by remember { mutableStateOf(initialClient?.id.orEmpty()) }
    var selected by remember {
        mutableStateOf(
            visits
                .filter { it.clientId == initialClient?.id && !it.billed && it.invoiceId == null && !it.missed }
                .map { it.id }
                .toSet(),
        )
    }
    var retainer by remember { mutableStateOf("0") }
    var retainerDescription by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var dueDate by remember { mutableStateOf(LocalDate.now().plusDays(14).toString()) }

    val available = visits
        .filter { it.clientId == clientId && !it.billed && it.invoiceId == null && !it.missed }
        .sortedBy { it.visitDate }
    val retainerValue = retainer.toDoubleOrNull() ?: 0.0
    val subtotal = available.filter { it.id in selected }.sumOf { it.amount } + retainerValue
    val vatRate = if (settings?.vatRegistered == true) settings.vatRate else 0.0
    val vat = subtotal * vatRate / 100.0
    val dueDateValid = dueDate.isBlank() || parseDate(dueDate) != null
    val canCreate = clientId.isNotBlank() &&
        (selected.isNotEmpty() || retainerValue > 0) &&
        dueDateValid &&
        !saving

    JwDialog(onDismissRequest = onDismiss, maxHeight = 780.dp) {
                DialogTitle("New invoice")

                OptionPicker(
                    options = clients,
                    selected = clients.find { it.id == clientId },
                    label = { it?.name ?: "Choose client" },
                    enabled = true,
                    onSelect = { client ->
                        clientId = client.id
                        selected = visits
                            .filter { it.clientId == client.id && !it.billed && it.invoiceId == null && !it.missed }
                            .map { it.id }
                            .toSet()
                    },
                )

                Text("Unbilled visits", style = MaterialTheme.typography.titleSmall)
                if (available.isEmpty()) {
                    Text(
                        text = "No unbilled visits for this client. You can still invoice a retainer below.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        available.forEach { visit ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = visit.id in selected,
                                    onCheckedChange = { checked ->
                                        selected = if (checked) {
                                            selected + visit.id
                                        } else {
                                            selected - visit.id
                                        }
                                    },
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = parseDate(visit.visitDate)?.formatDayMonthYear()
                                            ?: visit.visitDate,
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    if (!visit.description.isNullOrBlank()) {
                                        Text(
                                            text = visit.description.orEmpty(),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                Text(
                                    text = money(visit.amount),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = retainer,
                        onValueChange = { retainer = it },
                        label = { Text("Retainer / extra (£)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = retainerDescription,
                        onValueChange = { retainerDescription = it },
                        label = { Text("Description") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }

                DateField(
                    value = dueDate,
                    onValueChange = { dueDate = it },
                    label = "Due date",
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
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
                            text = "Before VAT: ${money(subtotal)}",
                            style = MaterialTheme.typography.bodyMedium,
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

                if (errorMessage != null) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                HorizontalDivider()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss, enabled = !saving) { Text("Cancel") }
                    Spacer(Modifier.width(6.dp))
                    Button(
                        enabled = canCreate,
                        onClick = {
                            onCreate(
                                NewInvoiceInput(
                                    clientId = clientId,
                                    visitIds = selected.toList(),
                                    retainerDescription = retainerDescription.trim().ifBlank { null },
                                    retainerAmount = retainerValue,
                                    notes = notes.trim().ifBlank { null },
                                    dueDate = dueDate.trim().ifBlank { null },
                                ),
                            )
                        },
                    ) {
                        Text("Create invoice")
                    }
                }
    }
}

/**
 * Sent, due, and still not paid. Uses the real due date when there is one and
 * falls back to 30 days after issue — matching the web app's corrected rule.
 */
@Composable
internal fun DraftInvoiceDialog(
    invoice: Invoice,
    saving: Boolean,
    errorMessage: String?,
    onDismiss: () -> Unit,
    onSave: (dueDate: String?, notes: String?) -> Unit,
    onRebuild: () -> Unit,
    onAddExtra: (note: String, amount: Double) -> Unit = { _, _ -> },
    onUndraft: () -> Unit = {},
) {
    var extraNote by remember(invoice.id) { mutableStateOf("") }
    var extraAmount by remember(invoice.id) { mutableStateOf("") }
    var dueDate by remember(invoice.id) { mutableStateOf(invoice.dueDate.orEmpty()) }
    var notes by remember(invoice.id) { mutableStateOf(invoice.notes.orEmpty()) }

    JwDialog(onDismissRequest = onDismiss, maxHeight = 720.dp) {
                DialogTitle("Edit ${invoice.number}")
                Text(
                    text = "This invoice has not been sent, so it can still be changed. Once it goes out it is fixed at whatever the customer received.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                DateField(
                    value = dueDate,
                    onValueChange = { dueDate = it },
                    label = "Due date",
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Notes on the invoice") },
                    placeholder = { Text("Thanks — payment within 14 days please.") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )

                if (errorMessage != null) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                Button(
                    onClick = {
                        if (!saving) onSave(dueDate.trim().ifBlank { null }, notes.trim().ifBlank { null })
                    },
                    enabled = !saving,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Save changes")
                }

                HorizontalDivider()

                Text("The lines", style = MaterialTheme.typography.titleSmall)
                Text(
                    text = "The lines come from the visits on this invoice — currently ${money(invoice.total)}. Correct a visit's hours or materials on the Visits screen, then rebuild and the invoice catches up. Its number and date stay as they are.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(
                    onClick = { if (!saving) onRebuild() },
                    enabled = !saving,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Rebuild from visits")
                }

                HorizontalDivider()

                Text("Add to this invoice", style = MaterialTheme.typography.titleSmall)
                Text(
                    text = "Plants, skip hire, a part — it goes on as its own line.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = extraNote,
                    onValueChange = { extraNote = it },
                    label = { Text("What for") },
                    placeholder = { Text("Plants") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = extraAmount,
                    onValueChange = { extraAmount = it.filter { c -> c.isDigit() || c == '.' } },
                    label = { Text("Amount (£)") },
                    singleLine = true,
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                        keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                val extra = extraAmount.toDoubleOrNull()?.takeIf { it > 0 }
                Button(
                    onClick = { if (!saving && extra != null) onAddExtra(extraNote.trim().ifBlank { "Extras" }, extra) },
                    enabled = !saving && extra != null,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (extra != null) "Add ${money(extra)} to ${invoice.number}" else "Add to invoice")
                }

                HorizontalDivider()

                TextButton(
                    onClick = { if (!saving) onUndraft() },
                    enabled = !saving,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Back to unbilled (take this draft apart)", color = MaterialTheme.colorScheme.error)
                }
    }
}

/** The invoice Bill all would create: every visit, the totals, then confirm or back out. */
@Composable
internal fun BillPreviewDialog(
    client: Client,
    visits: List<Visit>,
    vatRate: Double,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    settings: uk.co.jwgardenservices.crm.data.model.Settings? = null,
) {
    val subtotal = visits.sumOf { it.amount }
    val vat = subtotal * vatRate / 100.0
    val context = androidx.compose.ui.platform.LocalContext.current
    val previewScope = androidx.compose.runtime.rememberCoroutineScope()
    var pdfPages by remember { mutableStateOf<List<android.graphics.Bitmap>?>(null) }
    var building by remember { mutableStateOf(false) }
    var pdfError by remember { mutableStateOf<String?>(null) }
    pdfPages?.let { pages ->
        InvoicePdfPreviewDialog(
            pages = pages,
            onDismiss = { pdfPages = null },
            onConfirm = {
                pdfPages = null
                onConfirm()
            },
        )
    }
    JwAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Draft invoice for ${client.name}") },
        text = {
            // Dialog text defaults to the muted colour; the figures are the point, so full strength.
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.material3.LocalContentColor provides MaterialTheme.colorScheme.onSurface,
            ) {
            Column(
                modifier = Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                visits.forEach { visit ->
                    Row(verticalAlignment = Alignment.Top) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = parseDate(visit.visitDate)?.formatDayMonth() ?: visit.visitDate,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            val detail = listOfNotNull(
                                visit.hours.takeIf { it > 0 }?.let { hoursLabel(it) },
                                visit.description?.takeIf { it.isNotBlank() },
                                visit.materialsCost.takeIf { it > 0 }?.let { "materials ${money(it)}" },
                            ).joinToString(" · ")
                            if (detail.isNotEmpty()) {
                                Text(
                                    text = detail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Text(money(visit.amount), style = MaterialTheme.typography.bodyMedium)
                    }
                }
                HorizontalDivider()
                if (vat > 0) {
                    Row {
                        Text("Subtotal", modifier = Modifier.weight(1f))
                        Text(money(subtotal))
                    }
                    Row {
                        Text("VAT ${vatRate}%", modifier = Modifier.weight(1f))
                        Text(money(vat))
                    }
                }
                Row {
                    Text("Total", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    Text(money(subtotal + vat), style = MaterialTheme.typography.titleMedium)
                }
                Text(
                    text = "This makes a draft. Nothing is sent to ${client.name} until you tap Send.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(
                    enabled = !building,
                    onClick = {
                        building = true
                        pdfError = null
                        previewScope.launch {
                            pdfPages = runCatching {
                                withContext(Dispatchers.IO) {
                                    InvoicePreview.render(InvoicePreview.build(context, client, visits, settings))
                                }
                            }.onFailure { pdfError = it.friendly("Could not build the preview") }.getOrNull()
                            building = false
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (building) "Building the PDF…" else "Preview PDF") }
                pdfError?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
            }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Create draft") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * One row per client with unbilled work. A single tap builds an invoice from
 * every unbilled visit — the recurring-clients shortcut so the monthly round
 * does not need a visit-by-visit picker.
 */
@Composable
internal fun ReadyToBillCard(
    clients: List<Client>,
    visits: List<Visit>,
    clientNames: Map<String, String>,
    busy: Boolean,
    vatRate: Double = 0.0,
    settings: uk.co.jwgardenservices.crm.data.model.Settings? = null,
    onCreate: (Client, List<String>) -> Unit,
    onCreateAll: ((List<Pair<Client, List<String>>>) -> Unit)? = null,
) {
    // Bill all shows the invoice it would make first; nothing is created until Create draft.
    var preview by remember { mutableStateOf<Pair<Client, List<Visit>>?>(null) }
    var confirmAll by remember { mutableStateOf(false) }
    preview?.let { (client, rows) ->
        BillPreviewDialog(
            client = client,
            visits = rows,
            vatRate = vatRate,
            settings = settings,
            onDismiss = { preview = null },
            onConfirm = {
                preview = null
                onCreate(client, rows.map { it.id })
            },
        )
    }
    val groups = remember(visits) {
        visits
            .filter { !it.billed && it.invoiceId == null && !it.missed }
            .groupBy { it.clientId }
            .map { (clientId, rows) ->
                Triple(clientId, rows.sortedBy { it.visitDate }, rows.sumOf { it.amount })
            }
            .sortedByDescending { it.third }
    }
    if (groups.isEmpty()) return
    val totalReady = groups.sumOf { it.third }
    val visitCount = groups.sumOf { it.second.size }
    val everyone = groups.mapNotNull { (clientId, rows, _) ->
        clients.firstOrNull { it.id == clientId }?.let { it to rows.map { visit -> visit.id } }
    }
    if (confirmAll && onCreateAll != null) {
        JwAlertDialog(
            onDismissRequest = { confirmAll = false },
            title = { Text("Draft ${everyone.size} invoices?") },
            text = {
                Text(
                    "One draft each for " +
                        everyone.joinToString { it.first.name } +
                        ", ${money(totalReady)} in all. Nothing is sent: check them, then tap Check and send all.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmAll = false
                    onCreateAll(everyone)
                }) { Text("Draft all") }
            },
            dismissButton = { TextButton(onClick = { confirmAll = false }) { Text("Cancel") } },
        )
    }
    JwCard(modifier = Modifier.fillMaxWidth()) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Ready to bill", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "$visitCount unbilled ${if (visitCount == 1) "visit" else "visits"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = money(totalReady),
                    style = MaterialTheme.typography.titleLarge,
                )
            }
            HorizontalDivider()
            groups.forEach { (clientId, rows, total) ->
                val client = clients.firstOrNull { it.id == clientId } ?: return@forEach
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(text = client.name, style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = "${rows.size} unbilled ${if (rows.size == 1) "visit" else "visits"} · ${money(total)}" +
                                " · since ${parseDate(rows.first().visitDate)?.formatDayMonth() ?: rows.first().visitDate}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    PillButton(
                        label = "Bill all",
                        onClick = { preview = client to rows },
                        enabled = !busy,
                        style = PillStyle.Forest,
                    )
                }
                HorizontalDivider()
            }
            if (onCreateAll != null && everyone.size >= 2) {
                Button(
                    onClick = { confirmAll = true },
                    enabled = !busy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                ) { Text("Draft all ${everyone.size} invoices · ${money(totalReady)}") }
            }
            Text(
                text = "You'll see the invoice before anything is made.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 10.dp),
            )
        }
    }
}

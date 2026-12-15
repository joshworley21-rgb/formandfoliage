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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import uk.co.jwgardenservices.crm.domain.annualRunningCosts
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

@Composable
fun InvoicesScreen(viewModel: CrmViewModel, tabs: (@Composable () -> Unit)? = null) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val invoices = state.invoices
    val unpaid = invoices.filter { it.status == "sent" }
    val owed = unpaid.sumOf { it.balance }
    val clientNames = remember(state.clients) { state.clients.associate { it.id to it.name } }
    val warning = JwTheme.colors.attention
    val taxRate by TaxReservePrefs.ratePercent.collectAsStateWithLifecycle()
    val taxFromProfit by TaxReservePrefs.fromProfit.collectAsStateWithLifecycle()
    val expectedProfit by TaxReservePrefs.expectedProfit.collectAsStateWithLifecycle()
    val taxOnFullInvoice by TaxReservePrefs.fullInvoice.collectAsStateWithLifecycle()
    val flatPot = remember(state.invoices, state.visits, taxRate, taxOnFullInvoice) {
        uk.co.jwgardenservices.crm.domain.FlatTaxPot.work(
            state.invoices,
            state.visits,
            taxRate,
            if (taxOnFullInvoice) uk.co.jwgardenservices.crm.domain.FlatTaxPot.Basis.FullInvoice
            else uk.co.jwgardenservices.crm.domain.FlatTaxPot.Basis.AfterExpenses,
        )
    }
    // Each invoice's share of this year's tax.
    val taxPot = remember(state.invoices, state.visits, state.runningCosts, expectedProfit) {
        uk.co.jwgardenservices.crm.domain.TaxPot.work(
            state.invoices,
            state.visits,
            state.runningCosts.annualRunningCosts(),
            expectedAnnualProfit = expectedProfit.takeIf { it > 0 },
            oneOffs = state.runningCosts,
        )
    }

    var creating by remember { mutableStateOf(false) }
    var creatingOneOff by remember { mutableStateOf(false) }
    var createError by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<Invoice?>(null) }
    var editingDraft by remember { mutableStateOf<Invoice?>(null) }
    var draftError by remember { mutableStateOf<String?>(null) }
    var historyId by remember { mutableStateOf<String?>(null) }
    var busyId by remember { mutableStateOf<String?>(null) }
    // Tapping a status tile in the summary card filters the list beneath it.
    var statusFilter by remember { mutableStateOf<String?>(null) }
    val overdueCount = invoices.count { daysOverdue(it) > 0 }
    val visibleInvoices = when (statusFilter) {
        "overdue" -> invoices.filter { daysOverdue(it) > 0 }
        null -> invoices
        else -> invoices.filter { it.status == statusFilter }
    }

    val confirmTap = uk.co.jwgardenservices.crm.ui.common.rememberConfirmHaptic()

    fun toast(message: String) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    var previewing by remember { mutableStateOf<Pair<Invoice, List<android.graphics.Bitmap>>?>(null) }
    var sendQueue by remember { mutableStateOf<List<Invoice>>(emptyList()) }
    fun previewPdf(invoice: Invoice) {
        scope.launch {
            busyId = invoice.id
            try {
                val client = state.clients.find { it.id == invoice.clientId }
                    ?: error("This invoice's client is missing")
                val items = viewModel.invoiceItems(invoice.id)
                val pages = withContext(Dispatchers.IO) {
                    InvoicePreview.render(InvoicePdf.build(context, invoice, client, items, state.settings))
                }
                previewing = invoice to pages
            } catch (error: Exception) {
                toast(error.friendly("Could not build the PDF"))
            } finally {
                busyId = null
            }
        }
    }

    fun sharePdf(invoice: Invoice) {
        scope.launch {
            busyId = invoice.id
            try {
                val client = state.clients.find { it.id == invoice.clientId }
                    ?: error("This invoice's client is missing")
                val items = viewModel.invoiceItems(invoice.id)
                val file = withContext(Dispatchers.IO) {
                    InvoicePdf.build(context, invoice, client, items, state.settings)
                }
                PdfSharing.share(context, file)
            } catch (error: Exception) {
                toast(error.friendly("Could not build the PDF"))
            } finally {
                busyId = null
            }
        }
    }

    // The usual message for an invoice: "Hi [name] … my invoice for [months] … Thanks Josh."
    val ownerName by uk.co.jwgardenservices.crm.voice.AssistantPreferences.ownerNameFlow(context)
        .collectAsStateWithLifecycle(initialValue = "")
    fun defaultMessage(invoice: Invoice): String {
        val client = state.clients.find { it.id == invoice.clientId } ?: return ""
        val dates = state.visits.filter { it.invoiceId == invoice.id }.mapNotNull { parseDate(it.visitDate) }
            .ifEmpty { listOfNotNull(parseDate(invoice.periodStart), parseDate(invoice.periodEnd)) }
            .ifEmpty { listOfNotNull(parseDate(invoice.issueDate)) }
        val owner = ownerName.trim().ifBlank { uk.co.jwgardenservices.crm.voice.VoiceLines.OWNER_NAME }
        if (invoice.status == "sent" && (invoice.received ?: 0.0) > 0) {
            return "Hi ${uk.co.jwgardenservices.crm.domain.InvoiceMessage.greetingName(client)}, thanks for your payment. The remaining balance for ${invoice.number} is ${money(invoice.balance)}. Thanks, $owner"
        }
        return uk.co.jwgardenservices.crm.domain.InvoiceMessage.forClient(client, dates, owner)
    }
    // Send / WhatsApp open the message first, to read and edit before it goes.
    var composing by remember { mutableStateOf<Invoice?>(null) }
    var composingMessage by remember { mutableStateOf<String?>(null) }
    // The secretary's "check and send": open this invoice's Send screen, once it is loaded.
    val pendingSend by uk.co.jwgardenservices.crm.ui.main.PendingNavigation.sendInvoice.collectAsStateWithLifecycle()
    LaunchedEffect(pendingSend, state.invoices) {
        val request = pendingSend ?: return@LaunchedEffect
        val invoice = state.invoices.firstOrNull { it.id == request.invoiceId } ?: return@LaunchedEffect
        composing = invoice
        composingMessage = request.message
        uk.co.jwgardenservices.crm.ui.main.PendingNavigation.sendInvoice.value = null
    }

    fun shareViaWhatsApp(invoice: Invoice, message: String? = null) {
        scope.launch {
            busyId = invoice.id
            try {
                val client = state.clients.find { it.id == invoice.clientId }
                    ?: error("This invoice's client is missing")
                val items = viewModel.invoiceItems(invoice.id)
                val file = withContext(Dispatchers.IO) {
                    InvoicePdf.build(context, invoice, client, items, state.settings)
                }
                val text = message ?: defaultMessage(invoice)
                // WhatsApp keeps the PDF but drops the text: copy it to paste as the caption.
                uk.co.jwgardenservices.crm.ui.common.Clipboard.copy(context, "Invoice message", text)
                PdfSharing.shareViaWhatsApp(context, file, text, client.phone)
                // Sent by WhatsApp: a draft becomes sent, today.
                val marked = runCatching { viewModel.markInvoiceSent(invoice.id) }.getOrDefault(false)
                toast(
                    (if (marked) "${invoice.number} marked sent. " else "") +
                        if (client.phone.isNullOrBlank()) {
                            "Message copied — pick ${client.name}'s chat, hold the caption box, tap Paste"
                        } else {
                            "Message copied — hold the caption box and tap Paste"
                        },
                )
            } catch (error: Exception) {
                toast(error.friendly("Could not build the PDF"))
            } finally {
                busyId = null
            }
        }
    }

    fun send(invoice: Invoice, message: String? = null) {
        val requestId = java.util.UUID.randomUUID().toString()
        val body = message ?: defaultMessage(invoice)
        fun queueSend() {
            uk.co.jwgardenservices.crm.data.offline.InvoiceSendWorker.queue(
                context, invoice.id, body, requestId, invoice.status, invoice.number, invoice.balance,
            )
        }
        if (invoice.id.startsWith("local-") ||
            !uk.co.jwgardenservices.crm.data.offline.InvoiceSendWorker.online(context)
        ) {
            queueSend()
            toast("${invoice.number} queued for email after sync")
            return
        }
        scope.launch {
            busyId = invoice.id
            try {
                val client = state.clients.find { it.id == invoice.clientId }
                    ?: error("This invoice's client is missing")
                val items = viewModel.invoiceItems(invoice.id)
                val file = withContext(Dispatchers.IO) {
                    InvoicePdf.build(context, invoice, client, items, state.settings)
                }
                val base64 = withContext(Dispatchers.IO) {
                    Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)
                }
                val result = viewModel.sendInvoice(invoice.id, base64, body, requestId, invoice.status == "sent")
                if (result.sent) {
                    confirmTap()
                    toast("Invoice emailed to ${result.to ?: "the client"}")
                } else {
                    toast(result.reason ?: "Email is not set up yet")
                }
            } catch (error: Exception) {
                if (isNetworkFailure(error)) {
                    queueSend()
                    toast("Signal dropped: ${invoice.number} queued for email after sync")
                } else {
                    toast(error.friendly("Could not send the invoice"))
                }
            } finally {
                busyId = null
            }
        }
    }

    // "Send all drafts": each draft's PDF in turn, to send or skip.
    fun nextInQueue() {
        val rest = sendQueue.drop(1)
        sendQueue = rest
        previewing = null
        if (rest.isEmpty()) toast("That's all the drafts") else previewPdf(rest.first())
    }

    composing?.let { invoice ->
        val client = state.clients.find { it.id == invoice.clientId }
        if (client == null) {
            composing = null
        } else {
            SendInvoiceDialog(
                invoice = invoice,
                client = client,
                defaultMessage = defaultMessage(invoice),
                initialMessage = composingMessage,
                onDismiss = {
                    composing = null
                    composingMessage = null
                },
                onEmail = { message ->
                    composing = null
                    composingMessage = null
                    send(invoice, message)
                },
                onWhatsApp = { message ->
                    composing = null
                    composingMessage = null
                    shareViaWhatsApp(invoice, message)
                },
            )
        }
    }

    previewing?.let { (invoice, pages) ->
        val queued = sendQueue.firstOrNull()?.id == invoice.id
        InvoicePdfPreviewDialog(
            pages = pages,
            title = "${invoice.number} · ${clientNames[invoice.clientId] ?: "Client"}" +
                if (queued) "  (${sendQueue.size} left)" else "",
            note = if (invoice.status == "draft") {
                "This is the PDF that will be sent. Edit the draft first if anything needs changing."
            } else {
                "This is the PDF as sent."
            },
            confirmLabel = "Send",
            dismissLabel = if (queued) "Skip" else null,
            onDismiss = { if (queued) nextInQueue() else previewing = null },
            onConfirm = if (invoice.status == "draft") {
                {
                    if (queued) {
                        send(invoice)
                        nextInQueue()
                    } else {
                        previewing = null
                        composing = invoice
                    }
                }
            } else {
                null
            },
        )
    }


    var paying by remember { mutableStateOf<Invoice?>(null) }
    paying?.let { bill ->
        val due = Math.round(bill.balance * 100)
        var entry by remember(bill.id) { mutableStateOf("%.2f".format(java.util.Locale.UK, bill.balance)) }
        var busy by remember { mutableStateOf(false) }
        val request = remember(bill.id, entry) { java.util.UUID.randomUUID().toString() }
        val cents = entry.toBigDecimalOrNull()?.let {
            if (it.scale() !in 0..2) null else runCatching { it.movePointRight(2).longValueExact() }.getOrNull()
        } ?: 0L
        JwAlertDialog(
            onDismissRequest = { if (!busy) paying = null },
            title = { Text("Payment for ${bill.number}") },
            text = {
                Column {
                    Text("Balance ${money(bill.balance)}")
                    OutlinedTextField(value = entry, onValueChange = { entry = it },
                        enabled = !busy, label = { Text("Received (£)") }, singleLine = true)
                    Text(if (cents in 1L..due) "Remaining ${money((due - cents) / 100.0)}" else "Enter a positive amount up to the balance")
                    Text("Records money already received. Requires a connection.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton(enabled = !busy && cents in 1L..due, onClick = {
                busy = true
                scope.launch {
                    try {
                        val fresh = viewModel.recordPayment(bill, cents, request)
                        paying = null
                        toast(if (fresh) "Payment recorded" else "Payment recorded. Sync to update Billing.")
                    } catch (error: Exception) {
                        toast("Check Billing before retrying. " + error.friendly("Could not confirm payment"))
                    } finally { busy = false }
                }
            }) { Text("Record payment") } },
            dismissButton = { TextButton(enabled = !busy, onClick = { paying = null }) { Text("Cancel") } },
        )
    }

    fun markPaid(invoice: Invoice) {
        if (invoice.status == "sent") {
            paying = invoice
            return
        }
        scope.launch {
            try {
                viewModel.markInvoicePaid(invoice.id)
                confirmTap()
                toast("${invoice.number} marked paid")
            } catch (error: Exception) {
                toast(error.friendly("Could not mark it paid"))
            }
        }
    }

    fun delete(invoice: Invoice) {
        scope.launch {
            try {
                viewModel.deleteInvoice(invoice.id)
                deleting = null
                toast("${invoice.number} deleted")
            } catch (error: Exception) {
                toast(error.friendly("Could not delete the invoice"))
            }
        }
    }

    if (state.loading) {
        Column(Modifier.fillMaxSize()) {
            CompactScreenHeader(title = "Invoices", subtitle = "Owed, sent and paid")
            LoadingState(modifier = Modifier.padding(horizontal = JwTokens.screenPadding))
        }
        return
    }

    Column(Modifier.fillMaxSize()) {
        CompactScreenHeader(
            // Under the Billing tabs the page is "Billing", as the bottom bar calls it.
            title = if (tabs != null) "Billing" else "Invoices",
            subtitle = java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.ofPattern("MMMM yyyy", java.util.Locale.UK)),
            actions = {
                PillButton(
                    label = "One-off",
                    style = uk.co.jwgardenservices.crm.ui.common.PillStyle.OnForest,
                    enabled = state.clients.isNotEmpty(),
                    onClick = {
                        createError = null
                        creatingOneOff = true
                    },
                )
            },
        )
        tabs?.invoke()
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(
                start = JwTokens.screenPadding,
                end = JwTokens.screenPadding,
                top = JwTokens.sectionGap,
                bottom = 32.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(JwTokens.sectionGap),
        ) {
        if (state.error != null) {
            item { ErrorState(state.error!!, viewModel::refresh) }
        }

        item {
            OwedBand(
                owed = owed,
                unpaidCount = unpaid.size,
                overdue = invoices.filter { daysOverdue(it) > 0 }.sumOf { it.balance },
                overdueActive = statusFilter == "overdue",
                onOverdue = { statusFilter = if (statusFilter == "overdue") null else "overdue" },
            )
        }

        item {
            BillingTabs(
                counts = mapOf(
                    "sent" to unpaid.size,
                    "draft" to invoices.count { it.status == "draft" },
                    "paid" to invoices.count { it.status == "paid" },
                ),
                filter = statusFilter,
                onFilter = { key -> statusFilter = key },
            )
        }

        val drafts = invoices.filter { it.status == "draft" && !it.id.startsWith("local-") }
        if (drafts.size >= 2) {
            item {
                Button(
                    onClick = {
                        sendQueue = drafts
                        previewPdf(drafts.first())
                    },
                    enabled = busyId == null,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Check and send all ${drafts.size} drafts") }
            }
        }

        if (invoices.isEmpty()) {
            item {
                EmptyState(
                    icon = Icons.AutoMirrored.Outlined.ReceiptLong,
                    title = "No invoices yet",
                    body = "Log some visits, then bill them from Unbilled visits below.",
                )
            }
        item {
            Button(
                onClick = {
                    createError = null
                    creating = true
                },
                enabled = state.clients.isNotEmpty(),
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                    containerColor = JwTheme.colors.forest,
                    contentColor = JwTheme.colors.onForestMuted,
                ),
                modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
            ) {
                Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("New invoice")
            }
        }

        item {
            ReadyToBillCard(
                clients = state.clients,
                visits = state.visits,
                clientNames = clientNames,
                busy = state.saving,
                vatRate = state.settings?.takeIf { it.vatRegistered }?.vatRate ?: 0.0,
                settings = state.settings,
                onCreate = { client, visitIds ->
                    scope.launch {
                        try {
                            val result = viewModel.createInvoice(
                                NewInvoiceInput(clientId = client.id, visitIds = visitIds),
                            )
                            toast("Invoice ${result.number} created for ${client.name}")
                        } catch (error: Exception) {
                            toast(error.friendly("Could not create the invoice"))
                        }
                    }
                },
                onCreateAll = { everyone ->
                    scope.launch {
                        val failed = mutableListOf<String>()
                        everyone.forEach { (client, visitIds) ->
                            try {
                                viewModel.createInvoice(NewInvoiceInput(clientId = client.id, visitIds = visitIds))
                            } catch (error: Exception) {
                                failed += client.name
                            }
                        }
                        val made = everyone.size - failed.size
                        toast(
                            "$made ${if (made == 1) "draft" else "drafts"} ready" +
                                if (failed.isEmpty()) "" else ". Couldn't draft ${failed.joinToString()}: use Bill all.",
                        )
                    }
                },
            )
        }
            return@LazyColumn
        }

        if (visibleInvoices.isEmpty()) {
            item {
                Text(
                    text = "No ${statusFilter?.let { if (it == "sent") "open" else it }} invoices. Tap All to show every invoice.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        items(visibleInvoices, key = { it.id }) { invoice ->
            InvoiceCard(
                invoice = invoice,
                clientName = clientNames[invoice.clientId] ?: "Client",
                warning = warning,
                taxRatePercent = taxRate,
                taxToSave = if (taxFromProfit) taxPot.perInvoice[invoice.id] else null,
                flatTax = if (taxFromProfit) null else flatPot.lines[invoice.id],
                busy = busyId == invoice.id,
                lastEvent = state.invoiceEmailEvents.firstOrNull { it.invoiceId == invoice.id },
                events = state.invoiceEmailEvents.filter { it.invoiceId == invoice.id },
                showHistory = historyId == invoice.id,
                onHistory = {
                    historyId = if (historyId == invoice.id) null else invoice.id
                },
                onPdf = { sharePdf(invoice) },
                onPreview = { previewPdf(invoice) },
                onWhatsApp = { composing = invoice },
                onSend = { composing = invoice },
                onPaid = { markPaid(invoice) },
                onEdit = {
                    draftError = null
                    editingDraft = invoice
                },
                onDelete = { deleting = invoice },
            )
        }

        item {
            Button(
                onClick = {
                    createError = null
                    creating = true
                },
                enabled = state.clients.isNotEmpty(),
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                    containerColor = JwTheme.colors.forest,
                    contentColor = JwTheme.colors.onForestMuted,
                ),
                modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
            ) {
                Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("New invoice")
            }
        }

        item {
            ReadyToBillCard(
                clients = state.clients,
                visits = state.visits,
                clientNames = clientNames,
                busy = state.saving,
                vatRate = state.settings?.takeIf { it.vatRegistered }?.vatRate ?: 0.0,
                settings = state.settings,
                onCreate = { client, visitIds ->
                    scope.launch {
                        try {
                            val result = viewModel.createInvoice(
                                NewInvoiceInput(clientId = client.id, visitIds = visitIds),
                            )
                            toast("Invoice ${result.number} created for ${client.name}")
                        } catch (error: Exception) {
                            toast(error.friendly("Could not create the invoice"))
                        }
                    }
                },
                onCreateAll = { everyone ->
                    scope.launch {
                        val failed = mutableListOf<String>()
                        everyone.forEach { (client, visitIds) ->
                            try {
                                viewModel.createInvoice(NewInvoiceInput(clientId = client.id, visitIds = visitIds))
                            } catch (error: Exception) {
                                failed += client.name
                            }
                        }
                        val made = everyone.size - failed.size
                        toast(
                            "$made ${if (made == 1) "draft" else "drafts"} ready" +
                                if (failed.isEmpty()) "" else ". Couldn't draft ${failed.joinToString()}: use Bill all.",
                        )
                    }
                },
            )
        }
        }
    }

    if (creating) {
        NewInvoiceDialog(
            clients = state.clients,
            visits = state.visits,
            settings = state.settings,
            saving = state.saving,
            errorMessage = createError,
            onDismiss = {
                if (!state.saving) {
                    creating = false
                    createError = null
                }
            },
            onCreate = { input ->
                scope.launch {
                    createError = null
                    try {
                        val result = viewModel.createInvoice(input)
                        creating = false
                        toast("Invoice ${result.number} created")
                    } catch (error: Exception) {
                        createError = error.friendly("Could not create the invoice")
                    }
                }
            },
        )
    }

    if (creatingOneOff) {
        OneOffInvoiceDialog(
            clients = state.clients,
            vatRate = if (state.settings?.vatRegistered == true) state.settings!!.vatRate else 0.0,
            saving = state.saving,
            errorMessage = createError,
            onDismiss = {
                if (!state.saving) {
                    creatingOneOff = false
                    createError = null
                }
            },
            onCreate = { input ->
                scope.launch {
                    createError = null
                    try {
                        val result = viewModel.createInvoice(input)
                        creatingOneOff = false
                        toast(
                            if (result.invoiceId.startsWith("local-")) {
                                "No signal: saved as a draft on the phone. It gets its number when you're online."
                            } else {
                                "Draft ${result.number} created"
                            },
                        )
                    } catch (error: Exception) {
                        createError = error.friendly("Could not create the invoice")
                    }
                }
            },
        )
    }

    editingDraft?.let { invoice ->
        DraftInvoiceDialog(
            invoice = invoice,
            saving = state.saving,
            errorMessage = draftError,
            onDismiss = {
                if (!state.saving) {
                    editingDraft = null
                    draftError = null
                }
            },
            onSave = { dueDate, notes ->
                scope.launch {
                    draftError = null
                    try {
                        viewModel.updateInvoiceDraft(invoice.id, dueDate, notes)
                        editingDraft = null
                        toast("Invoice updated")
                    } catch (error: Exception) {
                        draftError = error.friendly("Could not update the invoice")
                    }
                }
            },
            onAddExtra = { note, amount ->
                scope.launch {
                    draftError = null
                    try {
                        val outcome = viewModel.addToDraft(invoice.id, amount, note)
                        editingDraft = null
                        toast(
                            if (outcome.rebuilt && outcome.newTotal != null) {
                                "Added ${money(amount)} for $note — ${invoice.number} is now ${money(outcome.newTotal)}"
                            } else {
                                "Added to the visit — tap Rebuild when you have signal"
                            },
                        )
                    } catch (error: Exception) {
                        draftError = error.friendly("Could not add that")
                    }
                }
            },
            onUndraft = {
                editingDraft = null
                deleting = invoice
            },
            onRebuild = {
                scope.launch {
                    draftError = null
                    try {
                        val result = viewModel.rebuildInvoice(invoice.id)
                        editingDraft = null
                        toast(
                            "${result.number} rebuilt — ${result.lines} " +
                                (if (result.lines == 1) "line" else "lines") +
                                ", ${money(result.total)}",
                        )
                    } catch (error: Exception) {
                        draftError = error.friendly("Could not rebuild the invoice")
                    }
                }
            },
        )
    }

    deleting?.let { invoice ->
        JwAlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete ${invoice.number}?") },
            text = {
                Text(
                    "This removes the invoice, its lines and its email history. Any visits on it go back to unbilled so you can invoice them again.",
                )
            },
            confirmButton = {
                TextButton(onClick = { delete(invoice) }) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) { Text("Cancel") }
            },
        )
    }
}

/** OUTSTANDING: what is owed, split into upcoming (green) and overdue (peach). */
@Composable
private fun OwedBand(
    owed: Double,
    unpaidCount: Int,
    overdue: Double,
    overdueActive: Boolean,
    onOverdue: () -> Unit,
) {
    val palette = JwTheme.colors
    val upcoming = (owed - overdue).coerceAtLeast(0.0)
    val ink = palette.onForestMuted
    ForestCard(modifier = Modifier.fillMaxWidth(), padding = PaddingValues(18.dp)) {
        SectionLabel("Outstanding", onForest = true)
        Text(
            text = money(owed),
            style = MaterialTheme.typography.displaySmall.copy(fontSize = 46.sp, lineHeight = 48.sp),
            color = ink,
            modifier = Modifier.padding(top = 8.dp, bottom = 10.dp),
        )
        Text(
            "$unpaidCount open ${if (unpaidCount == 1) "invoice" else "invoices"}",
            style = MaterialTheme.typography.bodySmall,
            color = ink.copy(alpha = 0.85f),
        )
        Row(
            Modifier.fillMaxWidth().padding(vertical = 10.dp).height(6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (owed <= 0.0) {
                Box(Modifier.weight(1f).fillMaxHeight().background(ink.copy(alpha = 0.2f), RoundedCornerShape(3.dp)))
            } else {
                if (upcoming > 0) Box(Modifier.weight(upcoming.toFloat()).fillMaxHeight().background(androidx.compose.ui.graphics.Color(0xFFBFE0A8), RoundedCornerShape(3.dp)))
                if (overdue > 0) Box(Modifier.weight(overdue.toFloat()).fillMaxHeight().background(palette.peach, RoundedCornerShape(3.dp)))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("${money(upcoming)} upcoming", style = MaterialTheme.typography.bodySmall, color = ink.copy(alpha = 0.9f))
            Surface(
                onClick = onOverdue,
                enabled = overdue > 0,
                shape = RoundedCornerShape(JwTokens.chipRadius),
                color = if (overdueActive) palette.peach else androidx.compose.ui.graphics.Color.Transparent,
                contentColor = if (overdueActive) palette.onBrass else ink.copy(alpha = 0.9f),
            ) {
                Text(
                    "${money(overdue)} overdue",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                )
            }
        }
    }
}

/** All · Open · Drafts · Paid, as one white pill track with the chosen tab in green. */
@Composable
private fun BillingTabs(counts: Map<String, Int>, filter: String?, onFilter: (String?) -> Unit) {
    val palette = JwTheme.colors
    val options = listOf<Pair<String?, String>>(
        null to "All",
        "sent" to "Open (${counts["sent"] ?: 0})",
        "draft" to "Drafts (${counts["draft"] ?: 0})",
        "paid" to "Paid",
    )
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(JwTokens.chipRadius),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(JwTokens.hairline, palette.cardBorder),
    ) {
        Row(Modifier.padding(4.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            options.forEach { (key, label) ->
                val on = filter == key || (key == "sent" && filter == "overdue")
                Surface(
                    onClick = { onFilter(key) },
                    modifier = Modifier.weight(1f).heightIn(min = 40.dp),
                    shape = RoundedCornerShape(JwTokens.chipRadius),
                    color = if (on) palette.forest else androidx.compose.ui.graphics.Color.Transparent,
                    contentColor = if (on) palette.onForestMuted else MaterialTheme.colorScheme.onSurfaceVariant,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}

@Composable
internal fun InvoiceCard(
    invoice: Invoice,
    clientName: String,
    warning: androidx.compose.ui.graphics.Color,
    taxRatePercent: Double,
    /** From the profit-based pot; null = use [taxRatePercent] of net. */
    taxToSave: Double? = null,
    /** The flat pot's line for this invoice; shown instead of [taxRatePercent] of net. */
    flatTax: uk.co.jwgardenservices.crm.domain.FlatTaxPot.Line? = null,
    busy: Boolean,
    lastEvent: InvoiceEmailEvent?,
    events: List<InvoiceEmailEvent>,
    showHistory: Boolean,
    onHistory: () -> Unit,
    onPdf: () -> Unit,
    onWhatsApp: () -> Unit,
    onSend: () -> Unit,
    onPreview: () -> Unit = {},
    onPaid: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val over = daysOverdue(invoice)
    JwCard(modifier = Modifier.fillMaxWidth()) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = invoice.number,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = clientName,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = if (invoice.status == "sent") money(invoice.balance) + " due" else money(invoice.total),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
            }

            if (invoice.status != "draft" && taxToSave != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (taxToSave > 0.0) "Save for tax: ~" + money(taxToSave) else "Save for tax: nothing so far",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = if (taxToSave > 0.0) {
                            "${(taxToSave / invoice.subtotal.coerceAtLeast(0.01) * 100).toInt()}% of net"
                        } else {
                            "set expected profit in Settings"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else if (invoice.status != "draft" && flatTax != null && taxRatePercent > 0.0) {
                // Paid: it is in the pot. Sent: what it will add once paid.
                val pct = if (taxRatePercent % 1.0 == 0.0) taxRatePercent.toInt().toString() else taxRatePercent.toString()
                Column {
                    Text(
                        text = if (flatTax.paid) {
                            "In the tax pot: " + money(flatTax.toSave)
                        } else {
                            "Save for tax when paid: ~" + money(flatTax.toSave)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = when {
                            flatTax.expenses > 0 && flatTax.base < invoice.subtotal ->
                                "$pct% of ${money(flatTax.base)} profit (after ${money(flatTax.expenses)} job expenses)"
                            flatTax.expenses > 0 -> "$pct% of the full invoice (${money(flatTax.expenses)} job expenses not taken off)"
                            else -> "$pct% of ${money(flatTax.base)} (no job expenses logged)"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else if (invoice.status != "draft" && taxRatePercent > 0.0) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Save for tax: ~" + money(taxReserveAmount(invoice.subtotal, taxRatePercent)),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "${if (taxRatePercent % 1.0 == 0.0) taxRatePercent.toInt() else taxRatePercent}% of net",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(Modifier.padding(top = 10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = parseDate(invoice.issueDate)?.formatDayMonthYear() ?: "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                if (over > 0) {
                    StatusChip(
                        label = "$over ${if (over == 1L) "day" else "days"} over",
                        color = warning,
                        container = warning.copy(alpha = 0.12f),
                    )
                } else {
                    val label = when (invoice.status) {
                        "paid" -> "Paid"
                        "sent" -> "Sent"
                        else -> "Draft"
                    }
                    val color = if (invoice.status == "paid") {
                        MaterialTheme.colorScheme.primary
                    } else {
                        // Full-strength text on the stronger track: readable in dark mode too.
                        MaterialTheme.colorScheme.onSurface
                    }
                    val container = if (invoice.status == "paid") {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                    } else {
                        JwTheme.colors.trackStrong
                    }
                    StatusChip(label = label, color = color, container = container)
                }
            }

            val attempt = if (lastEvent == null) {
                // Sent another way (WhatsApp, by hand): say when, not "not sent".
                val sentOn = parseTimestamp(invoice.sentAt)?.formatDateTime()
                when {
                    invoice.status == "draft" -> "Not sent yet"
                    sentOn != null -> "Sent $sentOn"
                    else -> "Sent"
                }
            } else {
                "Last email: ${eventLabel(lastEvent.status)}" +
                    (lastEvent.recipient?.let { " to $it" } ?: "") +
                    (parseTimestamp(lastEvent.createdAt)?.let { " · ${it.formatDateTime()}" } ?: "")
            }
            Text(
                text = attempt,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )

            if (busy) {
                Text(
                    text = "Working…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }

            HorizontalDivider(Modifier.padding(vertical = 10.dp))

            // Three buttons in one row left each too narrow ("WhatsAp / p"):
            // the main action gets the full width, the two shares sit below it.
            Button(
                onClick = onSend,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    when {
                        invoice.status == "draft" -> "Send"
                        over > 0 -> "Send reminder"
                        else -> "Resend"
                    },
                    maxLines = 1,
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Three in a row, with tighter padding so "WhatsApp" does not wrap.
                val compact = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 8.dp)
                OutlinedButton(
                    onClick = onPreview,
                    enabled = !busy,
                    contentPadding = compact,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Preview", maxLines = 1, softWrap = false)
                }
                OutlinedButton(
                    onClick = onPdf,
                    enabled = !busy,
                    contentPadding = compact,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Share", maxLines = 1, softWrap = false)
                }
                OutlinedButton(
                    onClick = onWhatsApp,
                    enabled = !busy,
                    contentPadding = compact,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("WhatsApp", maxLines = 1, softWrap = false)
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onHistory, enabled = !busy) {
                    Text(if (showHistory) "Hide history" else "History")
                }
                if (invoice.status == "draft") {
                    TextButton(onClick = onEdit, enabled = !busy) { Text("Edit draft") }
                }
                if (invoice.status != "paid" && !invoice.id.startsWith("local-")) {
                    TextButton(onClick = onPaid, enabled = !busy) { Text(if (invoice.status == "sent") "Payment" else "Mark paid") }
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDelete, enabled = !busy && (invoice.received ?: 0.0) == 0.0) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            }

            if (showHistory) {
                EmailHistory(events)
            }
        }
    }
}

@Composable
private fun EmailHistory(events: List<InvoiceEmailEvent>) {
    HorizontalDivider(Modifier.padding(top = 10.dp, bottom = 8.dp))
    Text(
        text = "EMAIL HISTORY",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (events.isEmpty()) {
        Text(
            text = "No email attempts recorded for this invoice yet.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp),
        )
    } else {
        Column(
            modifier = Modifier.padding(top = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            events.forEach { event ->
                Column {
                    Text(
                        text = eventLabel(event.status) +
                            (event.recipient?.let { " · $it" } ?: ""),
                        style = MaterialTheme.typography.bodyMedium,
                        color = eventColor(event.status),
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = parseTimestamp(event.createdAt)?.formatDateTime() ?: "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (!event.detail.isNullOrBlank()) {
                        Text(
                            text = event.detail.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

private fun eventLabel(status: String): String = when (status) {
    "sent" -> "Sent"
    "failed" -> "Failed"
    "skipped" -> "Not sent"
    "delivered" -> "Delivered"
    "opened" -> "Opened"
    "clicked" -> "Link clicked"
    "bounced" -> "Bounced"
    "complained" -> "Marked as spam"
    "delivery_delayed" -> "Delayed"
    else -> status
}

@Composable
private fun eventColor(status: String): Color = when (status) {
    "failed", "bounced", "complained" -> MaterialTheme.colorScheme.error
    "sent", "delivered", "opened", "clicked" -> MaterialTheme.colorScheme.primary
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
private fun NewInvoiceDialog(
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
private fun DraftInvoiceDialog(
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

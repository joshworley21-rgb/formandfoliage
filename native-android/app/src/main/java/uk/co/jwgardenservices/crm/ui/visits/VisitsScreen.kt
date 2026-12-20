package uk.co.jwgardenservices.crm.ui.visits

import uk.co.jwgardenservices.crm.ui.common.friendly
import uk.co.jwgardenservices.crm.domain.formatDayMonth
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Payments
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import uk.co.jwgardenservices.crm.ui.common.JwAlertDialog
import uk.co.jwgardenservices.crm.data.model.Client
import uk.co.jwgardenservices.crm.data.model.Invoice
import uk.co.jwgardenservices.crm.data.model.ScheduledJob
import uk.co.jwgardenservices.crm.data.model.Visit
import uk.co.jwgardenservices.crm.data.model.VisitDraft
import uk.co.jwgardenservices.crm.domain.PayMode
import uk.co.jwgardenservices.crm.domain.VisitGroup
import uk.co.jwgardenservices.crm.domain.VisitGrouping
import uk.co.jwgardenservices.crm.domain.VisitGroups
import uk.co.jwgardenservices.crm.domain.JobLink
import uk.co.jwgardenservices.crm.domain.findJobForVisit
import uk.co.jwgardenservices.crm.domain.formatDayMonthYear
import uk.co.jwgardenservices.crm.domain.formatTime
import uk.co.jwgardenservices.crm.domain.hoursLabel
import uk.co.jwgardenservices.crm.domain.money
import uk.co.jwgardenservices.crm.domain.parseDate
import uk.co.jwgardenservices.crm.domain.parseTimestamp
import uk.co.jwgardenservices.crm.domain.VisitMoneyInput
import uk.co.jwgardenservices.crm.domain.todayIso
import uk.co.jwgardenservices.crm.domain.visitAmount
import uk.co.jwgardenservices.crm.ui.CrmViewModel
import uk.co.jwgardenservices.crm.ui.common.DateField
import uk.co.jwgardenservices.crm.ui.common.HoursDropdown
import uk.co.jwgardenservices.crm.ui.common.DialogTitle
import uk.co.jwgardenservices.crm.ui.common.EmptyState
import uk.co.jwgardenservices.crm.ui.common.ErrorState
import uk.co.jwgardenservices.crm.ui.common.JwDialog
import uk.co.jwgardenservices.crm.ui.common.LoadingState
import uk.co.jwgardenservices.crm.ui.common.SettingSwitchRow
import uk.co.jwgardenservices.crm.ui.common.StatusChip
import uk.co.jwgardenservices.crm.ui.theme.JwTokens
import uk.co.jwgardenservices.crm.ui.common.CompactScreenHeader
import uk.co.jwgardenservices.crm.ui.common.FilterPill
import uk.co.jwgardenservices.crm.ui.common.JwCard
import uk.co.jwgardenservices.crm.ui.common.PillButton
import uk.co.jwgardenservices.crm.ui.common.PillStyle
import uk.co.jwgardenservices.crm.ui.common.StatTile

@Composable
fun VisitsScreen(viewModel: CrmViewModel, tabs: (@Composable () -> Unit)? = null) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val unbilled = state.visits.filter { !it.billed && it.invoiceId == null && !it.missed }
    val clientNames = remember(state.clients) { state.clients.associate { it.id to it.name } }

    var creating by remember { mutableStateOf(false) }
    var showUnbilledOnly by rememberSaveable { mutableStateOf(true) }
    var grouping by rememberSaveable { mutableStateOf(VisitGrouping.Month) }
    val collapsed = remember { mutableStateListOf<String>() }
    var defaultMissed by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Visit?>(null) }
    var saveError by remember { mutableStateOf<String?>(null) }

    fun closeEditor() {
        creating = false
        editing = null
        saveError = null
    }

    if (state.loading) {
        Column(Modifier.fillMaxSize()) {
            CompactScreenHeader(title = "Visits", subtitle = "Hours and materials")
            LoadingState(modifier = Modifier.padding(horizontal = JwTokens.screenPadding))
        }
        return
    }

    Column(Modifier.fillMaxSize()) {
        CompactScreenHeader(
            // Under the Billing tabs the page is "Billing", as the bottom bar calls it.
            title = if (tabs != null) "Billing" else "Visits",
            subtitle = if (tabs != null) "Invoices and the visits behind them" else "Hours and materials",
            actions = {
                PillButton(
                    label = "Missed",
                    style = PillStyle.OnForest,
                    onClick = {
                        saveError = null
                        defaultMissed = true
                        creating = true
                    },
                )
                PillButton(
                    label = "Log visit",
                    onClick = {
                        saveError = null
                        defaultMissed = false
                        creating = true
                    },
                )
            },
        )
        tabs?.invoke()
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(JwTokens.screenPadding),
            verticalArrangement = Arrangement.spacedBy(JwTokens.sectionGap),
        ) {
        if (state.error != null) {
            item { ErrorState(state.error!!, viewModel::refresh) }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                StatTile(
                    label = "Unbilled visits",
                    value = unbilled.size.toString(),
                    icon = Icons.Outlined.Checklist,
                    modifier = Modifier.weight(1f),
                )
                StatTile(
                    label = "Ready to invoice",
                    value = money(unbilled.sumOf { it.amount }),
                    icon = Icons.Outlined.Payments,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        if (state.visits.isEmpty()) {
            item {
                EmptyState(
                    icon = Icons.Outlined.Checklist,
                    title = "No visits logged",
                    body = "Log the first visit, or record a day you could not get in.",
                )
            }
            return@LazyColumn
        }

        // Unbilled first, as that is what needs doing; All shows the history.
        // Either can be grouped by month, client or invoice.
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    uk.co.jwgardenservices.crm.ui.common.FilterPill(
                        "Unbilled (${unbilled.size})", showUnbilledOnly, { showUnbilledOnly = true },
                    )
                    uk.co.jwgardenservices.crm.ui.common.FilterPill("All", !showUnbilledOnly, { showUnbilledOnly = false })
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Group by",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    VisitGrouping.entries.forEach { option ->
                        uk.co.jwgardenservices.crm.ui.common.FilterPill(
                            option.label, grouping == option, { grouping = option },
                        )
                    }
                }
            }
        }
        val shown = if (showUnbilledOnly) unbilled else state.visits
        if (shown.isEmpty()) {
            item {
                Text(
                    text = "Nothing waiting to be billed. Every visit is on an invoice.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        val groups = VisitGroups.group(shown, grouping, clientNames, state.invoices)
        groups.forEach { group ->
            val open = group.key !in collapsed
            item(key = group.key) {
                VisitGroupHeader(
                    group = group,
                    open = open,
                    onToggle = { if (open) collapsed.add(group.key) else collapsed.remove(group.key) },
                )
            }
            if (open) {
                if (grouping == VisitGrouping.Client) {
                    items(group.visits, key = { it.id }) { visit ->
                        VisitCard(
                            visit = visit,
                            clientName = clientNames[visit.clientId] ?: "Client",
                            // Under a client heading the name is already said: lead with the date.
                            titleIsDate = true,
                            onClick = {
                                saveError = null
                                editing = visit
                            },
                        )
                    }
                } else {
                    // Within a month or an invoice, one card per client with
                    // their visits listed on it.
                    items(VisitGroups.byClient(group.visits), key = { "${group.key}-${it.first().clientId}" }) { rows ->
                        val name = clientNames[rows.first().clientId] ?: "Client"
                        if (rows.size == 1) {
                            VisitCard(
                                visit = rows.first(),
                                clientName = name,
                                showStatus = grouping != VisitGrouping.Invoice,
                                onClick = {
                                    saveError = null
                                    editing = rows.first()
                                },
                            )
                        } else {
                            ClientVisitsCard(
                                clientName = name,
                                visits = rows,
                                showStatus = grouping != VisitGrouping.Invoice,
                                onClick = { visit ->
                                    saveError = null
                                    editing = visit
                                },
                            )
                        }
                    }
                }
            }
        }
    }
    }

    if (creating || editing != null) {
        VisitEditorDialog(
            existing = editing,
            defaultMissed = defaultMissed,
            clients = state.clients,
            jobs = state.jobs,
            invoices = state.invoices,
            saving = state.saving,
            errorMessage = saveError,
            uploadReceipt = { bytes -> viewModel.uploadReceipt(bytes) },
            receiptLink = { path -> viewModel.receiptUrl(path) },
            onDismiss = { if (!state.saving) closeEditor() },
            onSave = { draft ->
                scope.launch {
                    saveError = null
                    try {
                        viewModel.saveVisit(draft)
                        closeEditor()
                    } catch (error: Exception) {
                        saveError = error.friendly("Could not save the visit")
                    }
                }
            },
            onDelete = editing?.let { visit ->
                if (visit.billed) {
                    null
                } else {
                    {
                        scope.launch {
                            try {
                                viewModel.deleteVisit(visit.id)
                                closeEditor()
                            } catch (error: Exception) {
                                saveError = error.friendly("Could not delete the visit")
                            }
                        }
                        Unit
                    }
                }
            },
        )
    }
}

@Composable
private fun VisitGroupHeader(group: VisitGroup, open: Boolean, onToggle: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(top = 6.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    group.title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                group.status?.let {
                    Spacer(Modifier.width(8.dp))
                    val (color, container) = when {
                        it.equals("Paid", true) -> MaterialTheme.colorScheme.primary to MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                        it.contains("unbilled", true) -> MaterialTheme.colorScheme.primary to MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                        it.equals("Overdue", true) -> MaterialTheme.colorScheme.error to MaterialTheme.colorScheme.error.copy(alpha = 0.10f)
                        else -> MaterialTheme.colorScheme.onSurfaceVariant to MaterialTheme.colorScheme.secondary
                    }
                    StatusChip(label = it, color = color, container = container)
                }
            }
            Text(
                group.summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Icon(
            imageVector = if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
            contentDescription = if (open) "Hide ${group.title}" else "Show ${group.title}",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** One client's visits in a month (or on an invoice), each row tappable to edit. */
@Composable
private fun ClientVisitsCard(
    clientName: String,
    visits: List<Visit>,
    showStatus: Boolean,
    onClick: (Visit) -> Unit,
) {
    JwCard(modifier = Modifier.fillMaxWidth(), padding = PaddingValues(0.dp)) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(clientName, style = MaterialTheme.typography.titleMedium)
                Text(
                    VisitGroups.summary(visits).substringAfter(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                money(visits.filter { !it.missed }.sumOf { it.amount }),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
        }
        visits.forEachIndexed { index, visit ->
            if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onClick(visit) }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val date = parseDate(visit.visitDate)
                val dateText = when {
                    date == null -> visit.visitDate
                    date.year == java.time.LocalDate.now().year -> date.formatDayMonth()
                    else -> date.formatDayMonthYear()
                }
                Text(
                    listOfNotNull(
                        dateText,
                        if (!visit.missed && visit.hours > 0) hoursLabel(visit.hours) else null,
                        if (!visit.missed && visit.materialsCost > 0) "materials ${money(visit.materialsCost)}" else null,
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (visit.missed) {
                    StatusChip(
                        label = "Missed",
                        color = MaterialTheme.colorScheme.error,
                        container = MaterialTheme.colorScheme.error.copy(alpha = 0.10f),
                    )
                } else {
                    if (showStatus && (visit.billed || visit.invoiceId != null)) {
                        StatusChip(
                            label = "Invoiced",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            container = MaterialTheme.colorScheme.secondary,
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(money(visit.amount), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                }
                Icon(
                    imageVector = Icons.Outlined.ChevronRight,
                    contentDescription = "Edit visit",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.padding(bottom = 6.dp))
    }
}

@Composable
private fun VisitCard(
    visit: Visit,
    clientName: String,
    onClick: () -> Unit,
    titleIsDate: Boolean = false,
    showStatus: Boolean = true,
) {
    JwCard(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        padding = PaddingValues(0.dp),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val visitDay = parseDate(visit.visitDate)
                Text(
                    text = if (titleIsDate && visitDay != null) {
                        if (visitDay.year == java.time.LocalDate.now().year) visitDay.formatDayMonth() else visitDay.formatDayMonthYear()
                    } else {
                        clientName
                    },
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = if (visit.missed) "—" else money(visit.amount),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.width(6.dp))
                Icon(
                    imageVector = Icons.Outlined.ChevronRight,
                    contentDescription = "Edit visit",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.padding(top = 4.dp))
            // One line: date (year only when it isn't this year), hours, materials, what was done.
            Row(verticalAlignment = Alignment.CenterVertically) {
                val date = parseDate(visit.visitDate)
                val dateText = when {
                    date == null -> ""
                    date.year == java.time.LocalDate.now().year -> date.formatDayMonth()
                    else -> date.formatDayMonthYear()
                }
                val details = listOfNotNull(
                    if (titleIsDate) null else dateText.ifEmpty { null },
                    if (!visit.missed && visit.hours > 0) hoursLabel(visit.hours) else null,
                    if (!visit.missed && visit.materialsCost > 0) {
                        "materials ${money(visit.materialsCost)}" + (visit.materialsNote?.let { " ($it)" } ?: "")
                    } else {
                        null
                    },
                    visit.description?.trim()?.takeIf { it.isNotEmpty() },
                ).joinToString(" · ")
                Text(
                    text = details,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                if (showStatus || visit.missed) when {
                    visit.missed -> StatusChip(
                        label = "Missed",
                        color = MaterialTheme.colorScheme.error,
                        container = MaterialTheme.colorScheme.error.copy(alpha = 0.10f),
                    )
                    visit.billed || visit.invoiceId != null -> StatusChip(
                        label = "Invoiced",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        container = MaterialTheme.colorScheme.secondary,
                    )
                    else -> StatusChip(
                        label = "Unbilled",
                        color = MaterialTheme.colorScheme.primary,
                        container = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                    )
                }
            }
        }
    }
}

@Composable
private fun VisitEditorDialog(
    existing: Visit?,
    defaultMissed: Boolean,
    clients: List<Client>,
    jobs: List<ScheduledJob>,
    invoices: List<Invoice>,
    saving: Boolean,
    errorMessage: String?,
    onDismiss: () -> Unit,
    onSave: (VisitDraft) -> Unit,
    onDelete: (() -> Unit)?,
    uploadReceipt: (suspend (ByteArray) -> String)? = null,
    receiptLink: (suspend (String) -> String)? = null,
) {
    var receipt by remember(existing?.id) { mutableStateOf(existing?.receiptPath) }
    val initialClient = existing?.clientId ?: clients.firstOrNull()?.id.orEmpty()
    val initialClientRecord = clients.find { it.id == initialClient }
    val initialMode = if (initialClientRecord?.billingMode == "fixed") PayMode.DAY else PayMode.HOURLY
    fun rateFor(client: Client?, mode: PayMode): String =
        ((if (mode == PayMode.DAY) client?.fixedPrice else client?.hourlyRate) ?: 0.0)
            .let { if (it == 0.0) "" else it.toString() }

    // An existing visit priced by hand opens on Set price with its own figure.
    val setPrice = existing?.takeIf { !it.missed }?.let { visit ->
        uk.co.jwgardenservices.crm.domain.startingPrice(
            visit.amount, visit.materialsCost, visit.hours,
            initialClientRecord?.let { uk.co.jwgardenservices.crm.domain.BillingSource(it.billingMode, it.hourlyRate, it.fixedPrice) },
        )
    }
    var clientId by remember(existing?.id) { mutableStateOf(initialClient) }
    var payMode by remember(existing?.id) { mutableStateOf(setPrice?.first ?: initialMode) }
    var rate by remember(existing?.id) {
        mutableStateOf(setPrice?.second?.toString() ?: rateFor(initialClientRecord, initialMode))
    }
    var days by remember(existing?.id) { mutableStateOf("1") }
    var date by remember(existing?.id) { mutableStateOf(existing?.visitDate ?: todayIso()) }
    var hours by remember(existing?.id) {
        mutableStateOf(existing?.hours?.takeIf { it > 0 }?.toString() ?: "2")
    }
    var materials by remember(existing?.id) {
        mutableStateOf(existing?.materialsCost?.takeIf { it > 0 }?.toString() ?: "0")
    }
    var materialsNote by remember(existing?.id) { mutableStateOf(existing?.materialsNote.orEmpty()) }
    var description by remember(existing?.id) { mutableStateOf(existing?.description.orEmpty()) }
    var missed by remember(existing?.id) { mutableStateOf(existing?.missed ?: defaultMissed) }
    var confirmDelete by remember { mutableStateOf(false) }

    val invoiceStatus = existing?.invoiceId?.let { id -> invoices.find { it.id == id }?.status }
    val locked = existing?.billed == true && invoiceStatus != "draft"
    val client = clients.find { it.id == clientId }

    val parsedHours = hours.toDoubleOrNull() ?: 0.0
    val parsedMaterials = materials.toDoubleOrNull() ?: 0.0
    val amount = visitAmount(
        VisitMoneyInput(
            locked = locked,
            missed = missed,
            payMode = payMode,
            hours = hours,
            materials = materials,
            rate = rate,
            days = days,
        ),
    )

    val matchedJob = if (existing == null && !locked) {
        findJobForVisit(
            jobs.mapNotNull { job ->
                parseTimestamp(job.startsAt)?.let { starts ->
                    JobLink(job.id, job.clientId, starts, job.status, job.visitId)
                }
            },
            clientId,
            date,
        )
    } else {
        null
    }

    val dateValid = parseDate(date) != null
    val canSave = clientId.isNotBlank() && dateValid && !saving

    JwDialog(onDismissRequest = onDismiss, maxHeight = 760.dp) {
                DialogTitle(if (existing == null) "Log a visit" else "Edit visit")

                if (locked) {
                    Text(
                        text = "This visit is on an invoice that has been sent, so its hours, materials and charge are fixed. You can still change what the work was.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                ClientPicker(
                    clients = clients,
                    selectedId = clientId,
                    enabled = !locked,
                    onSelect = { selected ->
                        clientId = selected
                        val selectedClient = clients.find { it.id == selected }
                        payMode = if (selectedClient?.billingMode == "fixed") {
                            PayMode.DAY
                        } else {
                            PayMode.HOURLY
                        }
                        rate = rateFor(selectedClient, payMode)
                        days = "1"
                    },
                )

                DateField(
                    value = date,
                    onValueChange = { date = it },
                    label = "Date",
                    enabled = !locked,
                    modifier = Modifier.fillMaxWidth(),
                )

                SettingSwitchRow(
                    title = "Missed visit",
                    description = "Kept as a record, charged at nothing, and left out of invoices.",
                    checked = missed,
                    onCheckedChange = { missed = it },
                    enabled = !locked,
                )

                if (!missed) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        HoursDropdown(
                            value = hours,
                            onValueChange = { hours = it },
                            enabled = !locked,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = materials,
                            onValueChange = { materials = it },
                            label = { Text("Materials (£)") },
                            singleLine = true,
                            enabled = !locked,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (parsedMaterials > 0 && !locked) {
                        OutlinedTextField(
                            value = materialsNote,
                            onValueChange = { materialsNote = it },
                            label = { Text("What the materials were") },
                            placeholder = { Text("2 bags compost, bark chippings") },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    // The receipt for the materials, kept for the tax return.
                    if ((parsedMaterials > 0 || receipt != null) && uploadReceipt != null && receiptLink != null) {
                        uk.co.jwgardenservices.crm.ui.common.ReceiptField(
                            path = receipt,
                            onPath = { receipt = it },
                            upload = uploadReceipt,
                            linkFor = receiptLink,
                        )
                    }

                    if (!locked) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterPill(
                                label = "Hourly",
                                modifier = Modifier.weight(1f),
                                horizontalPadding = 8.dp,
                                selected = payMode == PayMode.HOURLY,
                                onClick = {
                                    payMode = PayMode.HOURLY
                                    rate = rateFor(client, PayMode.HOURLY)
                                },
                            )
                            FilterPill(
                                label = "Day rate",
                                modifier = Modifier.weight(1f),
                                horizontalPadding = 8.dp,
                                selected = payMode == PayMode.DAY,
                                onClick = {
                                    payMode = PayMode.DAY
                                    rate = rateFor(client, PayMode.DAY)
                                },
                            )
                            FilterPill(
                                label = "Set price",
                                modifier = Modifier.weight(1f),
                                horizontalPadding = 8.dp,
                                selected = payMode == PayMode.SET_PRICE,
                                onClick = {
                                    if (payMode != PayMode.SET_PRICE) {
                                        // Start from what it would have cost, to adjust from.
                                        val labour = amount - (materials.toDoubleOrNull() ?: 0.0)
                                        rate = if (labour > 0) String.format(java.util.Locale.UK, "%.2f", labour) else ""
                                    }
                                    payMode = PayMode.SET_PRICE
                                },
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            OutlinedTextField(
                                value = rate,
                                onValueChange = { rate = it },
                                label = {
                                    Text(
                                        when (payMode) {
                                            PayMode.DAY -> "Day rate (£)"
                                            PayMode.HOURLY -> "Hourly rate (£)"
                                            PayMode.SET_PRICE -> "Price for this visit (£)"
                                        },
                                    )
                                },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier.weight(1f),
                            )
                            if (payMode == PayMode.DAY) {
                                OutlinedTextField(
                                    value = days,
                                    onValueChange = { days = it },
                                    label = { Text("Days worked") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                        Text(
                            text = if (payMode == PayMode.SET_PRICE) {
                                "One figure for the work on this visit, plus any materials. The client's saved rate isn't changed."
                            } else {
                                "The rate comes from the client record; change it here for this visit only."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text(if (missed) "What happened" else "Work done") },
                    placeholder = {
                        Text(
                            if (missed) "Gate locked, ground too wet, cancelled on the day…"
                            else "Mowed lawns, hedge trim, cleared beds…",
                        )
                    },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(JwTokens.smallRadius),
                    color = MaterialTheme.colorScheme.secondary,
                ) {
                    Text(
                        text = when {
                            locked -> "Invoiced at: ${money(existing?.amount ?: 0.0)}"
                            missed -> "Charge: nothing (this visit did not happen)"
                            else -> "Charge: ${money(amount)} (" +
                                when (payMode) {
                                    PayMode.DAY -> "day rate"
                                    PayMode.HOURLY -> "hourly rate"
                                    PayMode.SET_PRICE -> "set price"
                                } +
                                " + materials)"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                }

                if (matchedJob != null) {
                    Text(
                        text = "Saving will mark the ${matchedJob.startsAt.formatTime()} job on ${parseDate(date)?.formatDayMonthYear() ?: date} as ${if (missed) "missed" else "done"}.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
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
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (onDelete != null) {
                        TextButton(onClick = { confirmDelete = true }, enabled = !saving) {
                            Text("Delete", color = MaterialTheme.colorScheme.error)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onDismiss, enabled = !saving) { Text("Cancel") }
                    Spacer(Modifier.width(6.dp))
                    Button(
                        enabled = canSave,
                        onClick = {
                            onSave(
                                VisitDraft(
                                    id = existing?.id,
                                    clientId = clientId,
                                    visitDate = date,
                                    hours = parsedHours,
                                    materialsCost = parsedMaterials,
                                    materialsNote = materialsNote,
                                    description = description,
                                    amount = amount,
                                    missed = missed,
                                    completesJobId = matchedJob?.id,
                                    jobOutcome = if (missed) "missed" else "done",
                                    // Blank removes a receipt that was there.
                                    receiptPath = receipt ?: if (existing?.receiptPath != null) "" else null,
                                ),
                            )
                        },
                    ) {
                        Text(if (existing == null) "Save visit" else "Save", maxLines = 1, softWrap = false)
                    }
                }
    }

    if (confirmDelete && onDelete != null) {
        JwAlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this visit?") },
            text = { Text("It will be removed from the log and from any pending sync.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = false
                        onDelete()
                    },
                ) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun ClientPicker(
    clients: List<Client>,
    selectedId: String,
    enabled: Boolean,
    onSelect: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val selected = clients.find { it.id == selectedId }

    Box(modifier = Modifier.fillMaxWidth()) {
        OutlinedButton(
            onClick = { open = true },
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = selected?.name ?: "Choose client",
                modifier = Modifier.weight(1f),
                textAlign = TextAlign.Start,
            )
            Icon(Icons.Outlined.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            clients.forEach { client ->
                DropdownMenuItem(
                    text = { Text(client.name) },
                    onClick = {
                        open = false
                        onSelect(client.id)
                    },
                )
            }
        }
    }
}

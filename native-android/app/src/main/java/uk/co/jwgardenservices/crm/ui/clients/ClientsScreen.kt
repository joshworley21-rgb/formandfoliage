package uk.co.jwgardenservices.crm.ui.clients

import uk.co.jwgardenservices.crm.ui.common.friendly
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.EventAvailable
import androidx.compose.material.icons.outlined.EditCalendar
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import uk.co.jwgardenservices.crm.domain.InvoiceMessage
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import uk.co.jwgardenservices.crm.ui.common.JwAlertDialog
import uk.co.jwgardenservices.crm.data.model.Client
import uk.co.jwgardenservices.crm.data.model.JobPhotoWithUrl
import uk.co.jwgardenservices.crm.data.model.ClientDraft
import uk.co.jwgardenservices.crm.domain.filterBy
import uk.co.jwgardenservices.crm.domain.money
import uk.co.jwgardenservices.crm.ui.CrmViewModel
import uk.co.jwgardenservices.crm.ui.common.ContactButtons
import uk.co.jwgardenservices.crm.ui.common.DialogTitle
import uk.co.jwgardenservices.crm.ui.common.EmptyState
import uk.co.jwgardenservices.crm.ui.common.ErrorState
import uk.co.jwgardenservices.crm.ui.common.JwDialog
import uk.co.jwgardenservices.crm.ui.common.LoadingState
import uk.co.jwgardenservices.crm.ui.common.SettingSwitchRow
import uk.co.jwgardenservices.crm.ui.theme.JwTokens
import androidx.compose.material3.OutlinedTextFieldDefaults
import uk.co.jwgardenservices.crm.ui.common.CompactScreenHeader
import uk.co.jwgardenservices.crm.ui.common.FilterPill
import uk.co.jwgardenservices.crm.ui.common.JwCard
import uk.co.jwgardenservices.crm.ui.common.PillButton
import uk.co.jwgardenservices.crm.ui.theme.JwTheme

@Composable
fun ClientsScreen(viewModel: CrmViewModel, isStaff: Boolean) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var bookingFor by remember { mutableStateOf<Client?>(null) }
    // A client already on the rota: their next booked job, opened to edit.
    var editingJob by remember { mutableStateOf<uk.co.jwgardenservices.crm.data.model.ScheduledJob?>(null) }
    var editError by remember { mutableStateOf<String?>(null) }
    val nextJobs = remember(state.jobs) {
        val now = java.time.Instant.now()
        state.jobs
            .filter { it.status == "scheduled" }
            .mapNotNull { job ->
                uk.co.jwgardenservices.crm.domain.parseTimestamp(job.startsAt)?.let { starts ->
                    (job to starts).takeIf { starts.plusSeconds(job.durationMinutes * 60L).isAfter(now) }
                }
            }
            .sortedBy { it.second }
            .groupBy({ it.first.clientId }, { it.first })
            .mapValues { it.value.first() }
    }
    var query by rememberSaveable { mutableStateOf("") }
    var creating by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Client?>(null) }
    var photoHistory by remember { mutableStateOf<Client?>(null) }
    var saveError by remember { mutableStateOf<String?>(null) }

    var sort by rememberSaveable { mutableStateOf(uk.co.jwgardenservices.crm.domain.ClientSort.Name) }
    val today = java.time.LocalDate.now()
    val statuses = remember(state.clients, state.visits, state.jobs, state.invoices) {
        uk.co.jwgardenservices.crm.domain.ClientStatuses.of(state.clients, state.visits, state.jobs, state.invoices, today)
    }
    val filtered = remember(state.clients, query, sort, statuses) {
        uk.co.jwgardenservices.crm.domain.ClientStatuses.sort(
            filterBy(state.clients, query) { client ->
                listOf(client.name, client.address, client.phone, client.email)
            },
            statuses,
            sort,
        )
    }

    if (state.loading) {
        Column(Modifier.fillMaxSize()) {
            CompactScreenHeader(title = "Clients", subtitle = "Rates and contact details")
            LoadingState(modifier = Modifier.padding(horizontal = JwTokens.screenPadding))
        }
        return
    }

    Column(Modifier.fillMaxSize()) {
        CompactScreenHeader(
            title = "Clients",
            subtitle = if (isStaff) {
                "Names, addresses and notes"
            } else {
                "Rates and contact details"
            },
            actions = {
                if (!isStaff) {
                    PillButton(
                        label = "Add client",
                        icon = Icons.Outlined.Add,
                        onClick = {
                            saveError = null
                            creating = true
                        },
                    )
                }
            },
        )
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
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Find a client") },
                    placeholder = { Text("Name, address or postcode") },
                    leadingIcon = {
                        Icon(Icons.Outlined.Search, contentDescription = null)
                    },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }) {
                                Icon(Icons.Outlined.Clear, contentDescription = "Clear search")
                            }
                        }
                    },
                    shape = RoundedCornerShape(JwTokens.chipRadius),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surface,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                        unfocusedBorderColor = JwTheme.colors.cardBorder,
                    ),
                )
            }

            if (state.clients.size > 1) item {
                androidx.compose.foundation.lazy.LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(uk.co.jwgardenservices.crm.domain.ClientSort.entries.filter { !isStaff || it != uk.co.jwgardenservices.crm.domain.ClientSort.Owes }) { option ->
                        uk.co.jwgardenservices.crm.ui.common.FilterPill(option.label, sort == option, { sort = option })
                    }
                }
            }

            if (state.clients.isEmpty()) {
                item {
                    EmptyState(
                        icon = Icons.Outlined.People,
                        title = "No clients yet",
                        body = if (isStaff) "Clients will appear here once they have been added."
                        else "Add the first one to start booking jobs and logging visits.",
                    )
                }
                return@LazyColumn
            }

            if (filtered.isEmpty()) {
                item {
                    EmptyState(
                        icon = Icons.Outlined.Search,
                        title = "Nothing matches \u201c$query\u201d",
                        body = "Try a shorter search, or a postcode without the space.",
                    )
                }
                return@LazyColumn
            }

            items(items = filtered, key = { it.id }) { client ->
                ClientCard(
                    client = client,
                    isStaff = isStaff,
                    status = statuses[client.id],
                    today = today,
                    onClick = if (isStaff) {
                        null
                    } else {
                        { saveError = null; editing = client }
                    },
                    onPhotos = { photoHistory = client },
                    onBook = if (isStaff) null else ({ bookingFor = client }),
                    nextJob = nextJobs[client.id],
                    onEditJob = if (isStaff) null else ({ job ->
                        editError = null
                        editingJob = job
                    }),
                )
            }
        }
    }

    // "Edit" on a client already booked: the Rota's own editor for their next job.
    editingJob?.let { job ->
        val context = androidx.compose.ui.platform.LocalContext.current
        uk.co.jwgardenservices.crm.ui.schedule.JobEditorDialog(
            settings = state.settings,
            existing = job,
            clients = state.clients,
            saving = state.saving,
            errorMessage = editError,
            onDismiss = { if (!state.saving) editingJob = null },
            onSave = { draft ->
                scope.launch {
                    editError = null
                    try {
                        viewModel.saveJob(draft)
                        editingJob = null
                    } catch (error: Exception) {
                        editError = error.friendly("Could not save the job")
                    }
                }
            },
            onBookSeries = {},
            onSaveRun = job.seriesId?.let { seriesId ->
                { time: String, minutes: Int, notes: String?, weekday: java.time.DayOfWeek? ->
                    scope.launch {
                        editError = null
                        try {
                            viewModel.editSeries(
                                uk.co.jwgardenservices.crm.data.model.SeriesEditInput(
                                    seriesId = seriesId, startTime = time, frequency = null,
                                    durationMinutes = minutes, notes = notes,
                                    weekday = weekday, alsoRetime = weekday != null,
                                ),
                            )
                            editingJob = null
                            android.widget.Toast.makeText(context, "Run updated", android.widget.Toast.LENGTH_SHORT).show()
                        } catch (error: Exception) {
                            editError = error.friendly("Could not change the run")
                        }
                    }
                }
            },
            onDelete = { wholeSeries ->
                scope.launch {
                    editError = null
                    try {
                        viewModel.deleteJob(
                            id = job.id,
                            wholeSeriesId = if (wholeSeries) job.seriesId else null,
                        )
                        editingJob = null
                    } catch (error: Exception) {
                        editError = error.friendly("Could not delete the job")
                    }
                }
            },
        )
    }

    // "Add to rota" straight from the client: the Rota's booking window, with them picked.
    bookingFor?.let { client ->
        var bookError by remember(client.id) { mutableStateOf<String?>(null) }
        val context = androidx.compose.ui.platform.LocalContext.current
        val booked = { android.widget.Toast.makeText(context, "${client.name} added to the rota", android.widget.Toast.LENGTH_SHORT).show() }
        uk.co.jwgardenservices.crm.ui.schedule.JobEditorDialog(
            settings = state.settings,
            existing = null,
            clients = state.clients,
            jobs = state.jobs,
            initialClientId = client.id,
            saving = state.saving,
            errorMessage = bookError,
            onDismiss = { if (!state.saving) bookingFor = null },
            onSave = { draft ->
                scope.launch {
                    try {
                        viewModel.saveJob(draft)
                        bookingFor = null
                        booked()
                    } catch (error: Exception) {
                        bookError = error.friendly("Could not book the job")
                    }
                }
            },
            onBookSeries = { draft ->
                scope.launch {
                    try {
                        viewModel.bookSeries(draft)
                        bookingFor = null
                        booked()
                    } catch (error: Exception) {
                        bookError = error.friendly("Could not book the run")
                    }
                }
            },
            onDelete = null,
        )
    }

    photoHistory?.let { client ->
        ClientPhotosDialog(
            client = client,
            viewModel = viewModel,
            onDismiss = { photoHistory = null },
        )
    }

    if (!isStaff && (creating || editing != null)) {
        ClientEditorDialog(
            existing = editing,
            saving = state.saving,
            errorMessage = saveError,
            onDismiss = {
                if (!state.saving) {
                    creating = false
                    editing = null
                    saveError = null
                }
            },
            loadAliases = { id -> viewModel.voiceAliases(id) },
            loadVisitNote = { id -> viewModel.nextVisitNote(id) },
            onSave = { draft, aliasText, visitNoteText ->
                val target = editing
                scope.launch {
                    saveError = null
                    try {
                        viewModel.saveClient(draft, target)
                        if (target != null) {
                            val aliases = aliasText.split(',')
                                .map { it.trim() }
                                .filter { it.isNotEmpty() }
                            if (aliases.isNotEmpty() || aliasText.isNotBlank()) {
                                viewModel.saveVoiceAliases(target.id, aliases)
                            }
                            viewModel.saveNextVisitNote(target.id, visitNoteText.trim())
                        }
                        creating = false
                        editing = null
                    } catch (error: Exception) {
                        saveError = error.friendly("Could not save the client")
                    }
                }
            },
            onDelete = editing?.let { client ->
                {
                    scope.launch {
                        try {
                            viewModel.deleteClient(client.id)
                            creating = false
                            editing = null
                        } catch (error: Exception) {
                            saveError = error.friendly("Could not delete the client")
                        }
                    }
                    Unit
                }
            },
        )
    }
}

@Composable
private fun ClientCard(
    client: Client,
    isStaff: Boolean,
    onClick: (() -> Unit)?,
    onPhotos: (() -> Unit)?,
    status: uk.co.jwgardenservices.crm.domain.ClientStatus? = null,
    /** Book them onto the rota; null for staff. */
    onBook: (() -> Unit)? = null,
    /** Their next booked job, if they are already on the rota: the button edits it instead. */
    nextJob: uk.co.jwgardenservices.crm.data.model.ScheduledJob? = null,
    onEditJob: ((uk.co.jwgardenservices.crm.data.model.ScheduledJob) -> Unit)? = null,
    today: java.time.LocalDate = java.time.LocalDate.now(),
) {
    JwCard(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = onClick != null) { onClick?.invoke() },
        padding = PaddingValues(0.dp),
    ) {
        Column(modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 14.dp, bottom = 4.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = client.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (client.paymentReminders) {
                        Spacer(Modifier.width(8.dp))
                        Icon(
                            imageVector = Icons.Outlined.Notifications,
                            contentDescription = "Chased for unpaid invoices",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
                // One line of address (first line and postcode) and one line of rate,
                // last and next visit: short enough to scan, with gaps shown in amber.
                val address = shortAddress(client.address)
                Text(
                    text = address ?: "No address",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (address == null) JwTheme.colors.attention else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                val rate = when {
                    isStaff -> null
                    client.billingMode == "fixed" && client.fixedPrice > 0 -> "${money(client.fixedPrice)}/visit"
                    client.billingMode != "fixed" && client.hourlyRate > 0 -> "${money(client.hourlyRate)}/h"
                    else -> ""
                }
                val visits = uk.co.jwgardenservices.crm.domain.ClientStatuses.line(status, today)
                androidx.compose.foundation.layout.Row {
                    if (rate == "") {
                        Text(
                            text = "Rate not set",
                            style = MaterialTheme.typography.bodySmall,
                            color = JwTheme.colors.attention,
                        )
                    }
                    Text(
                        text = listOfNotNull(rate?.takeIf { it.isNotEmpty() }, visits).joinToString(" · ")
                            .let { if (rate == "" && it.isNotEmpty()) " · $it" else it },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                }
                if (!isStaff && (status?.owed ?: 0.0) > 0.0) {
                    Text(
                        text = "Owes ${money(status!!.owed)}",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            if (!isStaff) {
                Icon(
                    imageVector = Icons.Outlined.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        // The actions along the bottom, so the name and address get the card's full width.
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.offset(x = (-12).dp)) {
            ContactButtons(
                phone = client.phone,
                address = client.address,
                clientName = client.name,
                defaultMessage = "Hi ${client.name}, ",
                alwaysShow = true,
            )
            IconButton(onClick = { onPhotos?.invoke() }) {
                Icon(
                    Icons.Outlined.PhotoCamera,
                    contentDescription = "Job photos for ${client.name}",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp),
                )
            }
            if (nextJob != null && onEditJob != null) {
                androidx.compose.material3.TextButton(onClick = { onEditJob(nextJob) }) {
                    Icon(
                        Icons.Outlined.EditCalendar,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Edit")
                }
            } else {
                onBook?.let { book ->
                    androidx.compose.material3.TextButton(onClick = book) {
                        Icon(
                            Icons.Outlined.EventAvailable,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Add to rota")
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun ClientEditorDialog(
    existing: Client?,
    saving: Boolean,
    errorMessage: String?,
    onDismiss: () -> Unit,
    loadAliases: suspend (String) -> List<String>,
    onSave: (ClientDraft, String, String) -> Unit,
    onDelete: (() -> Unit)?,
    loadVisitNote: suspend (String) -> String? = { null },
) {
    var name by remember(existing?.id) { mutableStateOf(existing?.name.orEmpty()) }
    var address by remember(existing?.id) { mutableStateOf(existing?.address.orEmpty()) }
    var phone by remember(existing?.id) { mutableStateOf(existing?.phone.orEmpty()) }
    var email by remember(existing?.id) { mutableStateOf(existing?.email.orEmpty()) }
    var notes by remember(existing?.id) { mutableStateOf(existing?.notes.orEmpty()) }
    var aliases by remember(existing?.id) { mutableStateOf("") }
    var visitNote by remember(existing?.id) { mutableStateOf("") }
    var loadedAliases by remember(existing?.id) { mutableStateOf(false) }
    LaunchedEffect(existing?.id) {
        val id = existing?.id ?: return@LaunchedEffect
        aliases = runCatching { loadAliases(id) }.getOrDefault(emptyList()).joinToString(", ")
        visitNote = runCatching { loadVisitNote(id) }.getOrNull().orEmpty()
        loadedAliases = true
    }
    var billingMode by remember(existing?.id) { mutableStateOf(existing?.billingMode ?: "hourly") }
    var hourlyRate by remember(existing?.id) {
        mutableStateOf(existing?.hourlyRate?.let { if (it == 0.0) "" else it.toString() } ?: "")
    }
    var fixedPrice by remember(existing?.id) {
        mutableStateOf(existing?.fixedPrice?.let { if (it == 0.0) "" else it.toString() } ?: "")
    }
    var reminders by remember(existing?.id) { mutableStateOf(existing?.paymentReminders ?: false) }
    // "Hi …" in invoice messages: follows the name until it is edited by hand.
    var greeting by remember(existing?.id) {
        mutableStateOf(existing?.greetingName?.takeIf { it.isNotBlank() } ?: InvoiceMessage.suggestedGreeting(existing?.name.orEmpty()))
    }
    var greetingEdited by remember(existing?.id) { mutableStateOf(!existing?.greetingName.isNullOrBlank()) }
    // When they like the visit to start; blank for no preference. Shared with the team and the bot.
    var preferredStart by remember(existing?.id) {
        mutableStateOf(uk.co.jwgardenservices.crm.domain.WorkingWeek.preferredStart(existing).orEmpty())
    }
    val preferredValid = preferredStart.isBlank() ||
        uk.co.jwgardenservices.crm.domain.WorkingWeek.cleanTime(preferredStart) != null
    var confirmDelete by remember { mutableStateOf(false) }

    val valid = name.isNotBlank() && preferredValid

    JwDialog(onDismissRequest = onDismiss, maxHeight = 720.dp) {
                DialogTitle(if (existing == null) "Add client" else "Edit client")

                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                        if (!greetingEdited) greeting = InvoiceMessage.suggestedGreeting(it)
                    },
                    label = { Text("Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = greeting,
                    onValueChange = {
                        greeting = it
                        greetingEdited = true
                    },
                    label = { Text("Name in messages") },
                    supportingText = { Text("Invoice messages start \"Hi ${greeting.ifBlank { "…" }}\"") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = address,
                    onValueChange = { address = it },
                    label = { Text("Address") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
                )
                OutlinedTextField(
                    value = preferredStart,
                    onValueChange = { preferredStart = it },
                    label = { Text("Preferred start time (optional)") },
                    placeholder = { Text("e.g. 13:00") },
                    isError = !preferredValid,
                    supportingText = {
                        Text(
                            if (preferredValid) "New bookings start then, and the team plans around it."
                            else "Use a time like 09:30, or leave it blank.",
                        )
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = phone,
                    onValueChange = { phone = it },
                    label = { Text("Phone") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    label = { Text("Email") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Notes") },
                    placeholder = { Text("Gate code, dog, bin day…") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
                )

                if (loadedAliases) {
                    OutlinedTextField(
                        value = aliases,
                        onValueChange = { aliases = it },
                        label = { Text("Spoken nicknames") },
                        placeholder = { Text("the rectory, Smiths…") },
                        supportingText = { Text("What you actually call them on a call.") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = visitNote,
                        onValueChange = { visitNote = it },
                        label = { Text("Note for next visit") },
                        placeholder = { Text("Get compost, check the fence post…") },
                        supportingText = { Text("Spoken back at the start of the next call.") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                Text("How this client is charged", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterPill(
                        label = "Hourly",
                        selected = billingMode == "hourly",
                        onClick = { billingMode = "hourly" },
                    )
                    FilterPill(
                        label = "Fixed price",
                        selected = billingMode == "fixed",
                        onClick = { billingMode = "fixed" },
                    )
                }
                if (billingMode == "fixed") {
                    OutlinedTextField(
                        value = fixedPrice,
                        onValueChange = { fixedPrice = it },
                        label = { Text("Price per visit (£)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    OutlinedTextField(
                        value = hourlyRate,
                        onValueChange = { hourlyRate = it },
                        label = { Text("Hourly rate (£)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                SettingSwitchRow(
                    title = "Chase this client about unpaid invoices",
                    description = "Off by default. When on, an invoice past its due date is chased weekly.",
                    checked = reminders,
                    onCheckedChange = { reminders = it },
                )

                if (errorMessage != null) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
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
                        enabled = valid && !saving,
                        onClick = {
                            onSave(
                                ClientDraft(
                                    name = name,
                                    address = address,
                                    phone = phone,
                                    email = email,
                                    notes = notes,
                                    billingMode = billingMode,
                                    hourlyRate = hourlyRate.toDoubleOrNull() ?: 0.0,
                                    fixedPrice = fixedPrice.toDoubleOrNull() ?: 0.0,
                                    paymentReminders = reminders,
                                    // Only stored when it differs from what the name gives,
                                    // so a renamed client's greeting still follows the name.
                                    greetingName = greeting.trim().takeIf {
                                        it.isNotEmpty() && it != InvoiceMessage.suggestedGreeting(name)
                                    },
                                    preferredStart = preferredStart.trim(),
                                ),
                                aliases,
                                visitNote,
                            )
                        },
                    ) {
                        Text(if (existing == null) "Add client" else "Save")
                    }
                }
    }

    if (confirmDelete && onDelete != null) {
        JwAlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete ${existing?.name.orEmpty()}?") },
            text = { Text("This removes the client and every job, visit and invoice attached to them.") },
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
private fun ClientPhotosDialog(
    client: Client,
    viewModel: CrmViewModel,
    onDismiss: () -> Unit,
) {
    var photos by remember { mutableStateOf<List<JobPhotoWithUrl>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(client.id) {
        try {
            photos = viewModel.clientPhotos(client.id)
        } catch (failure: Exception) {
            error = failure.friendly("Could not load photos")
        }
    }

    JwAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Photos — ${client.name}") },
        text = {
            when {
                error != null -> Text(error!!, color = MaterialTheme.colorScheme.error)
                photos == null -> Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                ) { CircularProgressIndicator(Modifier.size(28.dp)) }
                photos!!.isEmpty() -> Text("No job photos yet. Photos are added on the job sheet.")
                else -> LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    modifier = Modifier.heightIn(max = 420.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(photos!!.size) { index ->
                        val item = photos!![index]
                        AsyncImage(
                            model = item.url,
                            contentDescription = item.photo.caption ?: "Job photo",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(JwTokens.smallRadius))
                                .background(MaterialTheme.colorScheme.surfaceContainer),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}


private val POSTCODE = Regex("""\b([A-Z]{1,2}\d[A-Z\d]?\s*\d[A-Z]{2})\b""", RegexOption.IGNORE_CASE)

/** "4 Mill Lane, Bierton, Aylesbury HP22 5DF" → "4 Mill Lane, HP22 5DF"; null when blank. */
internal fun shortAddress(address: String?): String? {
    val full = address?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val first = full.split(',', '\n').first().trim()
    val postcode = POSTCODE.find(full)?.value?.uppercase()
    return when {
        postcode == null || first.contains(postcode, ignoreCase = true) -> first
        else -> "$first, $postcode"
    }
}

package uk.co.jwgardenservices.crm.ui.schedule


import uk.co.jwgardenservices.crm.domain.WorkingWeek
import uk.co.jwgardenservices.crm.ui.common.friendly
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.automirrored.outlined.Assignment
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.EventAvailable
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.widget.Toast
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import kotlinx.coroutines.launch
import uk.co.jwgardenservices.crm.ui.theme.JwTokens
import uk.co.jwgardenservices.crm.ui.common.JwAlertDialog
import uk.co.jwgardenservices.crm.ui.common.JwDialog
import uk.co.jwgardenservices.crm.ui.common.SettingSwitchRow
import uk.co.jwgardenservices.crm.data.model.Client
import uk.co.jwgardenservices.crm.data.model.JobDraft
import uk.co.jwgardenservices.crm.data.model.ScheduledJob
import uk.co.jwgardenservices.crm.data.model.SeriesDraft
import uk.co.jwgardenservices.crm.data.model.SeriesEditInput
import uk.co.jwgardenservices.crm.data.model.Visit
import uk.co.jwgardenservices.crm.ui.common.HoursDropdown
import uk.co.jwgardenservices.crm.ui.common.TimeDropdown
import uk.co.jwgardenservices.crm.data.model.VisitDraft
import uk.co.jwgardenservices.crm.domain.BillingSource
import uk.co.jwgardenservices.crm.domain.Frequency
import uk.co.jwgardenservices.crm.domain.SeriesJob
import uk.co.jwgardenservices.crm.domain.editableVisits
import uk.co.jwgardenservices.crm.domain.formatDayMonth
import uk.co.jwgardenservices.crm.domain.formatDayMonthYear
import uk.co.jwgardenservices.crm.domain.formatTime
import uk.co.jwgardenservices.crm.domain.formatWeekday
import uk.co.jwgardenservices.crm.domain.localDate
import uk.co.jwgardenservices.crm.domain.money
import uk.co.jwgardenservices.crm.domain.parseDate
import uk.co.jwgardenservices.crm.domain.parseTimestamp
import uk.co.jwgardenservices.crm.domain.priceVisit
import uk.co.jwgardenservices.crm.domain.todayIso
import uk.co.jwgardenservices.crm.ui.CrmViewModel
import uk.co.jwgardenservices.crm.ui.common.DateField
import uk.co.jwgardenservices.crm.ui.common.DialogTitle
import uk.co.jwgardenservices.crm.ui.common.EmptyState
import uk.co.jwgardenservices.crm.ui.common.ErrorState
import uk.co.jwgardenservices.crm.ui.common.LoadingState
import uk.co.jwgardenservices.crm.ui.common.StatusChip
import uk.co.jwgardenservices.crm.ui.common.OptionPicker

private val FREQUENCY_OPTIONS = listOf(
    Frequency.WEEKLY to "Weekly",
    Frequency.FORTNIGHTLY to "Fortnightly",
    Frequency.FOUR_WEEKLY to "Every 4 weeks",
    Frequency.MONTHLY to "Monthly",
    Frequency.QUARTERLY to "Quarterly",
)
private val FREQUENCY_LABELS = FREQUENCY_OPTIONS.toMap()

private enum class DeleteMode { ONE, SERIES }

@Composable
internal fun JobEditorDialog(
    existing: ScheduledJob?,
    defaultDate: LocalDate? = null,
    clients: List<Client>,
    saving: Boolean,
    errorMessage: String?,
    onDismiss: () -> Unit,
    onSave: (JobDraft) -> Unit,
    onBookSeries: (SeriesDraft) -> Unit,
    onDelete: ((wholeSeries: Boolean) -> Unit)?,
    onEditSeries: (() -> Unit)? = null,
    /** For a new booking started from a client, e.g. Home's "due again" list. */
    initialClientId: String? = null,
    /**
     * A visit in a run, saved for "this and later visits": the time, length
     * and notes for every remaining visit, and the new day of the week when
     * the date moved to another weekday.
     */
    onSaveRun: ((time: String, minutes: Int, notes: String?, weekday: java.time.DayOfWeek?) -> Unit)? = null,
    /** For "not on the rota yet" in the picker. */
    jobs: List<ScheduledJob> = emptyList(),
    /** Adds a new client typed into the picker and returns their id; null hides "add new". */
    onCreateClient: (suspend (uk.co.jwgardenservices.crm.data.model.ClientDraft) -> String)? = null,
    /** For the working week and start time; null keeps the old defaults. */
    settings: uk.co.jwgardenservices.crm.data.model.Settings? = null,
) {
    val starts = parseTimestamp(existing?.startsAt)
    // No client picked for you: the first one on the list was a trap.
    var clientId by remember(existing?.id) {
        mutableStateOf(existing?.clientId ?: initialClientId.orEmpty())
    }
    var newClient by remember(existing?.id) { mutableStateOf<NewClientFields?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var creatingClient by remember { mutableStateOf(false) }
    var clientError by remember { mutableStateOf<String?>(null) }
    var date by remember(existing?.id, defaultDate) {
        mutableStateOf(starts?.localDate()?.toString() ?: defaultDate?.toString() ?: todayIso())
    }
    var time by remember(existing?.id) {
        mutableStateOf(
            starts?.formatTime()
                ?: WorkingWeek.defaultTime(settings, clients.find { it.id == initialClientId }),
        )
    }
    // A new booking follows the client's preferred time until the time is picked by hand.
    var timeEdited by remember(existing?.id) { mutableStateOf(existing != null) }
    var duration by remember(existing?.id) {
        mutableStateOf((existing?.durationMinutes ?: 60).toString())
    }
    var notes by remember(existing?.id) { mutableStateOf(existing?.notes.orEmpty()) }
    var repeats by remember { mutableStateOf(false) }
    var frequency by remember { mutableStateOf(Frequency.FORTNIGHTLY) }
    var occurrences by remember { mutableStateOf("12") }
    var confirmDelete by remember { mutableStateOf<DeleteMode?>(null) }
    // For a visit in a run: change just this one, or it and the rest of the run.
    var wholeRun by remember(existing?.id) { mutableStateOf(false) }

    val durationValue = duration.toIntOrNull() ?: 0
    val dateValid = parseDate(date) != null
    val timeValid = runCatching { LocalTime.parse(time) }.isSuccess
    val creating = existing == null
    val hasClient = clientId.isNotBlank() || (creating && newClient?.name?.isNotBlank() == true && onCreateClient != null)
    val canSave = hasClient && dateValid && timeValid && durationValue > 0 && !saving && !creatingClient

    JwDialog(onDismissRequest = onDismiss, maxHeight = 760.dp) {
                DialogTitle(if (creating) "Add to the rota" else "Edit job")

                if (creating) {
                    ClientChooser(
                        clients = clients,
                        jobs = jobs,
                        selectedId = clientId,
                        onSelect = {
                            clientId = it
                            if (!timeEdited) time = WorkingWeek.defaultTime(settings, clients.find { c -> c.id == it })
                        },
                        newClient = newClient,
                        onNewClient = { newClient = it },
                        canAddNew = onCreateClient != null,
                    )
                } else {
                    OptionPicker(
                        options = clients,
                        selected = clients.find { it.id == clientId },
                        label = { it?.name ?: "Choose client" },
                        enabled = true,
                        onSelect = { clientId = it.id },
                    )
                }

                DateField(
                    value = date,
                    onValueChange = { date = it },
                    label = "Date",
                    modifier = Modifier.fillMaxWidth(),
                )
                // One tap for the usual moves, no calendar needed.
                run {
                    val current = parseDate(date) ?: LocalDate.now()
                    val presets = if (creating) {
                        val today = LocalDate.now()
                        listOf("Today" to today, "Tomorrow" to today.plusDays(1), today.plusDays(2).dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.UK) to today.plusDays(2))
                    } else {
                        listOf("−1 day" to current.minusDays(1), "+1 day" to current.plusDays(1), "+1 week" to current.plusWeeks(1))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        presets.forEach { (label, day) ->
                            androidx.compose.material3.FilterChip(
                                selected = creating && date == day.toString(),
                                onClick = { date = day.toString() },
                                label = { Text(label) },
                            )
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TimeDropdown(
                        value = time,
                        onValueChange = {
                            time = it
                            timeEdited = true
                        },
                        label = "Starts at",
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(12.dp))
                    DurationDropdown(
                        selectedMinutes = durationValue,
                        modifier = Modifier.weight(1f),
                        onPick = { duration = it.toString() },
                    )
                }
                WorkingWeek.warnings(settings, clients.find { it.id == clientId }, parseDate(date), time).forEach {
                    Text("⚠️ $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(listOf(1, 2, 3, 4, 5, 8).size) { i ->
                        val h = listOf(1, 2, 3, 4, 5, 8)[i]
                        androidx.compose.material3.FilterChip(
                            selected = durationValue == h * 60,
                            onClick = { duration = (h * 60).toString() },
                            label = { Text("$h h") },
                        )
                    }
                }

                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Notes") },
                    placeholder = { Text("Mow, edge, hedge front") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )

                if (creating) {
                    // How often, in one tap: a run is booked on the calendar all at once.
                    Text("How often", style = MaterialTheme.typography.labelLarge)
                    androidx.compose.foundation.layout.FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        androidx.compose.material3.FilterChip(
                            selected = !repeats,
                            onClick = { repeats = false },
                            label = { Text("Just once") },
                        )
                        FREQUENCY_OPTIONS.forEach { (value, label) ->
                            androidx.compose.material3.FilterChip(
                                selected = repeats && frequency == value,
                                onClick = {
                                    repeats = true
                                    frequency = value
                                },
                                label = { Text(label) },
                            )
                        }
                    }

                    if (repeats) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = occurrences,
                                onValueChange = { occurrences = it },
                                label = { Text("Visits") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.width(110.dp),
                            )
                            Spacer(Modifier.width(12.dp))
                            val count = occurrences.toIntOrNull()?.coerceIn(1, 60)
                            val start = parseDate(date)
                            Text(
                                text = if (count != null && start != null) {
                                    "Last one ${uk.co.jwgardenservices.crm.domain.RotaBooking.lastVisit(start, frequency, count).formatDayMonthYear()}"
                                } else {
                                    "1 to 60 visits"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                if (existing?.seriesId != null && onSaveRun != null) {
                    Text("Apply to", style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        androidx.compose.material3.FilterChip(
                            selected = !wholeRun,
                            onClick = { wholeRun = false },
                            label = { Text("This visit") },
                        )
                        androidx.compose.material3.FilterChip(
                            selected = wholeRun,
                            onClick = { wholeRun = true },
                            label = { Text("This and later visits") },
                        )
                    }
                    if (wholeRun) {
                        val original = starts?.localDate()
                        val picked = parseDate(date)
                        val dayMove = picked != null && original != null && picked.dayOfWeek != original.dayOfWeek
                        Text(
                            text = "Every remaining visit gets this time, length and notes" +
                                (if (dayMove) ", and moves to ${picked!!.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.UK)}s" else "") +
                                ". Visits already done stay as they are.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (onEditSeries != null) {
                        TextButton(onClick = onEditSeries, enabled = !saving) { Text("Change how often it repeats") }
                    }
                }

                (clientError ?: errorMessage)?.let { message ->
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                HorizontalDivider()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (existing != null && onDelete != null) {
                        TextButton(
                            onClick = { confirmDelete = DeleteMode.ONE },
                            enabled = !saving,
                        ) {
                            Text("Delete", color = MaterialTheme.colorScheme.error)
                        }
                        if (existing.seriesId != null) {
                            TextButton(
                                onClick = { confirmDelete = DeleteMode.SERIES },
                                enabled = !saving,
                            ) {
                                Text("Delete run", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onDismiss, enabled = !saving) { Text("Cancel") }
                    Spacer(Modifier.width(6.dp))
                    Button(
                        enabled = canSave,
                        onClick = book@{
                            val pendingClient = newClient
                            if (creating && clientId.isBlank() && pendingClient != null && onCreateClient != null) {
                                // A new client first, then the booking for them.
                                creatingClient = true
                                scope.launch {
                                    try {
                                        val id = onCreateClient(pendingClient.draft())
                                        clientId = id
                                        newClient = null
                                        val draft = JobDraft(
                                            id = null, clientId = id, date = date, time = time,
                                            durationMinutes = durationValue, notes = notes,
                                        )
                                        if (repeats) {
                                            onBookSeries(
                                                SeriesDraft(
                                                    clientId = id, date = date, time = time,
                                                    durationMinutes = durationValue, notes = notes,
                                                    frequency = frequency, occurrences = occurrences.toIntOrNull() ?: 1,
                                                ),
                                            )
                                        } else {
                                            onSave(draft)
                                        }
                                    } catch (error: Exception) {
                                        clientError = error.friendly("Couldn't add the client")
                                    } finally {
                                        creatingClient = false
                                    }
                                }
                                return@book
                            }
                            val draft = JobDraft(
                                id = existing?.id,
                                clientId = clientId,
                                date = date,
                                time = time,
                                durationMinutes = durationValue,
                                notes = notes,
                            )
                            if (!creating && wholeRun && existing?.seriesId != null && onSaveRun != null) {
                                val original = starts?.localDate()
                                val picked = parseDate(date)
                                onSaveRun(
                                    time,
                                    durationValue,
                                    notes.ifBlank { null },
                                    picked?.dayOfWeek?.takeIf { original != null && it != original.dayOfWeek },
                                )
                            } else if (creating && repeats) {
                                onBookSeries(
                                    SeriesDraft(
                                        clientId = clientId,
                                        date = date,
                                        time = time,
                                        durationMinutes = durationValue,
                                        notes = notes,
                                        frequency = frequency,
                                        occurrences = occurrences.toIntOrNull() ?: 1,
                                    ),
                                )
                            } else {
                                onSave(draft)
                            }
                        },
                    ) {
                        Text(if (creating) "Book" else "Save")
                    }
                }
    }

    confirmDelete?.let { mode ->
        JwAlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = {
                Text(if (mode == DeleteMode.SERIES) "Delete the whole run?" else "Delete this job?")
            },
            text = {
                Text(
                    if (mode == DeleteMode.SERIES) {
                        "Every remaining visit in this repeating run will be removed. Completed visits stay."
                    } else {
                        "This visit will be removed from the calendar."
                    },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = null
                        onDelete?.invoke(mode == DeleteMode.SERIES)
                    },
                ) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
internal fun CompleteJobDialog(
    job: ScheduledJob,
    client: Client?,
    clientName: String,
    isStaff: Boolean,
    alreadyLogged: Visit?,
    saving: Boolean,
    errorMessage: String?,
    onDismiss: () -> Unit,
    onUseLogged: () -> Unit,
    onComplete: (
        hours: Double,
        materials: Double,
        materialsNote: String?,
        description: String,
        missed: Boolean,
        amount: Double,
        /** A note for the client's next booking ("check the ties"), or null. */
        nextTime: String?,
    ) -> Unit,
    /** Start with no hours, so the owner always says how long it really took. */
    askHours: Boolean = false,
) {
    var hours by remember(job.id) {
        mutableStateOf(if (askHours) "" else (job.durationMinutes / 60.0).toString())
    }
    var materials by remember(job.id) { mutableStateOf("0") }
    var materialsNote by remember(job.id) { mutableStateOf("") }
    var description by remember(job.id) { mutableStateOf(job.notes.orEmpty()) }
    var missed by remember(job.id) { mutableStateOf(false) }
    var enteringAnyway by remember(job.id) { mutableStateOf(false) }
    // A one-off figure for this job instead of the client's saved rate.
    var ownPrice by remember(job.id) { mutableStateOf(false) }
    var price by remember(job.id) { mutableStateOf("") }
    // Finish visit: say or type it all in one go, then check the boxes it fills.
    var quick by remember(job.id) { mutableStateOf("") }
    var filled by remember(job.id) { mutableStateOf<String?>(null) }
    var nextTime by remember(job.id) { mutableStateOf("") }

    val hoursValue = hours.toDoubleOrNull() ?: 0.0
    val materialsValue = materials.toDoubleOrNull() ?: 0.0
    val fromRate = client?.let {
        priceVisit(BillingSource(it.billingMode, it.hourlyRate, it.fixedPrice), hoursValue, materialsValue)
    } ?: 0.0
    val priceValue = price.trim().removePrefix("£").toDoubleOrNull()
    val amount = when {
        missed -> 0.0
        ownPrice -> uk.co.jwgardenservices.crm.domain.round2((priceValue ?: 0.0) + materialsValue)
        else -> fromRate
    }

    JwDialog(onDismissRequest = onDismiss, maxHeight = 720.dp) {
                DialogTitle("Finish visit — $clientName")

                if (alreadyLogged != null && !enteringAnyway) {
                    Text(
                        text = "A visit is already logged for $clientName on ${parseDate(alreadyLogged.visitDate)?.formatDayMonthYear() ?: alreadyLogged.visitDate}.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(JwTokens.smallRadius),
                        color = MaterialTheme.colorScheme.secondary,
                    ) {
                        Column(Modifier.padding(12.dp)) {
                            Text(
                                text = "${alreadyLogged.hours} h · ${money(alreadyLogged.amount)}",
                                style = MaterialTheme.typography.titleMedium,
                            )
                            if (!alreadyLogged.description.isNullOrBlank()) {
                                Text(
                                    text = alreadyLogged.description.orEmpty(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    Button(
                        onClick = onUseLogged,
                        enabled = !saving,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Complete using this visit")
                    }
                    TextButton(
                        onClick = { enteringAnyway = true },
                        enabled = !saving,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Log separate hours instead")
                    }
                } else {
                    // One box for all of it. The keyboard's microphone works here too.
                    OutlinedTextField(
                        value = quick,
                        onValueChange = { quick = it },
                        label = { Text("Say or type it") },
                        placeholder = {
                            Text("2 hours, £18 compost, pruned the wisteria, check the ties next visit")
                        },
                        minLines = 2,
                        enabled = !saving,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(
                            enabled = quick.isNotBlank() && !saving,
                            onClick = {
                                val note = uk.co.jwgardenservices.crm.domain.VisitNote.parse(quick)
                                val parts = mutableListOf<String>()
                                note.hours?.let {
                                    hours = uk.co.jwgardenservices.crm.ui.common.TimeChoices.hoursText(it)
                                    parts += uk.co.jwgardenservices.crm.ui.common.TimeChoices.hoursLabel(hours)
                                }
                                if (!isStaff) {
                                    note.materials?.let {
                                        materials = uk.co.jwgardenservices.crm.ui.common.TimeChoices.hoursText(it)
                                        parts += "${money(it)} materials"
                                    }
                                    note.materialsNote?.let { materialsNote = it }
                                    note.nextTime?.let {
                                        nextTime = it
                                        parts += "a note for next time"
                                    }
                                }
                                if (note.workDone.isNotBlank()) {
                                    description = note.workDone
                                    parts += "work done"
                                }
                                filled = if (parts.isEmpty()) {
                                    "Nothing recognised: fill the boxes below."
                                } else {
                                    "Filled in ${parts.joinToString(", ")}. Check below."
                                }
                            },
                        ) { Text("Fill in") }
                        filled?.let {
                            Text(
                                it,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    if (!isStaff) {
                        SettingSwitchRow(
                            title = "Did not happen (missed)",
                            description = "Keeps the day as a record and charges nothing.",
                            checked = missed,
                            onCheckedChange = { missed = it },
                            enabled = !saving,
                        )
                    }

                    if (!missed) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            HoursDropdown(
                                value = hours,
                                onValueChange = { hours = it },
                                modifier = Modifier.weight(1f),
                            )
                            if (!isStaff) {
                                OutlinedTextField(
                                    value = materials,
                                    onValueChange = { materials = it },
                                    label = { Text("Materials (£)") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                        if (!isStaff && materialsValue > 0) {
                            OutlinedTextField(
                                value = materialsNote,
                                onValueChange = { materialsNote = it },
                                label = { Text("What the materials were") },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        if (!isStaff) {
                            SettingSwitchRow(
                                title = "Set a price for this job",
                                description = "One figure instead of the client's saved rate. Their rate isn't changed.",
                                checked = ownPrice,
                                onCheckedChange = { on ->
                                    ownPrice = on
                                    if (on && price.isBlank()) {
                                        val labour = fromRate - materialsValue
                                        if (labour > 0) price = String.format(java.util.Locale.UK, "%.2f", labour)
                                    }
                                },
                                enabled = !saving,
                            )
                            if (ownPrice) {
                                OutlinedTextField(
                                    value = price,
                                    onValueChange = { price = it },
                                    label = { Text("Price for the work (£)") },
                                    singleLine = true,
                                    isError = priceValue == null,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }

                    OutlinedTextField(
                        value = description,
                        onValueChange = { description = it },
                        label = { Text(if (missed) "What happened" else "Work done") },
                        minLines = 3,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    if (!isStaff && !missed) {
                        OutlinedTextField(
                            value = nextTime,
                            onValueChange = { nextTime = it },
                            label = { Text("For next time (optional)") },
                            supportingText = { Text("Added to their next booking, so it's there when you arrive.") },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    if (!isStaff) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(JwTokens.smallRadius),
                            color = MaterialTheme.colorScheme.secondary,
                        ) {
                            Text(
                                text = if (missed) {
                                    "Charge: nothing (this job did not happen)"
                                } else {
                                    "Visit total: ${money(amount)}" +
                                        if (ownPrice) " (set price + materials)" else ""
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            )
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
                            enabled = !saving && (missed || !askHours || hoursValue > 0) &&
                                (missed || !ownPrice || priceValue != null),
                            onClick = {
                                onComplete(
                                    hoursValue,
                                    materialsValue,
                                    materialsNote,
                                    description,
                                    missed,
                                    amount,
                                    nextTime.trim().takeIf { !missed && it.isNotEmpty() },
                                )
                            },
                        ) {
                            Text(
                                when {
                                    isStaff -> "Complete job"
                                    missed -> "Save missed job"
                                    else -> "Finish visit"
                                },
                            )
                        }
                    }
                }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun MoveJobDialog(
    job: ScheduledJob,
    clientName: String,
    saving: Boolean,
    errorMessage: String?,
    onDismiss: () -> Unit,
    onMove: (date: String, time: String) -> Unit,
    /**
     * A visit in a run, moved for "this and all future visits": every
     * remaining visit goes to the new day of the week and time.
     */
    onMoveRun: ((date: LocalDate, time: String) -> Unit)? = null,
    /** For warnings about days off and the client's preferred time. */
    settings: uk.co.jwgardenservices.crm.data.model.Settings? = null,
    client: Client? = null,
) {
    val starts = parseTimestamp(job.startsAt)
    val fromTime = starts?.formatTime() ?: "09:00"
    val startDay = starts?.localDate() ?: LocalDate.now()
    var date by remember(job.id) { mutableStateOf(startDay.toString()) }
    var time by remember(job.id) { mutableStateOf(fromTime) }
    val picked = parseDate(date)
    val inRun = job.seriesId != null && onMoveRun != null
    val moved = picked != null && (picked != startDay || time != fromTime)
    val dayName = { d: java.time.DayOfWeek -> d.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.UK) }

    JwDialog(onDismissRequest = onDismiss) {
        DialogTitle("Move $clientName", "Now ${startDay.formatDayMonthYear()} at $fromTime.")

        val presets = listOf(
            "+1 day" to startDay.plusDays(1),
            "+2 days" to startDay.plusDays(2),
            "Next week" to startDay.plusDays(7),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            presets.forEach { (label, day) ->
                androidx.compose.material3.FilterChip(
                    selected = picked == day,
                    onClick = { date = day.toString() },
                    enabled = !saving,
                    label = { Text("$label · ${day.formatDayMonth()}", maxLines = 1, softWrap = false) },
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            DateField(
                value = date,
                onValueChange = { date = it },
                label = "New day",
                enabled = !saving,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(10.dp))
            TimeDropdown(
                value = time,
                onValueChange = { time = it },
                label = "Time",
                modifier = Modifier.weight(1f),
            )
        }
        if (moved) {
            WorkingWeek.warnings(settings, client, picked, time).forEach {
                Text("⚠️ $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }

        if (errorMessage != null) {
            Text(text = errorMessage, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }

        if (inRun && moved && picked != null) {
            // The question: just this one, or the rest of the run too?
            val run = uk.co.jwgardenservices.crm.domain.RotaBooking.runMove(startDay, fromTime, picked, time)
            HorizontalDivider()
            Text("Move just this visit, or all future visits too?", style = MaterialTheme.typography.titleSmall)
            Button(
                onClick = { onMove(date, time) },
                enabled = !saving,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Just this visit — ${picked.formatDayMonth()} at $time", maxLines = 1, softWrap = false)
            }
            OutlinedButton(
                onClick = { onMoveRun?.invoke(picked, time) },
                enabled = !saving && run.changes,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("This and all future visits", maxLines = 1, softWrap = false)
            }
            Text(
                text = if (run.changes) {
                    "All future: every ${dayName(startDay.dayOfWeek)} visit from now on moves to " +
                        (run.weekday?.let { "${dayName(it)}s" } ?: "${dayName(startDay.dayOfWeek)}s") +
                        " at $time. Visits already done stay put."
                } else {
                    "All future visits are already on ${dayName(startDay.dayOfWeek)}s at $fromTime. " +
                        "To move the run, pick another day of the week or time."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss, enabled = !saving) { Text("Cancel") }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onDismiss, enabled = !saving) { Text("Cancel") }
                Spacer(Modifier.width(6.dp))
                Button(
                    enabled = moved && !saving,
                    onClick = { onMove(date, time) },
                ) {
                    Text(if (moved) "Move" else "Pick a new day")
                }
            }
        }
    }
}

private enum class SeriesSpacing(val label: String, val frequency: Frequency?) {
    KEEP("Keep existing days", null),
    WEEKLY("Weekly", Frequency.WEEKLY),
    FORTNIGHTLY("Fortnightly", Frequency.FORTNIGHTLY),
    FOUR_WEEKLY("Every 4 weeks", Frequency.FOUR_WEEKLY),
    MONTHLY("Monthly", Frequency.MONTHLY),
    QUARTERLY("Quarterly", Frequency.QUARTERLY),
}

@Composable
internal fun SeriesDialog(
    job: ScheduledJob,
    jobs: List<ScheduledJob>,
    saving: Boolean,
    errorMessage: String?,
    onDismiss: () -> Unit,
    onSave: (SeriesEditInput) -> Unit,
) {
    val starts = parseTimestamp(job.startsAt)
    var startTime by remember(job.id) { mutableStateOf(starts?.formatTime() ?: "09:00") }
    var duration by remember(job.id) { mutableStateOf(job.durationMinutes.toString()) }
    var notes by remember(job.id) { mutableStateOf(job.notes.orEmpty()) }
    var spacing by remember(job.id) { mutableStateOf(SeriesSpacing.KEEP) }

    val editableCount = remember(jobs) {
        editableVisits(
            jobs.mapNotNull { row ->
                parseTimestamp(row.startsAt)?.let { instant ->
                    SeriesJob(row.id, instant, row.status)
                }
            },
            Instant.now(),
        ).size
    }
    val durationValue = duration.toIntOrNull() ?: 0
    val timeValid = runCatching { LocalTime.parse(startTime) }.isSuccess
    val canSave = job.seriesId != null &&
        editableCount > 0 &&
        timeValid &&
        durationValue > 0 &&
        !saving

    JwDialog(onDismissRequest = onDismiss, maxHeight = 720.dp) {
                DialogTitle("Edit the whole run")
                Text(
                    text = "$editableCount remaining ${if (editableCount == 1) "visit" else "visits"} will move. Completed and past visits stay where they are.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                TimeDropdown(
                    value = startTime,
                    onValueChange = { startTime = it },
                    label = "Start time",
                    modifier = Modifier.fillMaxWidth(),
                )
                DurationDropdown(
                    selectedMinutes = duration.toIntOrNull() ?: 0,
                    modifier = Modifier.fillMaxWidth(),
                    onPick = { duration = it.toString() },
                )

                OptionPicker(
                    options = SeriesSpacing.entries,
                    selected = spacing,
                    label = { it?.label ?: "Keep existing days" },
                    enabled = !saving,
                    onSelect = { spacing = it },
                )
                Text(
                    text = "Keep existing days only moves the clock. Choosing a frequency re-spaces the remaining visits from the first one.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Notes") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )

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
                        enabled = canSave,
                        onClick = {
                            job.seriesId?.let { seriesId ->
                                onSave(
                                    SeriesEditInput(
                                        seriesId = seriesId,
                                        startTime = startTime,
                                        frequency = spacing.frequency,
                                        durationMinutes = durationValue,
                                        notes = notes,
                                    ),
                                )
                            }
                        },
                    ) {
                        Text("Save run")
                    }
                }
    }
}

/**
 * One tap for how long the job runs: a dropdown of the usual slots instead
 * of a free-text minutes field and four floating buttons. An odd existing
 * duration (45 minutes, say) is kept in the list so editing never silently
 * rounds it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DurationDropdown(
    selectedMinutes: Int,
    modifier: Modifier = Modifier,
    onPick: (Int) -> Unit,
) {
    val standard = listOf(30, 60, 90, 120, 150, 180, 240, 300, 360, 480)
    val options = remember(selectedMinutes) {
        if (selectedMinutes > 0 && selectedMinutes !in standard) {
            (standard + selectedMinutes).sorted()
        } else {
            standard
        }
    }
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = !expanded },
        modifier = modifier,
    ) {
        OutlinedTextField(
            value = if (selectedMinutes > 0) durationLabel(selectedMinutes) else "",
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = { Text("How long") },
            placeholder = { Text("Pick hours") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .menuAnchor()
                .fillMaxWidth(),
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            options.forEach { minutes ->
                DropdownMenuItem(
                    text = { Text(durationLabel(minutes)) },
                    onClick = {
                        onPick(minutes)
                        expanded = false
                    },
                )
            }
        }
    }
}

private fun durationLabel(minutes: Int): String = when (minutes) {
    30 -> "30 minutes"
    60 -> "1 hour"
    90 -> "1½ hours"
    120 -> "2 hours"
    150 -> "2½ hours"
    180 -> "3 hours"
    240 -> "4 hours"
    300 -> "5 hours"
    360 -> "6 hours"
    480 -> "8 hours"
    else -> if (minutes % 60 == 0) {
        "${minutes / 60} hours"
    } else {
        "${minutes / 60}h ${minutes % 60}m".trim()
    }
}

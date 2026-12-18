package uk.co.jwgardenservices.crm.ui.reminders

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.launch
import uk.co.jwgardenservices.crm.data.reminders.ReminderStore
import uk.co.jwgardenservices.crm.data.reminders.reminderDue
import uk.co.jwgardenservices.crm.data.reminders.reminderIsLate
import uk.co.jwgardenservices.crm.data.reminders.repeatLabel
import uk.co.jwgardenservices.crm.domain.parseTimestamp
import uk.co.jwgardenservices.crm.ui.common.CompactScreenHeader
import uk.co.jwgardenservices.crm.ui.common.DateField
import uk.co.jwgardenservices.crm.ui.common.EmptyState
import uk.co.jwgardenservices.crm.ui.common.JwCard
import uk.co.jwgardenservices.crm.ui.common.OptionPicker
import uk.co.jwgardenservices.crm.ui.common.SectionLabel
import uk.co.jwgardenservices.crm.ui.common.TimeDropdown
import uk.co.jwgardenservices.crm.ui.common.friendly
import uk.co.jwgardenservices.crm.ui.theme.JwTokens
import uk.co.jwgardenservices.crm.voice.TeamStore.Reminder

private val UK: ZoneId = ZoneId.of("Europe/London")
private val REPEATS = listOf("none", "daily", "weekdays", "weekly", "monthly")

/**
 * General reminders: "charge the batteries", "van MOT". Type one and Add for
 * a list item, or give it a time (and a repeat) for Telegram to send it then.
 * The same list is on the home screen widget.
 */
@Composable
fun RemindersScreen(startAdding: Boolean = false, onStartedAdding: () -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val reminders by ReminderStore.items.collectAsStateWithLifecycle()
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<Reminder?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        ReminderStore.loadCached(context)
        ReminderStore.refresh(context).onFailure { error = it.friendly("Couldn't load your reminders") }
        loading = false
    }
    LaunchedEffect(startAdding) {
        if (startAdding) {
            adding = true
            onStartedAdding()
        }
    }

    fun run(block: suspend () -> Result<List<Reminder>>) {
        scope.launch {
            error = null
            block().onFailure { error = it.friendly("That didn't save. Check your signal and try again") }
        }
    }

    val now = ZonedDateTime.now(UK)
    val today = now.toLocalDate()
    val (dueNow, rest) = reminders.partition { r ->
        r.dueAt?.let { parseTimestamp(it) }?.atZone(UK)?.toLocalDate()?.let { !it.isAfter(today) } == true
    }
    val (later, anyTime) = rest.partition { it.dueAt != null }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = JwTokens.screenPadding, end = JwTokens.screenPadding, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(JwTokens.sectionGap),
    ) {
        item {
            CompactScreenHeader(
                title = "Reminders",
                subtitle = "On your home screen widget, and sent in Telegram when they're due",
            )
        }
        item {
            QuickAdd(
                focus = adding,
                onFocused = { adding = false },
                onAdd = { text -> run { ReminderStore.save(context, text, dueAt = null, repeat = "none") } },
                onAddWithTime = { text -> editing = Reminder(id = "", text = text) },
            )
        }
        error?.let { message ->
            item { Text(message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }
        if (loading && reminders.isEmpty()) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Loading…", style = MaterialTheme.typography.bodySmall)
                }
            }
        } else if (reminders.isEmpty()) {
            item {
                EmptyState(
                    icon = Icons.Outlined.Alarm,
                    title = "Nothing to remember",
                    body = "Add things like \"charge the batteries\" or \"van MOT\". In Telegram, say \"remind me to…\".",
                )
            }
        }
        listOf("Today" to dueNow, "Coming up" to later, "Any time" to anyTime).forEach { (title, list) ->
            if (list.isNotEmpty()) {
                item(key = "section-$title") {
                    ReminderSection(
                        title = title,
                        list = list,
                        now = now,
                        onTick = { r -> run { ReminderStore.done(context, r.id) } },
                        onOpen = { editing = it },
                    )
                }
            }
        }
    }

    editing?.let { reminder ->
        ReminderDialog(
            reminder = reminder,
            onDismiss = { editing = null },
            onSave = { text, dueAt, repeat ->
                editing = null
                run { ReminderStore.save(context, text, dueAt, repeat, id = reminder.id.ifBlank { null }) }
            },
            onDelete = if (reminder.id.isBlank()) null else {
                {
                    editing = null
                    run { ReminderStore.delete(context, reminder.id) }
                }
            },
        )
    }
}

@Composable
private fun QuickAdd(
    focus: Boolean,
    onFocused: () -> Unit,
    onAdd: (String) -> Unit,
    onAddWithTime: (String) -> Unit,
) {
    var text by rememberSaveable { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(focus) {
        if (focus) {
            runCatching { focusRequester.requestFocus() }
            onFocused()
        }
    }
    JwCard(modifier = Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it.take(200) },
            placeholder = { Text("Remember to…") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = {
                if (text.isNotBlank()) {
                    onAdd(text.trim())
                    text = ""
                }
            }),
            modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
        ) {
            Button(
                onClick = {
                    onAdd(text.trim())
                    text = ""
                },
                enabled = text.isNotBlank(),
            ) { Text("Add") }
            TextButton(
                onClick = {
                    onAddWithTime(text.trim())
                    text = ""
                },
            ) { Text("Add with a time…") }
        }
    }
}

@Composable
private fun ReminderSection(
    title: String,
    list: List<Reminder>,
    now: ZonedDateTime,
    onTick: (Reminder) -> Unit,
    onOpen: (Reminder) -> Unit,
) {
    JwCard(modifier = Modifier.fillMaxWidth(), padding = PaddingValues(0.dp)) {
        SectionLabel(title, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 2.dp))
        list.forEachIndexed { index, reminder ->
            if (index > 0) HorizontalDivider(Modifier.padding(start = 56.dp))
            ReminderRow(reminder, now, onTick = { onTick(reminder) }, onOpen = { onOpen(reminder) })
        }
        Spacer(Modifier.padding(bottom = 4.dp))
    }
}

@Composable
private fun ReminderRow(reminder: Reminder, now: ZonedDateTime, onTick: () -> Unit, onOpen: () -> Unit) {
    var ticked by remember(reminder.id, reminder.dueAt) { mutableStateOf(false) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(onClick = onOpen)
            .padding(end = 16.dp),
    ) {
        IconButton(
            onClick = {
                ticked = true
                onTick()
            },
            modifier = Modifier.padding(start = 4.dp),
        ) {
            Icon(
                if (ticked) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                contentDescription = "Tick off: ${reminder.text}",
                tint = MaterialTheme.colorScheme.primary,
            )
        }
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(reminder.text, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val details = listOfNotNull(reminderDue(reminder, now), repeatLabel(reminder.repeat), "from Telegram".takeIf { reminder.source == "telegram" })
            if (details.isNotEmpty()) {
                Text(
                    details.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (reminderIsLate(reminder, now)) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ReminderDialog(
    reminder: Reminder,
    onDismiss: () -> Unit,
    onSave: (text: String, dueAt: String?, repeat: String) -> Unit,
    onDelete: (() -> Unit)?,
) {
    val at = reminder.dueAt?.let { parseTimestamp(it) }?.atZone(UK)
    var text by remember { mutableStateOf(reminder.text) }
    var hasTime by remember { mutableStateOf(at != null || reminder.id.isBlank()) }
    var date by remember { mutableStateOf((at?.toLocalDate() ?: LocalDate.now(UK)).toString()) }
    var time by remember { mutableStateOf(at?.toLocalTime()?.toString()?.take(5) ?: "18:00") }
    var repeat by remember { mutableStateOf(reminder.repeat) }

    val dueAt: String? = if (!hasTime) null else runCatching {
        LocalDate.parse(date).atTime(LocalTime.parse(time)).atZone(UK).toInstant().toString()
    }.getOrNull()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (reminder.id.isBlank()) "New reminder" else "Reminder") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(200) },
                    label = { Text("Remember to…") },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier.fillMaxWidth(),
                )
                OptionPicker(
                    options = listOf(false, true),
                    selected = hasTime,
                    label = { if (it == true) "At a time" else "No time, just on the list" },
                    onSelect = {
                        hasTime = it
                        if (!it) repeat = "none"
                    },
                )
                if (hasTime) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        DateField(value = date, onValueChange = { date = it }, label = "Day", modifier = Modifier.weight(1f))
                        TimeDropdown(value = time, onValueChange = { time = it }, label = "Time", modifier = Modifier.weight(1f))
                    }
                    OptionPicker(
                        options = REPEATS,
                        selected = repeat,
                        label = { repeatLabel(it ?: "none") ?: "Just once" },
                        onSelect = { repeat = it },
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(text.trim(), dueAt, if (hasTime) repeat else "none") },
                enabled = text.isNotBlank() && (!hasTime || dueAt != null),
            ) { Text("Save") }
        },
        dismissButton = {
            Row {
                onDelete?.let { TextButton(onClick = it) { Text("Delete", color = MaterialTheme.colorScheme.error) } }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

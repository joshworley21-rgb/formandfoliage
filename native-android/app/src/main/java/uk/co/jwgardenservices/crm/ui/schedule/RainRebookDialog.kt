package uk.co.jwgardenservices.crm.ui.schedule

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import kotlinx.coroutines.launch
import uk.co.jwgardenservices.crm.data.model.Client
import uk.co.jwgardenservices.crm.data.model.JobDraft
import uk.co.jwgardenservices.crm.data.model.ScheduledJob
import uk.co.jwgardenservices.crm.domain.DayRain
import uk.co.jwgardenservices.crm.domain.RainRebook
import uk.co.jwgardenservices.crm.domain.formatTime
import uk.co.jwgardenservices.crm.domain.localDate
import uk.co.jwgardenservices.crm.domain.parseTimestamp
import uk.co.jwgardenservices.crm.ui.common.DateField
import uk.co.jwgardenservices.crm.ui.common.JwAlertDialog
import uk.co.jwgardenservices.crm.ui.common.Messaging
import uk.co.jwgardenservices.crm.ui.common.friendly

/**
 * The rain-day list: every visit booked on [wet], each with its own new date.
 * Saving a date and texting the client are separate taps, so nothing moves
 * until a date is saved and nobody is messaged until the owner sends it.
 * Which visits were moved and who was told is kept per wet day, so the list
 * still shows who's left to tell after closing it.
 */
/** Wet days from this list with a moved visit whose client hasn't been told yet. */
internal fun rainDaysLeftToTell(context: Context, days: List<LocalDate>): List<LocalDate> {
    val prefs = context.getSharedPreferences("rain-rebook", Context.MODE_PRIVATE)
    return days.filter { day ->
        val moved = prefs.getStringSet("moved:$day", emptySet()).orEmpty()
        val told = prefs.getStringSet("told:$day", emptySet()).orEmpty()
        (moved - told).isNotEmpty()
    }
}

@Composable
internal fun RainRebookDialog(
    wet: LocalDate,
    jobs: List<ScheduledJob>,
    clients: List<Client>,
    forecast: Map<LocalDate, DayRain>,
    saving: Boolean,
    saveJob: suspend (JobDraft) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("rain-rebook", Context.MODE_PRIVATE) }
    var moved by remember(wet) { mutableStateOf(prefs.getStringSet("moved:$wet", emptySet()).orEmpty()) }
    var told by remember(wet) { mutableStateOf(prefs.getStringSet("told:$wet", emptySet()).orEmpty()) }
    val suggested = remember(wet, forecast) { RainRebook.suggest(wet, forecast) }
    val picked = remember(wet) { mutableStateMapOf<String, String>() }
    var error by remember { mutableStateOf<String?>(null) }
    val byId = clients.associateBy { it.id }

    // Still on the wet day, or moved off it from this list.
    val listed = jobs.filter { job ->
        job.status == "scheduled" &&
            (job.id in moved || parseTimestamp(job.startsAt)?.localDate() == wet)
    }.sortedBy { it.startsAt }
    val rows = listed.map { job ->
        val start = parseTimestamp(job.startsAt)
        RainRebook.Row(
            jobId = job.id,
            clientName = byId[job.clientId]?.name ?: "Client",
            time = start?.formatTime().orEmpty(),
            bookedOn = start?.localDate() ?: wet,
            moved = job.id in moved && start?.localDate() != wet,
            told = job.id in told,
            hasPhone = !byId[job.clientId]?.phone.isNullOrBlank(),
        )
    }

    fun keep(key: String, ids: Set<String>) {
        prefs.edit().putStringSet("$key:$wet", ids).apply()
    }

    suspend fun move(job: ScheduledJob, to: LocalDate) {
        val start = parseTimestamp(job.startsAt) ?: return
        saveJob(
            JobDraft(
                id = job.id,
                clientId = job.clientId,
                date = to.toString(),
                time = start.formatTime(),
                durationMinutes = job.durationMinutes,
                notes = job.notes,
            ),
        )
        moved = moved + job.id
        keep("moved", moved)
    }

    JwAlertDialog(
        onDismissRequest = { if (!saving) onClose() },
        title = { Text("Rain day: ${RainRebook.summary(rows)}") },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "Each visit keeps its booking until you save a new date. Park one to take it off the Rota and rebook it from Home later. Texts open in your messages app for you to send.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                rows.forEach { row ->
                    val job = listed.first { it.id == row.jobId }
                    val client = byId[job.clientId]
                    HorizontalDivider()
                    Text("${row.time}  ${row.clientName}", style = MaterialTheme.typography.titleSmall)
                    when (row.step) {
                        RainRebook.Step.ToMove -> {
                            val date = picked[row.jobId] ?: suggested.toString()
                            DateField(date, { picked[row.jobId] = it }, label = "New date")
                            TextButton(
                                enabled = !saving && LocalDate.parse(date) != wet,
                                onClick = {
                                    scope.launch {
                                        error = null
                                        runCatching { move(job, LocalDate.parse(date)) }
                                            .onFailure { error = it.friendly("Could not move that visit") }
                                    }
                                },
                            ) { Text("Save new date") }
                            TextButton(
                                enabled = !saving,
                                onClick = {
                                    scope.launch {
                                        error = null
                                        runCatching {
                                            uk.co.jwgardenservices.crm.ui.dashboard.moveDraft(
                                                job,
                                                wet,
                                                uk.co.jwgardenservices.crm.data.repository.ON_HOLD,
                                            )?.let { saveJob(it) }
                                        }.onFailure { error = it.friendly("Could not park that visit") }
                                    }
                                },
                            ) { Text("Park, no date yet") }
                        }
                        RainRebook.Step.ToTell -> {
                            Text("Moved to ${row.bookedOn}. Not told yet.", style = MaterialTheme.typography.bodySmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(onClick = {
                                    val text = RainRebook.message(
                                        row.clientName.substringBefore(' '),
                                        wet,
                                        row.bookedOn,
                                        row.time,
                                    )
                                    if (Messaging.sms(context, client?.phone.orEmpty(), text)) {
                                        told = told + row.jobId
                                        keep("told", told)
                                    }
                                }) { Text("Text them") }
                                TextButton(onClick = {
                                    told = told + row.jobId
                                    keep("told", told)
                                }) { Text("Told another way") }
                            }
                        }
                        RainRebook.Step.Done -> Text(
                            if (row.told) "Moved to ${row.bookedOn} and told." else "Moved to ${row.bookedOn}. No number to text.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            val toMove = listed.filter { it.id !in moved || parseTimestamp(it.startsAt)?.localDate() == wet }
            if (toMove.size > 1) {
                TextButton(enabled = !saving, onClick = {
                    scope.launch {
                        error = null
                        runCatching {
                            toMove.forEach { job ->
                                move(job, picked[job.id]?.let(LocalDate::parse)?.takeIf { it != wet } ?: suggested)
                            }
                        }.onFailure { error = it.friendly("Could not move those visits") }
                    }
                }) { Text("Save all ${toMove.size}") }
            }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Close") } },
    )
}

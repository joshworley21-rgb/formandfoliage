package uk.co.jwgardenservices.crm.ui.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import kotlinx.coroutines.launch
import uk.co.jwgardenservices.crm.data.model.JobDraft
import uk.co.jwgardenservices.crm.data.model.ScheduledJob
import uk.co.jwgardenservices.crm.data.repository.ON_HOLD
import uk.co.jwgardenservices.crm.domain.formatDayMonth
import uk.co.jwgardenservices.crm.domain.formatShortWeekday
import uk.co.jwgardenservices.crm.domain.formatTime
import uk.co.jwgardenservices.crm.domain.localDate
import uk.co.jwgardenservices.crm.domain.parseTimestamp
import uk.co.jwgardenservices.crm.ui.CrmUiState
import uk.co.jwgardenservices.crm.ui.CrmViewModel
import uk.co.jwgardenservices.crm.ui.common.DateField
import uk.co.jwgardenservices.crm.ui.common.JwAlertDialog
import uk.co.jwgardenservices.crm.ui.common.JwCard
import uk.co.jwgardenservices.crm.ui.common.PillButton
import uk.co.jwgardenservices.crm.ui.common.PillStyle
import uk.co.jwgardenservices.crm.ui.common.friendly

/** The draft that moves [job] to [date] (same time) and sets its [status]. */
internal fun moveDraft(job: ScheduledJob, date: LocalDate, status: String): JobDraft? {
    val start = parseTimestamp(job.startsAt) ?: return null
    return JobDraft(
        id = job.id,
        clientId = job.clientId,
        date = date.toString(),
        time = start.formatTime(),
        durationMinutes = job.durationMinutes,
        notes = job.notes,
        status = status,
    )
}

/** Takes a booked visit off the rota without a new date, keeping its original time. */
internal suspend fun parkJob(viewModel: CrmViewModel, job: ScheduledJob) {
    val day = parseTimestamp(job.startsAt)?.localDate() ?: return
    moveDraft(job, day, ON_HOLD)?.let { viewModel.saveJob(it) }
}

/**
 * Home's "On hold" card: visits taken off the rota (rain, client away, waiting
 * on materials) that still need a new date. Hidden when there are none.
 */
@Composable
internal fun OnHoldCard(state: CrmUiState, viewModel: CrmViewModel, today: LocalDate) {
    val parked = state.parkedJobs.sortedBy { it.startsAt }
    if (parked.isEmpty()) return
    val scope = rememberCoroutineScope()
    val names = state.clients.associate { it.id to it.name }
    var rebooking by remember { mutableStateOf<ScheduledJob?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    JwCard(modifier = Modifier.fillMaxWidth()) {
        Text("On hold", style = MaterialTheme.typography.titleMedium)
        Text(
            "${parked.size} ${if (parked.size == 1) "visit" else "visits"} to rebook",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        parked.take(6).forEach { job ->
            HorizontalDivider()
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(names[job.clientId] ?: "A client", style = MaterialTheme.typography.titleSmall)
                    Text(
                        parseTimestamp(job.startsAt)?.let { "Was ${it.formatShortWeekday()} ${it.formatDayMonth()} · ${it.formatTime()}" }.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                PillButton(
                    label = "Rebook",
                    onClick = { rebooking = job },
                    enabled = !state.saving,
                    style = PillStyle.Forest,
                )
            }
        }
        if (parked.size > 6) {
            Text(
                "and ${parked.size - 6} more",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    }

    rebooking?.let { job ->
        var date by remember(job.id) { mutableStateOf(today.plusDays(1).toString()) }
        val name = names[job.clientId] ?: "this client"
        JwAlertDialog(
            onDismissRequest = { if (!state.saving) rebooking = null },
            title = { Text("Rebook $name") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    DateField(date, { date = it }, label = "New date")
                    Text(
                        "Same time as before. Change the time on the Rota afterwards if needed.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = !state.saving, onClick = {
                    scope.launch {
                        error = null
                        runCatching {
                            val day = LocalDate.parse(date)
                            moveDraft(job, day, "scheduled")?.let { viewModel.saveJob(it) }
                        }.onSuccess { rebooking = null }
                            .onFailure { error = it.friendly("Could not rebook that visit"); rebooking = null }
                    }
                }) { Text("Rebook") }
            },
            dismissButton = {
                Row {
                    TextButton(enabled = !state.saving, onClick = {
                        scope.launch {
                            error = null
                            runCatching {
                                val day = parseTimestamp(job.startsAt)?.localDate() ?: today
                                moveDraft(job, day, "cancelled")?.let { viewModel.saveJob(it) }
                            }.onFailure { error = it.friendly("Could not cancel that visit") }
                            rebooking = null
                        }
                    }) { Text("Cancel visit") }
                    TextButton(onClick = { rebooking = null }) { Text("Close") }
                }
            },
        )
    }
}

package uk.co.jwgardenservices.crm.ui.dashboard

import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import uk.co.jwgardenservices.crm.data.model.ScheduledJob
import uk.co.jwgardenservices.crm.data.model.VisitDraft
import uk.co.jwgardenservices.crm.domain.localDate
import uk.co.jwgardenservices.crm.domain.parseTimestamp
import uk.co.jwgardenservices.crm.ui.CrmUiState
import uk.co.jwgardenservices.crm.ui.CrmViewModel
import uk.co.jwgardenservices.crm.ui.common.friendly
import uk.co.jwgardenservices.crm.ui.common.rememberConfirmHaptic
import uk.co.jwgardenservices.crm.ui.schedule.CompleteJobDialog

/**
 * Finish visit, for the owner: hours, materials, work done and a note for
 * next time on one screen, then a plain answer about where it's saved: on
 * this phone (it'll sync when there's signal) or already on the server.
 */
@Composable
fun FinishVisitDialog(
    job: ScheduledJob,
    state: CrmUiState,
    viewModel: CrmViewModel,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val confirmTap = rememberConfirmHaptic()
    var error by remember(job.id) { mutableStateOf<String?>(null) }
    val client = state.clients.find { it.id == job.clientId }
    CompleteJobDialog(
        job = job,
        client = client,
        clientName = client?.name ?: "A client",
        isStaff = false,
        alreadyLogged = null,
        saving = state.saving,
        errorMessage = error,
        onDismiss = { if (!state.saving) onClose() },
        onUseLogged = {},
        onComplete = { hours, materials, note, description, missed, amount, nextTime ->
            val day = parseTimestamp(job.startsAt)?.localDate()?.toString() ?: return@CompleteJobDialog
            scope.launch {
                error = null
                try {
                    viewModel.saveVisit(
                        VisitDraft(
                            clientId = job.clientId,
                            visitDate = day,
                            hours = hours,
                            materialsCost = materials,
                            materialsNote = note,
                            description = description,
                            amount = amount,
                            missed = missed,
                            completesJobId = job.id,
                            jobOutcome = if (missed) "missed" else "done",
                        ),
                    )
                    val nextOn = nextTime?.let { runCatching { viewModel.noteForNextVisit(job.clientId, it) }.getOrNull() }
                    confirmTap()
                    savedMessage(context, offline = state.offline, nextTime = nextTime, nextOn = nextOn)
                    onClose()
                } catch (failure: Exception) {
                    error = failure.friendly("Could not save that visit")
                }
            }
        },
        askHours = true,
    )
}

/**
 * Where a finished visit went. Saved changes always land on the phone first
 * and sync from the queue, so offline means "on this phone for now".
 */
internal fun savedMessage(
    context: Context,
    offline: Boolean,
    nextTime: String? = null,
    nextOn: java.time.LocalDate? = null,
) {
    val saved = if (offline) {
        "Saved on this phone. It'll sync when you have signal."
    } else {
        "Visit saved and syncing."
    }
    val note = when {
        nextTime == null -> ""
        nextOn != null -> " Note added to the visit on ${nextOn.format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM", java.util.Locale.UK))}."
        else -> " Nothing booked yet, so the note for next time wasn't added anywhere."
    }
    Toast.makeText(context, saved + note, Toast.LENGTH_LONG).show()
}

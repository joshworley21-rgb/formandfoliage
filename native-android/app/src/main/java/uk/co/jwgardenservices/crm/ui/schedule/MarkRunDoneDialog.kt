package uk.co.jwgardenservices.crm.ui.schedule

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import uk.co.jwgardenservices.crm.data.model.Client
import uk.co.jwgardenservices.crm.data.model.ScheduledJob
import uk.co.jwgardenservices.crm.domain.BillingSource
import uk.co.jwgardenservices.crm.domain.money
import uk.co.jwgardenservices.crm.domain.parseTimestamp
import uk.co.jwgardenservices.crm.domain.priceVisit
import uk.co.jwgardenservices.crm.ui.common.DialogTitle
import uk.co.jwgardenservices.crm.ui.common.JwDialog
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * A run started in the past: its earlier visits, ticked, at their booked
 * length — mark them all done in one go (each becomes a visit at the
 * client's rate, ready to bill). Untick any that didn't happen.
 */
@Composable
internal fun MarkRunDoneDialog(
    client: Client,
    jobs: List<ScheduledJob>,
    saving: Boolean,
    errorMessage: String?,
    /** Jobs whose day already has a visit logged for this client: unticked, labelled. */
    alreadyLogged: Set<String> = emptySet(),
    onDismiss: () -> Unit,
    onConfirm: (List<Pair<ScheduledJob, Double>>) -> Unit,
) {
    val format = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK)
    var ticked by remember(jobs) { mutableStateOf(jobs.map { it.id }.toSet() - alreadyLogged) }
    // One length for all, defaulting to the booked length: the usual case.
    val booked = jobs.firstOrNull()?.durationMinutes?.div(60.0) ?: 1.0
    var hoursText by remember(jobs) { mutableStateOf(booked.toString().removeSuffix(".0")) }
    val hours = hoursText.toDoubleOrNull()?.takeIf { it > 0 && it <= 24 }
    val source = BillingSource(client.billingMode, client.hourlyRate, client.fixedPrice)
    val each = hours?.let { priceVisit(source, it, 0.0) }
    val count = ticked.size

    JwDialog(onDismissRequest = onDismiss) {
        DialogTitle(
            title = "Mark past visits done",
            description = "${client.name}: ${jobs.size} earlier ${if (jobs.size == 1) "visit" else "visits"} in this run " +
                "aren't marked yet. Untick any that didn't happen.",
        )
        OutlinedTextField(
            value = hoursText,
            onValueChange = { hoursText = it.filter { c -> c.isDigit() || c == '.' } },
            label = { Text("Hours each") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            supportingText = { each?.let { Text("${money(it)} each at their rate") } },
            modifier = Modifier.fillMaxWidth(),
        )
        jobs.forEach { job ->
            val day = parseTimestamp(job.startsAt)?.atZone(ZoneId.systemDefault())?.toLocalDate()
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .clickable { ticked = if (job.id in ticked) ticked - job.id else ticked + job.id },
            ) {
                Checkbox(
                    checked = job.id in ticked,
                    onCheckedChange = { on -> ticked = if (on) ticked + job.id else ticked - job.id },
                )
                Text(day?.format(format) ?: "—", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                if (job.id in alreadyLogged) {
                    Text(
                        "already logged",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
            TextButton(onClick = onDismiss, enabled = !saving, modifier = Modifier.weight(1f)) { Text("Cancel") }
            Button(
                onClick = { hours?.let { h -> onConfirm(jobs.filter { it.id in ticked }.map { it to h }) } },
                enabled = !saving && count > 0 && hours != null,
                modifier = Modifier.weight(2f),
            ) {
                Text(
                    if (count == 0) "None ticked" else "Mark $count done" +
                        (each?.let { " · ${money(it * count)}" } ?: ""),
                )
            }
        }
    }
}

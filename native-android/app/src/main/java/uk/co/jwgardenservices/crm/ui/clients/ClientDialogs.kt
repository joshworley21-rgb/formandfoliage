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

// The client page (editor with its summary) and the photos dialog, split out of ClientsScreen.

/** Where a client stands, shown at the top of their page. */
internal data class ClientSummary(
    val status: uk.co.jwgardenservices.crm.domain.ClientStatus?,
    val recent: List<uk.co.jwgardenservices.crm.data.model.Visit>,
    val unbilled: Double,
)

/** Owed, not invoiced yet and next visit as three figures, then the last few visits. */
@Composable
internal fun ClientSummaryCard(summary: ClientSummary) {
    val today = java.time.LocalDate.now()
    androidx.compose.material3.Surface(
        shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
        color = JwTheme.colors.track,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SummaryFigure(
                    "Owes",
                    money(summary.status?.owed ?: 0.0),
                    alert = (summary.status?.owed ?: 0.0) > 0.0,
                    modifier = Modifier.weight(1f),
                )
                SummaryFigure("To invoice", money(summary.unbilled), modifier = Modifier.weight(1f))
                SummaryFigure(
                    "Next visit",
                    summary.status?.nextJob?.let { uk.co.jwgardenservices.crm.domain.ClientStatuses.short(it, today) } ?: "None",
                    modifier = Modifier.weight(1f),
                )
            }
            if (summary.recent.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Recent visits", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    summary.recent.forEach { visit ->
                        Row {
                            Text(
                                uk.co.jwgardenservices.crm.domain.parseDate(visit.visitDate)
                                    ?.let { uk.co.jwgardenservices.crm.domain.ClientStatuses.short(it, today) } ?: visit.visitDate,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.width(84.dp),
                            )
                            Text(
                                listOfNotNull(
                                    visit.hours.takeIf { it > 0 }?.let { h -> if (h % 1.0 == 0.0) "${h.toInt()}h" else "${h}h" },
                                    visit.description?.takeIf { it.isNotBlank() },
                                ).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(money(visit.amount), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun SummaryFigure(label: String, value: String, modifier: Modifier = Modifier, alert: Boolean = false) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            value,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = if (alert) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
        )
    }
}

@Composable
internal fun ClientEditorDialog(
    existing: Client?,
    summary: ClientSummary? = null,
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
                DialogTitle(if (existing == null) "Add client" else existing.name)
                summary?.let { ClientSummaryCard(it) }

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
internal fun ClientPhotosDialog(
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

package uk.co.jwgardenservices.crm.ui.voice

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import uk.co.jwgardenservices.crm.data.model.Enquiry
import uk.co.jwgardenservices.crm.domain.formatDayMonthYear
import uk.co.jwgardenservices.crm.domain.parseTimestamp
import uk.co.jwgardenservices.crm.ui.CrmViewModel
import uk.co.jwgardenservices.crm.ui.common.DialogTitle
import uk.co.jwgardenservices.crm.ui.common.EmptyState
import uk.co.jwgardenservices.crm.ui.common.JwCard
import uk.co.jwgardenservices.crm.ui.common.JwDialog
import uk.co.jwgardenservices.crm.ui.common.SegmentedPillTabs
import uk.co.jwgardenservices.crm.ui.common.StatusChip
import uk.co.jwgardenservices.crm.voice.EnquiryDraft
import uk.co.jwgardenservices.crm.voice.EnquiryReplyClient
import uk.co.jwgardenservices.crm.voice.InboxDrafts
import uk.co.jwgardenservices.crm.voice.ReplyTone

private val CATEGORY_LABELS = mapOf(
    "lawn" to "Lawn",
    "hedge" to "Hedges",
    "garden_tidy" to "Garden tidy",
    "clearance" to "Clearance",
    "planting" to "Planting",
    "design" to "Design",
    "tree" to "Trees",
    "regular_maintenance" to "Regular upkeep",
    "other" to "Other",
)

/**
 * Secretary's inbox: the open website enquiries, sorted and answered.
 *
 * "Sort new" asks the `enquiry-reply` function about each unsorted new
 * enquiry, which tags it (job type, urgency, spam) and drafts a reply in the
 * same request. Urgent ones rise to the top and likely spam sinks. Opening an
 * enquiry shows the draft to edit; "Open in email" hands it to the mail app,
 * where the owner presses send. Nothing leaves the phone on its own.
 */
@Composable
fun SecretaryInbox(viewModel: CrmViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val drafts by InboxDrafts.drafts.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var working by remember { mutableStateOf<Set<String>>(emptySet()) }
    var sortingAll by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf<Enquiry?>(null) }
    val links = LocalSecretaryLinks.current

    val openEnquiries = remember(state.enquiries, drafts) {
        state.enquiries
            .filter { it.status == "new" || it.status == "contacted" }
            .sortedWith(
                compareBy<Enquiry> { enquiry ->
                    val draft = drafts[enquiry.id]
                    when {
                        draft?.spam == true -> 4
                        enquiry.status == "contacted" -> 3
                        draft?.urgency == "high" -> 0
                        draft?.urgency == "low" -> 2
                        else -> 1
                    }
                }.thenByDescending { it.createdAt.orEmpty() },
            )
    }
    val unsorted = openEnquiries.filter { it.status == "new" && drafts[it.id] == null }

    suspend fun fetch(enquiry: Enquiry, tone: ReplyTone = ReplyTone.Friendly): Boolean {
        working = working + enquiry.id
        val result = EnquiryReplyClient.draft(enquiry.id, tone)
        working = working - enquiry.id
        result.onSuccess { InboxDrafts.put(it) }
        result.onFailure { toast(context, it.message ?: "Could not draft a reply") }
        return result.isSuccess
    }

    Column(modifier = modifier) {
        if (openEnquiries.isEmpty()) {
            EmptyState(
                icon = Icons.Outlined.Inbox,
                title = "Inbox clear",
                body = "New website enquiries land here. Secretary sorts them and drafts your replies.",
                modifier = Modifier.padding(top = 32.dp),
            )
            return@Column
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = when {
                    unsorted.isEmpty() -> "${openEnquiries.size} open · all sorted"
                    else -> "${openEnquiries.size} open · ${unsorted.size} to sort"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            if (unsorted.isNotEmpty()) {
                Button(
                    enabled = !sortingAll,
                    onClick = {
                        sortingAll = true
                        scope.launch {
                            // One at a time: a handful of enquiries, and a
                            // failure (no signal) should stop the run, not
                            // fire ten more doomed requests.
                            for (enquiry in unsorted) {
                                if (!fetch(enquiry)) break
                            }
                            sortingAll = false
                        }
                    },
                ) {
                    if (sortingAll) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    Text("Sort new")
                }
            }
        }

        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(bottom = 24.dp),
            modifier = Modifier.weight(1f),
        ) {
            items(openEnquiries, key = { it.id }) { enquiry ->
                InboxCard(
                    enquiry = enquiry,
                    draft = drafts[enquiry.id],
                    busy = enquiry.id in working,
                    onOpen = {
                        open = enquiry
                        if (drafts[enquiry.id] == null && enquiry.id !in working) {
                            scope.launch { fetch(enquiry) }
                        }
                    },
                )
            }
        }
    }

    open?.let { enquiry ->
        ReplyDialog(
            enquiry = enquiry,
            draft = drafts[enquiry.id],
            busy = enquiry.id in working,
            onRewrite = { tone -> scope.launch { fetch(enquiry, tone) } },
            onEdit = { subject, body -> InboxDrafts.edit(enquiry.id, subject, body) },
            onMakeQuote = {
                open = null
                viewModel.startQuoteFromEnquiry(enquiry)
                links.open("quotes")
            },
            onSent = { markContacted ->
                open = null
                if (markContacted && enquiry.status == "new") {
                    scope.launch {
                        runCatching { viewModel.updateEnquiryStatus(enquiry.id, "contacted") }
                            .onFailure { toast(context, it.message ?: "Could not update the enquiry") }
                    }
                }
            },
            onDismiss = { open = null },
        )
    }
}

@Composable
private fun InboxCard(
    enquiry: Enquiry,
    draft: EnquiryDraft?,
    busy: Boolean,
    onOpen: () -> Unit,
) {
    JwCard(
        modifier = Modifier.fillMaxWidth(),
        onClick = onOpen,
        padding = PaddingValues(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = enquiry.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = buildString {
                        append(if (enquiry.status == "contacted") "Replied" else "New")
                        parseTimestamp(enquiry.createdAt)?.let { append(" · ${it.formatDayMonthYear()}") }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (busy) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
        }

        Spacer(Modifier.height(8.dp))
        Text(
            text = draft?.summary?.takeIf { it.isNotBlank() }
                ?: enquiry.message?.takeIf { it.isNotBlank() }
                ?: "No message",
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )

        if (draft != null) {
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SortChips(draft)
            }
        }
    }
}

@Composable
private fun SortChips(draft: EnquiryDraft) {
    val scheme = MaterialTheme.colorScheme
    if (draft.spam) {
        StatusChip("Likely spam", scheme.onErrorContainer, scheme.errorContainer)
        return
    }
    when (draft.urgency) {
        "high" -> StatusChip("Urgent", scheme.onErrorContainer, scheme.errorContainer)
        "low" -> StatusChip("No rush", scheme.onSurfaceVariant, scheme.surfaceVariant)
        else -> Unit
    }
    StatusChip(
        CATEGORY_LABELS[draft.category] ?: "Other",
        scheme.onSecondaryContainer,
        scheme.secondaryContainer,
    )
    StatusChip("Reply drafted", scheme.onPrimaryContainer, scheme.primaryContainer)
}

@Composable
private fun ReplyDialog(
    enquiry: Enquiry,
    draft: EnquiryDraft?,
    busy: Boolean,
    onRewrite: (ReplyTone) -> Unit,
    onEdit: (String, String) -> Unit,
    onMakeQuote: () -> Unit,
    onSent: (markContacted: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var tone by remember { mutableStateOf(ReplyTone.Friendly) }
    var markContacted by remember { mutableStateOf(true) }
    val subject = draft?.subject.orEmpty()
    val body = draft?.body.orEmpty()
    val email = enquiry.email?.trim()?.takeIf { it.isNotEmpty() }
    val phone = enquiry.phone?.trim()?.takeIf { it.isNotEmpty() }

    JwDialog(onDismissRequest = onDismiss) {
        DialogTitle(
            title = "Reply to ${enquiry.name}",
            description = listOfNotNull(email, phone).joinToString(" · ").ifEmpty { null },
        )

        Text(
            text = enquiry.message?.takeIf { it.isNotBlank() } ?: "No message",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 6,
            overflow = TextOverflow.Ellipsis,
        )

        if (draft?.spam == true) {
            Text(
                text = "Secretary thinks this is spam. You probably don't need to reply.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }

        SegmentedPillTabs(
            options = ReplyTone.entries,
            selected = tone,
            onSelect = {
                tone = it
                onRewrite(it)
            },
            label = { it.label },
        )

        if (draft == null || busy) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 24.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text("Secretary is writing…", style = MaterialTheme.typography.bodyMedium)
            }
        } else {
            OutlinedTextField(
                value = subject,
                onValueChange = { onEdit(it, body) },
                label = { Text("Subject") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = body,
                onValueChange = { onEdit(subject, it) },
                label = { Text("Reply") },
                minLines = 8,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                text = "Check prices and dates before sending. Secretary only knows what's in your business profile.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (enquiry.status == "new") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = markContacted, onCheckedChange = { markContacted = it })
                    Text("Mark as contacted", style = MaterialTheme.typography.bodyMedium)
                }
            }

            if (email != null) {
                Button(
                    onClick = {
                        if (openEmail(context, email, subject, body)) onSent(markContacted)
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Open in email") }
            }
            if (phone != null) {
                OutlinedButton(
                    onClick = {
                        if (openText(context, phone, body)) onSent(markContacted)
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (email == null) "Send as text" else "Send as text instead") }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { copy(context, body) }) { Text("Copy") }
                TextButton(onClick = onMakeQuote) { Text("Make a quote") }
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        }

        if (draft == null || busy) {
            TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) { Text("Close") }
        }
    }
}

private fun openEmail(context: Context, to: String, subject: String, body: String): Boolean {
    val intent = Intent(Intent.ACTION_SENDTO).apply {
        data = Uri.parse("mailto:$to")
        putExtra(Intent.EXTRA_EMAIL, arrayOf(to))
        putExtra(Intent.EXTRA_SUBJECT, subject)
        putExtra(Intent.EXTRA_TEXT, body)
    }
    return try {
        context.startActivity(Intent.createChooser(intent, "Send reply"))
        true
    } catch (error: ActivityNotFoundException) {
        toast(context, "No email app found")
        false
    }
}

private fun openText(context: Context, phone: String, body: String): Boolean {
    val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$phone")).apply {
        putExtra("sms_body", body)
    }
    return try {
        context.startActivity(intent)
        true
    } catch (error: ActivityNotFoundException) {
        toast(context, "No messaging app found")
        false
    }
}

private fun copy(context: Context, text: String) {
    context.getSystemService(android.content.ClipboardManager::class.java)
        ?.setPrimaryClip(ClipData.newPlainText("Reply", text))
    toast(context, "Reply copied")
}

private fun toast(context: Context, message: String) {
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}

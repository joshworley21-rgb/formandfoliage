package uk.co.jwgardenservices.crm.ui.voice

import uk.co.jwgardenservices.crm.ui.common.friendly
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Badge
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import uk.co.jwgardenservices.crm.ui.CrmViewModel
import uk.co.jwgardenservices.crm.ui.theme.JwTheme
import uk.co.jwgardenservices.crm.ui.theme.JwTokens
import uk.co.jwgardenservices.crm.voice.ChatAction
import uk.co.jwgardenservices.crm.voice.MissedCalls
import uk.co.jwgardenservices.crm.voice.SecretaryStore
import uk.co.jwgardenservices.crm.voice.SocialPost
import uk.co.jwgardenservices.crm.voice.TeamStore

/**
 * A card under a helper's message: a draft to send, work to log, posts to
 * share, or a screen to open. Using it marks it done, and files the result
 * where the rest of the app looks (enquiry contacted, quote nudged, call
 * handled, visit logged).
 */
@Composable
internal fun ActionCard(
    action: ChatAction,
    viewModel: CrmViewModel,
    onDone: () -> Unit,
    onOpen: (String) -> Unit,
) {
    when (action.type) {
        "open" -> {
            OutlinedButton(onClick = { onOpen(action.screen ?: "talk") }) {
                Text(action.label ?: "Open")
            }
            return
        }
        "social_posts" -> {
            SocialPostsGroup(action = action, onDone = onDone, onOpenSocial = { onOpen("social") })
            return
        }
        "sort_emails" -> {
            SortEmailsButton(label = action.label ?: "Sort emails into folders", done = action.done, onDone = onDone)
            return
        }
        "email_reply" -> {
            EmailReplyCard(action = action, onDone = onDone, onOpen = onOpen)
            return
        }
        "log_work" -> {
            LogWorkCard(action = action, viewModel = viewModel, onDone = onDone)
            return
        }
        "clear_rota" -> {
            // Cancelling a run of jobs in one tap is done from Telegram; here
            // the rota opens so the jobs can be cleared by hand.
            OutlinedButton(onClick = { onOpen("schedule") }) {
                Text("Open the rota")
            }
            return
        }
    }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val title: String
    val initialBody: String
    val email: String?
    val phone: String?
    val subject: String
    when (action.type) {
        "enquiry_reply" -> {
            title = "Reply to ${action.contact?.name ?: "enquiry"}"
            initialBody = action.draft?.body.orEmpty()
            email = action.contact?.email
            phone = action.contact?.phone
            subject = action.draft?.subject ?: "Re: your enquiry"
        }
        "quote_nudge" -> {
            title = "Nudge ${action.name ?: "customer"} · ${action.number.orEmpty()}"
            initialBody = action.body.orEmpty()
            email = action.email
            phone = action.phone
            subject = action.subject ?: "Your quote"
        }
        "text_back" -> {
            title = "Text back ${action.who ?: ""}".trim()
            initialBody = action.body.orEmpty()
            email = null
            phone = action.phone
            subject = ""
        }
        else -> return
    }
    var body by remember(action.type, action.callKey, action.quoteId, action.draft?.enquiryId) {
        mutableStateOf(initialBody)
    }
    var changed by remember(action.type, action.callKey, action.quoteId, action.draft?.enquiryId) {
        mutableStateOf<String?>(null)
    }

    fun afterSend() {
        onDone()
        // Offer to learn from the owner's changes; nothing is sent until they tap.
        if (body.trim() != initialBody.trim()) changed = body
        when (action.type) {
            "enquiry_reply" -> action.draft?.enquiryId?.let { id ->
                val enquiry = state.enquiries.firstOrNull { it.id == id }
                if (enquiry?.status == "new") {
                    scope.launch { runCatching { viewModel.updateEnquiryStatus(id, "contacted") } }
                }
            }
            "quote_nudge" -> action.quoteId?.let { SecretaryStore.recordQuoteFollowup(it, "nudged") }
            "text_back" -> action.callKey?.let { SecretaryStore.recordMissedCall(it, "texted") }
        }
    }

    Surface(
        shape = RoundedCornerShape(JwTokens.cardRadius),
        color = MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(JwTokens.hairline, JwTheme.colors.cardBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                if (action.done) {
                    Icon(
                        Icons.Outlined.CheckCircle,
                        contentDescription = "Sent",
                        tint = JwTheme.colors.positive,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            action.contact?.message?.takeIf { action.type == "enquiry_reply" && it.isNotBlank() }?.let { message ->
                OriginalMessage(label = "What ${action.contact?.name?.ifBlank { null } ?: "they"} wrote", text = message)
            }
            action.draft?.takeIf { action.type == "enquiry_reply" }?.let { draft ->
                val tags = listOfNotNull(
                    if (draft.spam) "Likely spam" else null,
                    if (draft.urgency == "high") "Urgent" else null,
                    draft.category.replace('_', ' ').replaceFirstChar { it.uppercase() },
                )
                Text(tags.joinToString(" · "), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            }
            OutlinedTextField(
                value = body,
                onValueChange = { text ->
                    body = text
                    if (action.type == "enquiry_reply") {
                        action.draft?.let { uk.co.jwgardenservices.crm.voice.InboxDrafts.edit(it.enquiryId, subject, text) }
                    }
                },
                minLines = 3,
                maxLines = 10,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (email != null) {
                    Button(onClick = {
                        if (openEmail(context, email, subject, body)) afterSend()
                    }) { Text("Email") }
                }
                if (phone != null) {
                    val textFirst = email == null
                    if (textFirst) {
                        Button(onClick = {
                            if (launchIntent(context, MissedCalls.textBackIntent(phone, body), "No messaging app found")) afterSend()
                        }) { Text("Send text") }
                    } else {
                        OutlinedButton(onClick = {
                            if (launchIntent(context, MissedCalls.textBackIntent(phone, body), "No messaging app found")) afterSend()
                        }) { Text("Text") }
                    }
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { copyText(context, body) }) { Text("Copy") }
            }
            when (action.type) {
                "enquiry_reply" -> Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = {
                        val enquiry = state.enquiries.firstOrNull { it.id == action.draft?.enquiryId }
                        if (enquiry != null) {
                            viewModel.startQuoteFromEnquiry(enquiry)
                            onOpen("quotes")
                        } else {
                            toast(context, "That enquiry isn't on this phone yet — pull to refresh")
                        }
                    }) { Text("Make a quote") }
                    TextButton(onClick = { onOpen("inbox") }) { Text("Open Inbox") }
                }
                "quote_nudge" -> TextButton(onClick = { onOpen("chase") }) { Text("Open Chase list") }
                "text_back" -> TextButton(onClick = {
                    phone?.let { launchIntent(context, Intent(Intent.ACTION_DIAL, Uri.parse("tel:$it")), "No phone app found") }
                }) { Text("Call instead") }
            }
            changed?.let { sent ->
                LearnOffer(kind = action.type, original = initialBody, edited = sent, onClose = { changed = null })
            }
        }
    }
}

/**
 * A batch of post ideas, folded to one line until asked for: how many, for
 * where, and their titles, with View posts and Sign off. Sign off marks the
 * card used, so the team knows they've been dealt with.
 */
@Composable
private fun SocialPostsGroup(action: ChatAction, onDone: () -> Unit, onOpenSocial: () -> Unit) {
    if (action.posts.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    val platform = platformName(action.platform)
    val count = action.posts.size
    Surface(
        shape = RoundedCornerShape(JwTokens.cardRadius),
        color = MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(JwTokens.hairline, JwTheme.colors.cardBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                "$count $platform post${if (count == 1) "" else "s"} ready",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
            Text(
                action.posts.joinToString(" · ") { it.title },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (action.done) {
                    Text("✓ Signed off", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    TextButton(onClick = { open = !open }) { Text(if (open) "Hide" else "View posts") }
                } else {
                    Button(onClick = { open = !open }) { Text(if (open) "Hide posts" else "View posts") }
                    TextButton(onClick = onDone) { Text("Sign off") }
                }
            }
        }
    }
    if (open) {
        action.posts.forEachIndexed { index, post ->
            SocialCard(post = post, label = "$platform post ${index + 1} of $count", onOpenSocial = onOpenSocial)
        }
    }
}

private fun platformName(platform: String?): String =
    when (platform?.lowercase()) {
        null, "" -> "social"
        "instagram" -> "Instagram"
        "facebook" -> "Facebook"
        "google", "google_business" -> "Google Business"
        "tiktok" -> "TikTok"
        "nextdoor" -> "Nextdoor"
        else -> (platform ?: "social").replaceFirstChar { it.uppercase() }
    }

@Composable
private fun SocialCard(post: SocialPost, label: String? = null, onOpenSocial: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch { shareWithPhoto(context, uri, post.fullText()) }
    }
    Surface(
        shape = RoundedCornerShape(JwTokens.cardRadius),
        color = MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(JwTokens.hairline, JwTheme.colors.cardBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (label != null) {
                Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(post.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            if (post.photoIdea.isNotBlank()) {
                Text("📷 ${post.photoIdea}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(post.caption, style = MaterialTheme.typography.bodyMedium)
            if (post.hashtags.isNotEmpty()) {
                var tagsOpen by remember { mutableStateOf(false) }
                TextButton(
                    onClick = { tagsOpen = !tagsOpen },
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
                ) {
                    Text(
                        if (tagsOpen) post.hashtags.joinToString(" ") else "${post.hashtags.size} hashtags (tap to show)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = {
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }) { Text("Add photo & share") }
                TextButton(onClick = { copyText(context, post.fullText()) }) { Text("Copy") }
                TextButton(onClick = onOpenSocial) { Text("Edit") }
            }
        }
    }
}

/** The message being answered, collapsed to a few lines until tapped. */
@Composable
private fun OriginalMessage(label: String, text: String) {
    var expanded by remember { mutableStateOf(false) }
    Surface(
        shape = RoundedCornerShape(JwTokens.smallRadius),
        color = MaterialTheme.colorScheme.surfaceVariant,
        onClick = { expanded = !expanded },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
            Text(
                text,
                style = MaterialTheme.typography.bodySmall,
                maxLines = if (expanded) Int.MAX_VALUE else 4,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            if (!expanded && text.length > 200) {
                Text("Tap to read it all", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
private fun SortEmailsButton(label: String, done: Boolean, onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var working by remember { mutableStateOf(false) }
    Button(
        enabled = !done && !working,
        onClick = {
            working = true
            scope.launch {
                uk.co.jwgardenservices.crm.voice.Mailbox.sortAll()
                    .onSuccess {
                        toast(context, it)
                        onDone()
                    }
                    .onFailure { toast(context, it.friendly("Couldn't sort")) }
                working = false
            }
        },
    ) {
        if (working) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
        }
        Text(if (done) "Sorted" else label)
    }
}

@Composable
private fun EmailReplyCard(action: ChatAction, onDone: () -> Unit, onOpen: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var body by remember(action.emailId) { mutableStateOf(action.body.orEmpty()) }
    var link by remember(action.emailId) { mutableStateOf<String?>(null) }
    var changed by remember(action.emailId) { mutableStateOf<String?>(null) }
    val drafted = action.body.orEmpty()
    Surface(
        shape = RoundedCornerShape(JwTokens.cardRadius),
        color = MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(JwTokens.hairline, JwTheme.colors.cardBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Reply to ${action.name ?: "email"}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                if (action.done) {
                    Icon(Icons.Outlined.CheckCircle, "Saved", tint = JwTheme.colors.positive, modifier = Modifier.size(18.dp))
                }
            }
            action.subject?.let { Text(it, style = MaterialTheme.typography.labelMedium) }
            action.original?.takeIf { it.isNotBlank() }?.let { OriginalMessage(label = "Their email", text = it) }
            OutlinedTextField(
                value = body,
                onValueChange = { body = it },
                minLines = 3,
                maxLines = 10,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(
                    enabled = body.isNotBlank(),
                    onClick = {
                        val id = action.emailId ?: return@Button
                        scope.launch {
                            uk.co.jwgardenservices.crm.voice.Mailbox.saveDraft(id, body)
                                .onSuccess {
                                    link = it
                                    onDone()
                                    toast(context, "Saved in Drafts — send it from Outlook")
                                    if (body.trim() != drafted.trim()) changed = body
                                }
                                .onFailure { toast(context, it.friendly("Couldn't save the draft")) }
                        }
                    },
                ) { Text("Save to Drafts") }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { copyText(context, body) }) { Text("Copy") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                link?.let { url ->
                    TextButton(onClick = {
                        launchIntent(context, Intent(Intent.ACTION_VIEW, Uri.parse(url)), "No browser found")
                    }) { Text("Open the draft") }
                }
                TextButton(onClick = { onOpen("inbox") }) { Text("Open Inbox") }
            }
            changed?.let { sent ->
                LearnOffer(kind = "email_reply", original = drafted, edited = sent, onClose = { changed = null })
            }
        }
    }
}

/**
 * After the owner changed a draft before sending it. Two separate choices:
 * first whether the team may look at the change (names and contact details
 * are removed on the server first), then whether to keep what it found as a
 * team note. Nothing leaves the phone, and nothing is saved, without a tap.
 */
@Composable
private fun LearnOffer(kind: String, original: String, edited: String, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember(edited) { mutableStateOf(false) }
    var rule by remember(edited) { mutableStateOf<String?>(null) }
    var nothing by remember(edited) { mutableStateOf(false) }
    Surface(
        shape = RoundedCornerShape(JwTokens.cardRadius),
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val found = rule
            when {
                found != null -> {
                    Text("Remember for next time?", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    Text(found, style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            enabled = !busy,
                            onClick = {
                                busy = true
                                scope.launch {
                                    TeamStore.saveNote(found)
                                        .onSuccess {
                                            toast(context, "Noted for the whole team")
                                            onClose()
                                        }
                                        .onFailure {
                                            busy = false
                                            toast(context, it.friendly("Couldn't save the note"))
                                        }
                                }
                            },
                        ) { Text("Save as team note") }
                        TextButton(onClick = onClose) { Text("No thanks") }
                    }
                }
                nothing -> {
                    Text("Nothing there to remember for next time.", style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = onClose) { Text("OK") }
                }
                else -> {
                    Text("You changed this draft", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    Text(
                        "The team can compare your version with theirs to find a preference to remember. " +
                            "Customer names and contact details are taken out first.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            enabled = !busy,
                            onClick = {
                                busy = true
                                scope.launch {
                                    val result = TeamStore.learn(kind, original, edited)
                                    busy = false
                                    if (result != null) rule = result else nothing = true
                                }
                            },
                        ) { Text(if (busy) "Looking…" else "Learn from my changes") }
                        TextButton(onClick = onClose) { Text("No thanks") }
                    }
                }
            }
        }
    }
}

/** "Log 2.5h at Smiths": saved like a visit typed in by hand, closing that day's job. */
@Composable
private fun LogWorkCard(action: ChatAction, viewModel: CrmViewModel, onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val client = state.clients.firstOrNull { it.id == action.clientId }
    val hours = action.hours ?: 0.0
    val day = action.day ?: java.time.LocalDate.now().toString()
    var description by remember(action.clientId, action.day) { mutableStateOf(action.description.orEmpty()) }
    var saving by remember { mutableStateOf(false) }
    val amount = when {
        client == null -> 0.0
        client.billingMode == "hourly" -> uk.co.jwgardenservices.crm.domain.round2(client.hourlyRate * hours)
        client.fixedPrice > 0 -> client.fixedPrice
        else -> uk.co.jwgardenservices.crm.domain.round2(client.hourlyRate * hours)
    }
    val job = state.jobs.firstOrNull { job ->
        job.clientId == action.clientId && job.status == "scheduled" && job.visitId == null &&
            runCatching {
                java.time.Instant.parse(job.startsAt).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()
            }.getOrNull() == day
    }
    Surface(
        shape = RoundedCornerShape(JwTokens.cardRadius),
        color = MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(JwTokens.hairline, JwTheme.colors.cardBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Log ${uk.co.jwgardenservices.crm.domain.hoursLabel(hours)} at ${action.name ?: "client"}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                if (action.done) {
                    Icon(Icons.Outlined.CheckCircle, "Logged", tint = JwTheme.colors.positive, modifier = Modifier.size(18.dp))
                }
            }
            Text(
                buildString {
                    append(day)
                    if (client != null) append(" · ${uk.co.jwgardenservices.crm.domain.money(amount)}")
                    if (job != null) append(" · closes the job booked that day")
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = description,
                onValueChange = { description = it },
                label = { Text("What was done") },
                minLines = 2,
                modifier = Modifier.fillMaxWidth(),
            )
            if (client == null) {
                Text(
                    "That client isn't on this phone yet — pull to refresh, then try again.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Button(
                enabled = !action.done && !saving && client != null && hours > 0,
                onClick = {
                    val c = client ?: return@Button
                    saving = true
                    scope.launch {
                        runCatching {
                            viewModel.saveVisit(
                                uk.co.jwgardenservices.crm.data.model.VisitDraft(
                                    clientId = c.id,
                                    visitDate = day,
                                    hours = hours,
                                    materialsCost = 0.0,
                                    description = description.trim().ifEmpty { null },
                                    amount = amount,
                                    completesJobId = job?.id,
                                ),
                            )
                        }.onSuccess {
                            onDone()
                            toast(context, "Logged")
                        }.onFailure { toast(context, it.friendly("Couldn't log it")) }
                        saving = false
                    }
                },
            ) { Text(if (action.done) "Logged" else if (saving) "Saving…" else "Log it") }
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
    return launchIntent(context, Intent.createChooser(intent, "Send"), "No email app found")
}

private fun launchIntent(context: Context, intent: Intent, missing: String): Boolean = try {
    context.startActivity(intent)
    true
} catch (error: ActivityNotFoundException) {
    toast(context, missing)
    false
}

private fun copyText(context: Context, text: String) {
    context.getSystemService(android.content.ClipboardManager::class.java)
        ?.setPrimaryClip(ClipData.newPlainText("Secretary", text))
    toast(context, "Copied")
}

private fun toast(context: Context, message: String) {
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}

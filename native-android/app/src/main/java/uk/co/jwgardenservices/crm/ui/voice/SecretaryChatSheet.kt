package uk.co.jwgardenservices.crm.ui.voice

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
import uk.co.jwgardenservices.crm.voice.ChatMessage
import uk.co.jwgardenservices.crm.voice.MissedCalls
import uk.co.jwgardenservices.crm.voice.SecretaryChat
import uk.co.jwgardenservices.crm.voice.SecretaryStore
import uk.co.jwgardenservices.crm.voice.SocialPost

private val SUGGESTIONS = listOf(
    "What needs doing today?",
    "Any new enquiries?",
    "Who should I chase?",
    "Any missed calls?",
    "Write an Instagram post",
    "Who owes me money?",
)

/**
 * The small round chat button that floats bottom-left on every owner screen
 * (bottom-right belongs to each screen's own add button). The badge counts
 * new website enquiries.
 */
@Composable
fun SecretaryChatBubble(
    badge: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier) {
        Surface(
            onClick = onClick,
            shape = CircleShape,
            color = JwTheme.colors.forest,
            contentColor = Color.White,
            shadowElevation = 6.dp,
            modifier = Modifier
                .padding(top = 4.dp, end = 4.dp)
                .size(52.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.ChatBubbleOutline, contentDescription = "Chat with Secretary")
            }
        }
        if (badge > 0) {
            Badge(modifier = Modifier.align(Alignment.TopEnd)) {
                Text(if (badge > 9) "9+" else badge.toString())
            }
        }
    }
}

/**
 * The chat window. Type or dictate; Secretary answers from the business's own
 * data and puts anything it drafts in a card with the buttons to send it.
 * Using a card files it everywhere else too: an enquiry is marked contacted,
 * a quote counts as nudged, a missed call as dealt with.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SecretaryChatSheet(
    viewModel: CrmViewModel,
    onOpen: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val messages by SecretaryChat.messages.collectAsStateWithLifecycle()
    val busy by SecretaryChat.busy.collectAsStateWithLifecycle()
    var input by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val businessName = state.settings?.businessName

    LaunchedEffect(Unit) { SecretaryStore.load() }
    LaunchedEffect(messages.size, busy) {
        val count = messages.size + if (busy) 1 else 0
        if (count > 0) listState.animateScrollToItem(count - 1)
    }

    fun send(text: String) {
        if (text.isBlank() || busy) return
        input = ""
        scope.launch { SecretaryChat.send(context, text, businessName) }
    }

    val dictation = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val heard = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (!heard.isNullOrBlank()) send(heard)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.background,
        shape = RoundedCornerShape(topStart = JwTokens.sheetRadius, topEnd = JwTokens.sheetRadius),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.92f)
                .imePadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = JwTokens.screenPadding, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Secretary",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { onOpen("talk") }) {
                    Icon(Icons.Outlined.GraphicEq, contentDescription = "Talk to Secretary instead")
                }
                if (messages.isNotEmpty()) {
                    IconButton(onClick = { SecretaryChat.clear() }) {
                        Icon(Icons.Outlined.Delete, contentDescription = "Clear chat")
                    }
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Outlined.Close, contentDescription = "Close")
                }
            }

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = JwTokens.screenPadding, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (messages.isEmpty()) {
                    item {
                        Text(
                            "Ask about enquiries, quotes, money owed, today's round or missed calls, " +
                                "or ask me to write a reply or a post. I draft; you send.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                itemsIndexed(messages, key = { index, m -> "${m.at}-$index" }) { _, message ->
                    MessageBlock(
                        message = message,
                        viewModel = viewModel,
                        onOpen = onOpen,
                    )
                }
                if (busy) {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Text("Secretary is looking…", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }

            if (messages.isEmpty() || messages.lastOrNull()?.fromUser == false) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = JwTokens.screenPadding),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SUGGESTIONS.forEach { suggestion ->
                        AssistChip(onClick = { send(suggestion) }, label = { Text(suggestion) }, enabled = !busy)
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = JwTokens.screenPadding, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it.take(1_000) },
                    placeholder = { Text("Message Secretary") },
                    maxLines = 4,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = {
                        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-GB")
                            putExtra(RecognizerIntent.EXTRA_PROMPT, "Ask Secretary")
                        }
                        try {
                            dictation.launch(intent)
                        } catch (error: ActivityNotFoundException) {
                            toast(context, "Voice typing isn't available on this phone")
                        }
                    },
                    enabled = !busy,
                ) {
                    Icon(Icons.Outlined.Mic, contentDescription = "Speak a message")
                }
                IconButton(onClick = { send(input) }, enabled = input.isNotBlank() && !busy) {
                    Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = "Send")
                }
            }
        }
    }
}

@Composable
private fun MessageBlock(
    message: ChatMessage,
    viewModel: CrmViewModel,
    onOpen: (String) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (message.content.isNotBlank()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = if (message.fromUser) Arrangement.End else Arrangement.Start,
            ) {
                Surface(
                    shape = RoundedCornerShape(JwTokens.cardRadius),
                    color = if (message.fromUser) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
                    contentColor = if (message.fromUser) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.widthIn(max = 320.dp),
                ) {
                    Text(
                        message.content,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                    )
                }
            }
        }
        message.actions.forEachIndexed { index, action ->
            ActionCard(
                action = action,
                viewModel = viewModel,
                onDone = { SecretaryChat.markDone(message, index) },
                onOpen = onOpen,
            )
        }
    }
}

@Composable
private fun ActionCard(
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
            action.posts.forEach { post -> SocialCard(post = post, onOpenSocial = { onOpen("social") }) }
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

    fun afterSend() {
        onDone()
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
        }
    }
}

@Composable
private fun SocialCard(post: SocialPost, onOpenSocial: () -> Unit) {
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
            Text(post.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(post.caption, style = MaterialTheme.typography.bodyMedium)
            if (post.hashtags.isNotEmpty()) {
                Text(post.hashtags.joinToString(" "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
            if (post.photoIdea.isNotBlank()) {
                Text("📷 ${post.photoIdea}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                    .onFailure { toast(context, it.message ?: "Couldn't sort") }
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
                                }
                                .onFailure { toast(context, it.message ?: "Couldn't save the draft") }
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

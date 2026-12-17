package uk.co.jwgardenservices.crm.ui.voice

import uk.co.jwgardenservices.crm.ui.common.friendly
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Badge
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import uk.co.jwgardenservices.crm.domain.parseTimestamp
import uk.co.jwgardenservices.crm.ui.CrmViewModel
import uk.co.jwgardenservices.crm.ui.theme.JwTheme
import uk.co.jwgardenservices.crm.ui.theme.JwTokens
import uk.co.jwgardenservices.crm.voice.ChatAction
import uk.co.jwgardenservices.crm.voice.Helper
import uk.co.jwgardenservices.crm.voice.TeamMessage
import uk.co.jwgardenservices.crm.voice.TeamNav
import uk.co.jwgardenservices.crm.voice.TeamStore
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Where the team can send the owner: a helper's thread ("team:ivy"), a
 * helper's desk ("inbox", "chase", "social"), the voice call ("talk"), or an
 * app screen ("quotes", "invoices", "schedule", "clients", "enquiries",
 * "visits"). Provided by the main scaffold.
 */
fun interface SecretaryLinks {
    fun open(screen: String)
}

val LocalSecretaryLinks = staticCompositionLocalOf { SecretaryLinks { } }

/**
 * The Team tab: a thread per helper, like a messaging app. Each helper looks
 * after one area and posts when they've done something or need a decision;
 * every thread can do anything, because they share one brain. A helper's
 * desk (Ivy's inbox, Rowan's chase list, Fern's posts) is one tap from their
 * thread, and Sage's thread has the voice call.
 */
@Composable
fun TeamScreen(viewModel: CrmViewModel, onOpenSettings: (() -> Unit)? = null) {
    var helperId by rememberSaveable { mutableStateOf<String?>(null) }
    var desk by rememberSaveable { mutableStateOf(false) }
    var calling by rememberSaveable { mutableStateOf(false) }
    var openKey by rememberSaveable { mutableStateOf<String?>(null) }
    var replyOnOpen by rememberSaveable { mutableStateOf(false) }
    var notesOpen by rememberSaveable { mutableStateOf(false) }
    var activityOpen by rememberSaveable { mutableStateOf(false) }
    val requested by TeamNav.requested.collectAsStateWithLifecycle()

    LaunchedEffect(requested) {
        requested?.let { target ->
            helperId = target.helper.id
            desk = target.desk
            calling = target.call
            openKey = target.openKey
            replyOnOpen = target.reply
            notesOpen = false
            activityOpen = false
            TeamNav.requested.value = null
        }
    }

    val helper = helperId?.let { Helper.of(it) }
    when {
        helper == null && activityOpen -> {
            BackHandler { activityOpen = false }
            AssistantActivityScreen(onBack = { activityOpen = false })
        }
        helper == null && notesOpen -> {
            BackHandler { notesOpen = false }
            TeamNotesScreen(onBack = { notesOpen = false })
        }
        // One place to ask: the team chat, where whoever fits answers. Each
        // helper's own thread and desk is a chip above it.
        helper == null || helper == Helper.Room -> ThreadScreen(
            helper = Helper.Room,
            viewModel = viewModel,
            onBack = null,
            onDesk = {},
            onCall = {},
            onNotes = { notesOpen = true },
            onActivity = { activityOpen = true },
            onOpenHelper = { helperId = it.id },
            strip = { HelperStrip(onOpen = { helperId = it.id }) },
        )
        calling -> {
            BackHandler { calling = false }
            Column(Modifier.fillMaxSize()) {
                SubHeader(title = "Call Sage", onBack = { calling = false })
                Box(Modifier.weight(1f)) { AssistantScreen(onOpenSettings = onOpenSettings) }
            }
        }
        desk -> {
            BackHandler {
                desk = false
                openKey = null
            }
            Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                SubHeader(title = deskTitle(helper), onBack = {
                    desk = false
                    openKey = null
                })
                val padded = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = JwTokens.screenPadding)
                when (helper) {
                    Helper.Ivy -> SecretaryInbox(
                        viewModel = viewModel,
                        modifier = padded,
                        openFirst = openKey,
                        replyOnOpen = replyOnOpen,
                    )
                    Helper.Rowan -> SecretaryChase(viewModel = viewModel, modifier = padded)
                    Helper.Fern -> SecretarySocial(modifier = padded)
                    else -> Unit
                }
            }
        }
        else -> {
            BackHandler { helperId = null }
            ThreadScreen(
                helper = helper,
                viewModel = viewModel,
                onBack = { helperId = null },
                onDesk = { desk = true },
                onCall = { calling = true },
            )
        }
    }
}

private fun deskTitle(helper: Helper): String = when (helper) {
    Helper.Ivy -> "Ivy's inbox"
    Helper.Rowan -> "Rowan's chase list"
    Helper.Fern -> "Fern's posts"
    else -> helper.title
}

@Composable
private fun SubHeader(title: String, onBack: () -> Unit, trailing: @Composable () -> Unit = {}) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(end = 8.dp),
    ) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back") }
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        trailing()
    }
}

@Composable
private fun Avatar(helper: Helper, size: Int = 44) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(size.dp)
            .clip(CircleShape)
            .background(
                if (helper == Helper.Room || helper == Helper.Assistant) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    JwTheme.colors.forest
                },
            ),
    ) {
        Text(
            when (helper) {
                Helper.Room -> "All"
                Helper.Assistant -> "AI"
                else -> helper.title.take(1)
            },
            color = if (helper == Helper.Room || helper == Helper.Assistant) {
                MaterialTheme.colorScheme.onPrimaryContainer
            } else {
                Color.White
            },
            style = if (size >= 40) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
        )
    }
}

/**
 * The helpers as chips over the team chat: tap one for its own thread (and its
 * inbox, chase list or posts). Opening the tab also asks them for news, as the
 * old thread list did.
 */
@Composable
private fun HelperStrip(onOpen: (Helper) -> Unit) {
    val context = LocalContext.current
    val threads by TeamStore.threads.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) {
        TeamStore.loadThreads()
        TeamStore.check(context)
        TeamStore.loadThreads()
        TeamStore.loadWaiting()
    }
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = JwTokens.screenPadding, vertical = 8.dp),
    ) {
        Text(
            "Chat with:",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Helper.team.filter { it != Helper.Room }.forEach { helper ->
            val unread = threads.firstOrNull { it.helper == helper.id }?.unread ?: 0
            Surface(
                onClick = { onOpen(helper) },
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.surface,
                border = androidx.compose.foundation.BorderStroke(JwTokens.hairline, JwTheme.colors.cardBorder),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .padding(horizontal = 12.dp, vertical = 7.dp)
                        .semantics(mergeDescendants = true) {
                            contentDescription = "${helper.title}, ${helper.role}" +
                                if (unread > 0) ", $unread new" else ""
                        },
                ) {
                    Text(
                        helper.title,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (unread > 0) FontWeight.Bold else FontWeight.Normal,
                    )
                    if (unread > 0) {
                        Spacer(Modifier.width(6.dp))
                        Box(
                            Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.error),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ThreadScreen(
    helper: Helper,
    viewModel: CrmViewModel,
    onBack: (() -> Unit)?,
    onDesk: () -> Unit,
    onCall: () -> Unit,
    onNotes: (() -> Unit)? = null,
    onActivity: (() -> Unit)? = null,
    onOpenHelper: ((Helper) -> Unit)? = null,
    strip: (@Composable () -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val links = LocalSecretaryLinks.current
    val all by TeamStore.messages.collectAsStateWithLifecycle()
    val busySet by TeamStore.busy.collectAsStateWithLifecycle()
    val messages = all[helper.id].orEmpty()
    val busy = helper.id in busySet
    var input by rememberSaveable(helper.id) { mutableStateOf("") }
    var loading by remember(helper.id) { mutableStateOf(messages.isEmpty()) }
    val listState = rememberLazyListState()

    LaunchedEffect(helper.id) {
        TeamStore.loadThread(helper).onFailure {
            Toast.makeText(context, it.friendly("Couldn't load the thread"), Toast.LENGTH_SHORT).show()
        }
        loading = false
        TeamStore.markRead(helper)
    }
    val rows = remember(messages) { chatRows(messages) }
    LaunchedEffect(rows.size, busy) {
        // The empty/loading line is one item before the messages when shown.
        val count = rows.size + (if (busy) 1 else 0) + (if (messages.isEmpty()) 1 else 0)
        if (count > 0) listState.animateScrollToItem(count - 1)
    }

    fun send(text: String) {
        if (text.isBlank() || busy) return
        input = ""
        scope.launch {
            TeamStore.send(context, helper, text)
            TeamStore.markRead(helper)
        }
    }

    val dictation = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val heard = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (!heard.isNullOrBlank()) send(heard)
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .imePadding(),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(end = 8.dp, top = 4.dp, bottom = 4.dp),
        ) {
            if (onBack != null) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back to the team") }
            } else {
                Spacer(Modifier.width(JwTokens.screenPadding))
            }
            Avatar(helper, size = 36)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (helper == Helper.Room) "Team" else helper.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    helper.about,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            when (helper) {
                Helper.Ivy -> OutlinedButton(onClick = onDesk) { Text("Inbox") }
                Helper.Rowan -> OutlinedButton(onClick = onDesk) { Text("Chase list") }
                Helper.Fern -> OutlinedButton(onClick = onDesk) { Text("Posts") }
                Helper.Basil -> OutlinedButton(onClick = { links.open("invoices") }) { Text("Invoices") }
                Helper.Sage -> IconButton(onClick = onCall) { Icon(Icons.Outlined.Call, contentDescription = "Call Sage") }
                Helper.Room, Helper.Assistant -> Unit
            }
            if (onNotes != null || onActivity != null) {
                var menu by remember { mutableStateOf(false) }
                Box {
                    IconButton(onClick = { menu = true }) {
                        Icon(Icons.Outlined.MoreVert, contentDescription = "More")
                    }
                    androidx.compose.material3.DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        onNotes?.let { open ->
                            androidx.compose.material3.DropdownMenuItem(
                                text = { Text("Team notes") },
                                leadingIcon = { Icon(Icons.Outlined.EditNote, contentDescription = null) },
                                onClick = { menu = false; open() },
                            )
                        }
                        onActivity?.let { open ->
                            androidx.compose.material3.DropdownMenuItem(
                                text = { Text("What Telegram did") },
                                leadingIcon = { Icon(Icons.Outlined.History, contentDescription = null) },
                                onClick = { menu = false; open() },
                            )
                        }
                    }
                }
            }
        }
        strip?.invoke()
        HorizontalDivider()

        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = JwTokens.screenPadding, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (loading && messages.isEmpty()) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("Loading…", style = MaterialTheme.typography.bodySmall)
                    }
                }
            } else if (messages.isEmpty()) {
                item {
                    Text(
                        if (helper == Helper.Room) {
                            "Ask the team anything. Whoever looks after it will answer."
                        } else {
                            "${helper.title} looks after ${helper.about.replaceFirstChar { it.lowercase() }} " +
                                "They'll post here when something needs you, and you can ask them anything."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(rows, key = { it.key }) { row ->
                when (row) {
                    is ChatRow.Day -> DayDivider(row.label)
                    is ChatRow.Item -> MessageBlock(
                        message = row.message,
                        inRoom = helper == Helper.Room,
                        onOpenHelper = onOpenHelper,
                        viewModel = viewModel,
                        onDone = { index -> scope.launch { TeamStore.markDone(row.message, index) } },
                        onOpen = { links.open(it) },
                        first = row.first,
                    )
                }
            }
            if (busy) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "${if (helper == Helper.Room) "The team is" else "${helper.title} is"} on it…",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }

        if (messages.lastOrNull()?.fromOwner != true && !busy) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = JwTokens.screenPadding),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                helper.suggestions.forEach { suggestion ->
                    AssistChip(
                        onClick = {
                            if (suggestion.endsWith("…")) input = suggestion.removeSuffix("…") else send(suggestion)
                        },
                        label = { Text(suggestion) },
                    )
                }
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = JwTokens.screenPadding, vertical = 8.dp),
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it.take(1_000) },
                placeholder = { Text("Message ${if (helper == Helper.Room) "the team" else helper.title}") },
                maxLines = 4,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                enabled = !busy,
                onClick = {
                    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-GB")
                        putExtra(RecognizerIntent.EXTRA_PROMPT, "Message ${helper.title}")
                    }
                    try {
                        dictation.launch(intent)
                    } catch (error: ActivityNotFoundException) {
                        Toast.makeText(context, "Voice typing isn't available on this phone", Toast.LENGTH_SHORT).show()
                    }
                },
            ) { Icon(Icons.Outlined.Mic, contentDescription = "Speak a message") }
            IconButton(onClick = { send(input) }, enabled = input.isNotBlank() && !busy) {
                Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = "Send")
            }
        }
    }
}

@Composable
private fun MessageBlock(
    message: TeamMessage,
    inRoom: Boolean,
    onOpenHelper: ((Helper) -> Unit)? = null,
    viewModel: CrmViewModel,
    onDone: (Int) -> Unit,
    onOpen: (String) -> Unit,
    first: Boolean = true,
) {
    val fromOwner = message.fromOwner
    val speaker = message.speakerHelper
    // Like any messaging app: theirs on the left with a face, yours on the right.
    // A run of messages from the same person shows the face and name once.
    val indent = if (fromOwner) 0.dp else AVATAR + 8.dp
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = if (first) 10.dp else 0.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (message.content.isNotBlank()) {
            val opensChat = !fromOwner && inRoom && onOpenHelper != null &&
                speaker != Helper.Room && speaker != Helper.Assistant
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = if (fromOwner) Arrangement.End else Arrangement.Start,
                verticalAlignment = Alignment.Top,
            ) {
                if (!fromOwner) {
                    if (first) Avatar(speaker, size = AVATAR.value.toInt()) else Spacer(Modifier.width(AVATAR))
                    Spacer(Modifier.width(8.dp))
                }
                Surface(
                    onClick = { if (opensChat) onOpenHelper?.invoke(speaker) },
                    enabled = opensChat,
                    shape = bubbleShape(fromOwner, first),
                    color = when {
                        fromOwner -> MaterialTheme.colorScheme.primaryContainer
                        message.urgent -> MaterialTheme.colorScheme.errorContainer
                        else -> MaterialTheme.colorScheme.surface
                    },
                    border = if (fromOwner) null else androidx.compose.foundation.BorderStroke(JwTokens.hairline, JwTheme.colors.cardBorder),
                    modifier = Modifier.widthIn(max = 300.dp),
                ) {
                    Column(
                        Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (!fromOwner && first && speaker != Helper.Room) {
                            Text(
                                if (speaker == Helper.Assistant) speaker.title else "${speaker.title} · ${speaker.role}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        // Older room posts end "It's in my thread."; the tap says that now.
                        val body = if (inRoom) message.content.removeSuffix(" It's in my thread.") else message.content
                        Text(withBold(body), style = MaterialTheme.typography.bodyLarge)
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
                            if (opensChat) {
                                Text(
                                    "Open ${speaker.title}'s chat ›",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Spacer(Modifier.width(12.dp))
                            }
                            Spacer(Modifier.weight(1f, fill = false))
                            Text(
                                clockTime(message.createdAt),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
        // Emails and enquiries as compact cards; likely sales pitches folded into one.
        val pitches = message.actions.withIndex().filter { (_, a) -> a.type == "email" && a.category == "spam" }
        Column(
            modifier = Modifier.fillMaxWidth().padding(start = indent),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            message.actions.forEachIndexed { index, action ->
                when {
                    action.type == "email" && action.category == "spam" -> Unit
                    action.type == "email" || action.type == "enquiry" -> MessageCard(action = action, onOpen = onOpen)
                    else -> ActionCard(action = action, viewModel = viewModel, onDone = { onDone(index) }, onOpen = onOpen)
                }
            }
            if (pitches.isNotEmpty()) {
                PitchGroup(actions = pitches.map { it.value }, onOpen = onOpen)
            }
        }
    }
}

/**
 * The Today screen's "waiting on you": the team's unread messages, newest
 * first, each opening its thread.
 */
@Composable
fun TeamWaitingCard(modifier: Modifier = Modifier) {
    val links = LocalSecretaryLinks.current
    val waiting by TeamStore.waiting.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { TeamStore.loadWaiting() }
    if (waiting.isEmpty()) return
    Surface(
        shape = RoundedCornerShape(JwTokens.cardRadius),
        color = MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(JwTokens.hairline, JwTheme.colors.cardBorder),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(vertical = 8.dp)) {
            Text(
                "Waiting on you",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
            )
            waiting.take(4).forEach { message ->
                val helper = message.speakerHelper
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { links.open("team:${message.helper}") }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Avatar(helper, size = 30)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "${helper.title}: ${message.content.replace('\n', ' ')}",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = if (message.urgent) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            if (waiting.size > 4) {
                Text(
                    "+${waiting.size - 4} more in Team",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clickable { links.open("team") }
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                )
            }
        }
    }
}

private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.UK)
private val DAY_HEADING = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.UK)
private val AVATAR = 32.dp

/** A line in a chat: a day heading, or a message (first = starts a run from that person). */
private sealed interface ChatRow {
    val key: String

    data class Day(val label: String) : ChatRow {
        override val key get() = "day-$label"
    }

    data class Item(val message: TeamMessage, val first: Boolean) : ChatRow {
        override val key get() = message.id
    }
}

/**
 * Day headings between days, and runs: messages from the same person within
 * ten minutes show their face and name once.
 */
private fun chatRows(messages: List<TeamMessage>): List<ChatRow> {
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    val out = mutableListOf<ChatRow>()
    var lastDay: LocalDate? = null
    var prev: TeamMessage? = null
    var prevAt: java.time.Instant? = null
    for (m in messages) {
        val at = parseTimestamp(m.createdAt)
        val day = at?.atZone(zone)?.toLocalDate()
        val newDay = day != null && day != lastDay
        if (newDay && day != null) {
            out += ChatRow.Day(
                when (day) {
                    today -> "Today"
                    today.minusDays(1) -> "Yesterday"
                    else -> day.format(DAY_HEADING)
                },
            )
            lastDay = day
        }
        val p = prev
        val sameRun = p != null && !newDay && p.fromOwner == m.fromOwner &&
            (m.fromOwner || p.speakerHelper == m.speakerHelper) &&
            at != null && prevAt != null && java.time.Duration.between(prevAt, at).toMinutes() < 10
        out += ChatRow.Item(m, first = !sameRun)
        prev = m
        prevAt = at
    }
    return out
}

private fun clockTime(iso: String): String =
    parseTimestamp(iso)?.atZone(ZoneId.systemDefault())?.format(TIME) ?: ""

/** Rounded, with a tighter corner on the speaker's side, like a chat bubble. */
private fun bubbleShape(fromOwner: Boolean, first: Boolean): RoundedCornerShape {
    val big = 18.dp
    val small = 6.dp
    return if (fromOwner) {
        RoundedCornerShape(topStart = big, topEnd = if (first) small else big, bottomEnd = big, bottomStart = big)
    } else {
        RoundedCornerShape(topStart = if (first) small else big, topEnd = big, bottomEnd = big, bottomStart = big)
    }
}

@Composable
private fun DayDivider(label: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 2.dp),
    ) {
        HorizontalDivider(Modifier.weight(1f), color = MaterialTheme.colorScheme.outlineVariant)
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .padding(horizontal = 10.dp)
                .semantics { heading() },
        )
        HorizontalDivider(Modifier.weight(1f), color = MaterialTheme.colorScheme.outlineVariant)
    }
}
private val DAY = DateTimeFormatter.ofPattern("d MMM", Locale.UK)

private fun shortTime(iso: String): String {
    val at = parseTimestamp(iso) ?: return ""
    val local = at.atZone(ZoneId.systemDefault())
    return if (local.toLocalDate() == LocalDate.now()) local.format(TIME) else local.format(DAY)
}

/** **bold** in a helper's message shown as bold, never as asterisks. */
private fun withBold(text: String): androidx.compose.ui.text.AnnotatedString =
    androidx.compose.ui.text.buildAnnotatedString {
        val parts = text.split("**")
        parts.forEachIndexed { index, part ->
            if (index % 2 == 1 && index < parts.size - 1) {
                pushStyle(androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.Bold))
                append(part)
                pop()
            } else {
                if (index % 2 == 1) append("**")
                append(part)
            }
        }
    }

private val MAIL_TAGS = mapOf(
    "enquiry" to "New enquiry",
    "customer" to "Client",
    "supplier" to "Supplier",
    "invoice" to "Invoice or receipt",
    "admin" to "Admin",
    "newsletter" to "Newsletter",
    "spam" to "Likely sales pitch",
)

/** One email or enquiry: who, what, a line of what they said, Read and Draft reply. */
@Composable
private fun MessageCard(action: ChatAction, onOpen: (String) -> Unit) {
    val isMail = action.type == "email"
    val id = if (isMail) action.emailId else action.enquiryId
    val target = if (isMail) "mail:$id" else "enquiry:$id"
    Surface(
        shape = RoundedCornerShape(JwTokens.cardRadius),
        color = MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(JwTokens.hairline, JwTheme.colors.cardBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    action.name ?: "Someone",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                action.received?.let {
                    Text(shortTime(it), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            val subject = if (isMail) action.subject else "Website enquiry"
            subject?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            action.preview?.takeIf { it.isNotBlank() }?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val tags = listOfNotNull(
                if (action.urgency == "high") "Urgent" else null,
                if (isMail) MAIL_TAGS[action.category] else "Website",
            )
            if (tags.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 2.dp)) {
                    tags.forEach { tag ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (tag == "Urgent") MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
                        ) {
                            Text(
                                tag,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (tag == "Urgent") MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                            )
                        }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                OutlinedButton(onClick = { onOpen(target) }, modifier = Modifier.weight(1f)) { Text("Read") }
                androidx.compose.material3.Button(onClick = { onOpen("$target:reply") }, modifier = Modifier.weight(1f)) {
                    Text("Draft reply")
                }
            }
        }
    }
}

/** Likely sales pitches, folded into one card with one button to clear them. */
@Composable
private fun PitchGroup(actions: List<ChatAction>, onOpen: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var moved by remember { mutableStateOf(false) }
    Surface(
        shape = RoundedCornerShape(JwTokens.cardRadius),
        color = MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(JwTokens.hairline, JwTheme.colors.cardBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                "Probably sales pitches (${actions.size})",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
            actions.forEach { action ->
                Text(
                    "${action.name ?: "Someone"} · ${action.subject ?: ""}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (open) Modifier.clickable { onOpen("mail:${action.emailId}") } else Modifier,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { open = !open }, modifier = Modifier.weight(1f)) {
                    Text(if (open) "Tap one to read" else "Show")
                }
                OutlinedButton(
                    enabled = !moved,
                    onClick = {
                        scope.launch {
                            var failed = 0
                            actions.forEach { a ->
                                a.emailId?.let { id -> if (uk.co.jwgardenservices.crm.voice.Mailbox.move(id, "spam").isFailure) failed++ }
                            }
                            moved = failed == 0
                            Toast.makeText(
                                context,
                                if (failed == 0) "Moved to Junk" else "$failed couldn't be moved",
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    },
                    modifier = Modifier.weight(1f),
                ) { Text(if (moved) "In Junk" else "Move to Junk") }
            }
        }
    }
}

/**
 * The floating Assistant: a small round button on every screen but the Team
 * tab, for general questions as well as the business.
 */
@Composable
fun AssistantBubble(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = JwTheme.colors.forest,
        contentColor = Color.White,
        shadowElevation = 6.dp,
        modifier = modifier.size(52.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                androidx.compose.material.icons.Icons.Outlined.AutoAwesome,
                contentDescription = "Ask the Assistant",
            )
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun AssistantSheet(viewModel: CrmViewModel, onDismiss: () -> Unit) {
    val sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)
    androidx.compose.material3.ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.background,
        shape = RoundedCornerShape(topStart = JwTokens.sheetRadius, topEnd = JwTokens.sheetRadius),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.92f),
        ) {
            ThreadScreen(
                helper = Helper.Assistant,
                viewModel = viewModel,
                onBack = onDismiss,
                onDesk = {},
                onCall = {},
            )
        }
    }
}


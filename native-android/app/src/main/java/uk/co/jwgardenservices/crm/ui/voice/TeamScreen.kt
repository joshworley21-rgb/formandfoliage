package uk.co.jwgardenservices.crm.ui.voice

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
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Refresh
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
    val requested by TeamNav.requested.collectAsStateWithLifecycle()

    LaunchedEffect(requested) {
        requested?.let { target ->
            helperId = target.helper.id
            desk = target.desk
            calling = target.call
            TeamNav.requested.value = null
        }
    }

    val helper = helperId?.let { Helper.of(it) }
    when {
        helper == null -> ThreadList(onOpen = { helperId = it.id })
        calling -> {
            BackHandler { calling = false }
            Column(Modifier.fillMaxSize()) {
                SubHeader(title = "Call Sage", onBack = { calling = false })
                Box(Modifier.weight(1f)) { AssistantScreen(onOpenSettings = onOpenSettings) }
            }
        }
        desk -> {
            BackHandler { desk = false }
            Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                SubHeader(title = deskTitle(helper), onBack = { desk = false })
                val padded = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = JwTokens.screenPadding)
                when (helper) {
                    Helper.Ivy -> SecretaryInbox(viewModel = viewModel, modifier = padded)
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
            .background(if (helper == Helper.Room) MaterialTheme.colorScheme.primaryContainer else JwTheme.colors.forest),
    ) {
        Text(
            if (helper == Helper.Room) "All" else helper.title.take(1),
            color = if (helper == Helper.Room) MaterialTheme.colorScheme.onPrimaryContainer else Color.White,
            style = if (size >= 40) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun ThreadList(onOpen: (Helper) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val threads by TeamStore.threads.collectAsStateWithLifecycle()
    var checking by remember { mutableStateOf(false) }

    fun refresh() {
        checking = true
        scope.launch {
            TeamStore.loadThreads()
            TeamStore.check(context)
            TeamStore.loadThreads()
            TeamStore.loadWaiting()
            checking = false
        }
    }
    LaunchedEffect(Unit) { refresh() }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = JwTokens.screenPadding, end = 8.dp, top = 12.dp, bottom = 4.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text("Team", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    "They message you when something needs you. Nothing is sent without your tap.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (checking) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            } else {
                IconButton(onClick = { refresh() }) { Icon(Icons.Outlined.Refresh, contentDescription = "Check for news") }
            }
        }
        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
            items(Helper.entries, key = { it.id }) { helper ->
                val summary = threads.firstOrNull { it.helper == helper.id }
                ThreadRow(helper = helper, last = summary?.last, unread = summary?.unread ?: 0, onClick = { onOpen(helper) })
                HorizontalDivider(modifier = Modifier.padding(start = 76.dp))
            }
        }
    }
}

@Composable
private fun ThreadRow(helper: Helper, last: TeamMessage?, unread: Int, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = JwTokens.screenPadding, vertical = 12.dp),
    ) {
        Avatar(helper)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (helper == Helper.Room) helper.title else "${helper.title} · ${helper.role}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (unread > 0) FontWeight.Bold else FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                last?.let {
                    Text(
                        shortTime(it.createdAt),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    last?.let { (if (it.fromOwner) "You: " else "") + it.content.replace('\n', ' ') } ?: helper.about,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (unread > 0) {
                    Spacer(Modifier.width(8.dp))
                    Badge { Text(if (unread > 9) "9+" else unread.toString()) }
                }
            }
        }
    }
}

@Composable
private fun ThreadScreen(
    helper: Helper,
    viewModel: CrmViewModel,
    onBack: () -> Unit,
    onDesk: () -> Unit,
    onCall: () -> Unit,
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
            Toast.makeText(context, it.message ?: "Couldn't load the thread", Toast.LENGTH_SHORT).show()
        }
        loading = false
        TeamStore.markRead(helper)
    }
    LaunchedEffect(messages.size, busy) {
        val count = messages.size + if (busy) 1 else 0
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
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "All threads") }
            Avatar(helper, size = 36)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(helper.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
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
                Helper.Room -> Unit
            }
        }
        HorizontalDivider()

        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = JwTokens.screenPadding, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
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
            items(messages, key = { it.id }) { message ->
                MessageBlock(
                    message = message,
                    inRoom = helper == Helper.Room,
                    viewModel = viewModel,
                    onDone = { index -> scope.launch { TeamStore.markDone(message, index) } },
                    onOpen = { links.open(it) },
                )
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
    viewModel: CrmViewModel,
    onDone: (Int) -> Unit,
    onOpen: (String) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (message.content.isNotBlank()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = if (message.fromOwner) Arrangement.End else Arrangement.Start,
            ) {
                Surface(
                    shape = RoundedCornerShape(JwTokens.cardRadius),
                    color = when {
                        message.fromOwner -> MaterialTheme.colorScheme.primaryContainer
                        message.urgent -> MaterialTheme.colorScheme.errorContainer
                        else -> MaterialTheme.colorScheme.surfaceVariant
                    },
                    modifier = Modifier.widthIn(max = 330.dp),
                ) {
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 9.dp)) {
                        if (!message.fromOwner && inRoom && message.speakerHelper != Helper.Room) {
                            Text(
                                message.speakerHelper.title,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Text(message.content, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            shortTime(message.createdAt),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.align(Alignment.End),
                        )
                    }
                }
            }
        }
        message.actions.forEachIndexed { index, action ->
            ActionCard(action = action, viewModel = viewModel, onDone = { onDone(index) }, onOpen = onOpen)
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
private val DAY = DateTimeFormatter.ofPattern("d MMM", Locale.UK)

private fun shortTime(iso: String): String {
    val at = parseTimestamp(iso) ?: return ""
    val local = at.atZone(ZoneId.systemDefault())
    return if (local.toLocalDate() == LocalDate.now()) local.format(TIME) else local.format(DAY)
}

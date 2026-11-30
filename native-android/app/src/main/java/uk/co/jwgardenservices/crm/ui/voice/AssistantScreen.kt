package uk.co.jwgardenservices.crm.ui.voice

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Undo
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import android.widget.Toast
import uk.co.jwgardenservices.crm.ui.common.glass
import uk.co.jwgardenservices.crm.ui.theme.JwTokens
import uk.co.jwgardenservices.crm.ui.theme.JwTheme
import uk.co.jwgardenservices.crm.voice.AssistantService
import uk.co.jwgardenservices.crm.voice.AssistantTurn
import uk.co.jwgardenservices.crm.voice.CallLedger
import uk.co.jwgardenservices.crm.voice.ChatHints
import uk.co.jwgardenservices.crm.voice.SherpaSpeechService

/**
 * The Assistant tab, styled as a phone call.
 *
 * Opening the tab binds to [AssistantService] but does not dial. The green
 * button starts the call: a ringback plays while the recogniser and voice
 * warm up, then the assistant answers and the timer starts. With warm models
 * a repeat call resumes instantly without the dial tone. While connected the
 * screen looks like a call sheet: glowing orb, name, timer, speaking bars,
 * status pill and the rolling transcript above the Mute / Speaker / End
 * controls. The service keeps the loaded models when the screen leaves, so
 * the next call is quick.
 */
@Composable
fun AssistantScreen(onOpenSettings: (() -> Unit)? = null) {
    val context = LocalContext.current
    var service by remember { mutableStateOf<AssistantService?>(null) }
    var state by remember { mutableStateOf(SherpaSpeechService.UiState()) }
    var speaking by remember { mutableStateOf(false) }
    var thinking by remember { mutableStateOf(false) }
    var thinkingStatus by remember { mutableStateOf("Thinking…") }
    val scope = rememberCoroutineScope()
    var callActive by remember { mutableStateOf(false) }
    var dialling by remember { mutableStateOf(false) }
    var muted by remember { mutableStateOf(false) }
    var speakerOn by remember { mutableStateOf(false) }
    var connectedAt by remember { mutableLongStateOf(0L) }
    var turns by remember { mutableStateOf<List<AssistantTurn>>(emptyList()) }
    var granted by remember { mutableStateOf(micGranted(context)) }
    var draft by remember { mutableStateOf("") }
    var speakReplies by remember { mutableStateOf(false) }
    // Live connection state, from the system's own network callbacks (no polling).
    var online by remember { mutableStateOf(true) }
    DisposableEffect(Unit) {
        val manager = context.getSystemService(android.net.ConnectivityManager::class.java)
        online = uk.co.jwgardenservices.crm.data.offline.InvoiceSendWorker.online(context)
        val callback = object : android.net.ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: android.net.Network, caps: android.net.NetworkCapabilities) {
                online = caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            }
            override fun onLost(network: android.net.Network) {
                online = false
            }
        }
        runCatching { manager?.registerDefaultNetworkCallback(callback) }
        onDispose { runCatching { manager?.unregisterNetworkCallback(callback) } }
    }
    LaunchedEffect(service, speakReplies) { service?.setChatSpeak(speakReplies) }

    val permission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { result ->
        granted = result
        if (result) startCall(context)
    }

    DisposableEffect(Unit) {
        val intent = Intent(context, AssistantService::class.java)
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                val bound = (binder as? AssistantService.LocalBinder)?.service() ?: return
                service = bound
                if (bound.callActive.value) bound.ensureListening()
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                service = null
                callActive = false
            }
        }
        // Binding keeps the screen in touch with the service without opening
        // the microphone. The call only begins when the green button is
        // pressed, so opening the tab is silent and does not dial out.
        context.bindService(intent, connection, Context.BIND_AUTO_CREATE)

        onDispose {
            // Unbind, but leave the service running: the model stays loaded
            // for the next visit. The microphone closes while we are away.
            service?.pauseListening()
            // Free the big chat model shortly after leaving, unless we're back.
            service?.scheduleChatRelease()
            service = null
            runCatching { context.unbindService(connection) }
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, service) {
        val bound = service
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                // A connected call keeps the microphone and CPU alive with the
                // screen off. Only leaving the Secretary screen unbinds/pauses.
                Lifecycle.Event.ON_START -> if (bound?.callActive?.value == true) bound.ensureListening()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(service) {
        val bound = service ?: return@LaunchedEffect
        launch { bound.speechState.collect { state = it } }
        launch { bound.speaking.collect { speaking = it } }
        launch { bound.thinking.collect { thinking = it } }
        launch { bound.thinkingStatus.collect { thinkingStatus = it } }
        launch { bound.callActive.collect { callActive = it } }
        launch { bound.dialling.collect { dialling = it } }
        launch { bound.muted.collect { muted = it } }
        launch { bound.speakerOn.collect { speakerOn = it } }
        launch { bound.connectedAt.collect { connectedAt = it } }
        launch { bound.turns.collect { turns = it } }
    }
    // The ledger is process-wide, so the card outlives the service.
    val ledger by CallLedger.actions.collectAsStateWithLifecycle()

    val connected = callActive && !dialling &&
        state.phase == SherpaSpeechService.Phase.Listening && !speaking
    val status = when {
        !granted -> "Microphone permission needed"
        !callActive -> "Ready to call"
        dialling -> "Dialling…"
        thinking -> thinkingStatus
        speaking -> "Speaking…"
        state.phase == SherpaSpeechService.Phase.Listening -> "Connected"
        state.phase == SherpaSpeechService.Phase.Error -> "Unavailable"
        state.phase == SherpaSpeechService.Phase.Ready -> "Reconnecting…"
        else -> "Dialling…"
    }
    val busy = speaking || thinking

    BoxWithConstraints(
        // The wash behind this page comes from the main scaffold, like every other page.
        modifier = Modifier.fillMaxSize(),
    ) {
        // Short screens (small phones, split screen) get a smaller orb and
        // tighter spacing so the controls and transcript always fit.
        val compact = maxHeight < 640.dp
        val orbSize = if (compact) 132.dp else 168.dp

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .padding(
                horizontal = if (compact) 16.dp else 24.dp,
                vertical = if (compact) 8.dp else 14.dp,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (callActive) {
            // In a call the whole sheet is the dashboard: status, one big
            // visualiser, the half-heard words, and the end button.
            CallScreen(
                dialling = dialling,
                connectedAt = connectedAt,
                speaking = busy,
                level = if (connected) state.level else 0f,
                partial = state.partial,
                muted = muted,
                speakerOn = speakerOn,
                onToggleMute = { service?.setMuted(!muted) },
                onToggleSpeaker = { service?.setSpeaker(!speakerOn) },
                onEnd = { service?.endCall() },
                compact = compact,
            )
            return@Column
        }
        // Chat first: type here, or tap the phone to talk. Both feed the same
        // assistant, so the conversation is one thread either way.
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Secretary",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onBackground,
                )
            }
            IconButton(onClick = { speakReplies = !speakReplies }) {
                Icon(
                    imageVector = if (speakReplies) {
                        Icons.AutoMirrored.Filled.VolumeUp
                    } else {
                        Icons.AutoMirrored.Filled.VolumeOff
                    },
                    contentDescription = if (speakReplies) "Replies are read aloud" else "Replies are silent",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (turns.isNotEmpty()) {
                IconButton(onClick = { service?.clearTranscript() }) {
                    Icon(
                        imageVector = Icons.Outlined.Delete,
                        contentDescription = "Clear conversation",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (onOpenSettings != null) {
                IconButton(onClick = onOpenSettings) {
                    Icon(
                        imageVector = Icons.Outlined.Settings,
                        contentDescription = "Secretary settings",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Surface(
                shape = CircleShape,
                color = JwTheme.colors.callGreen,
                contentColor = JwTheme.colors.onCall,
                modifier = Modifier.size(44.dp),
            ) {
                IconButton(
                    onClick = {
                        if (granted) startCall(context) else permission.launch(Manifest.permission.RECORD_AUDIO)
                    },
                ) {
                    Icon(
                        Icons.Filled.Call,
                        contentDescription = "Call Secretary",
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        if (onOpenSettings != null) {
            SetupBanner(onOpen = onOpenSettings)
            Spacer(Modifier.height(8.dp))
        }

        // Where the Secretary is at a glance: on a call (and what it is doing), and
        // whether it can reach the internet or is answering from the phone alone.
        SecretaryStatus(callActive = callActive, muted = muted, speaking = speaking, thinking = thinking, online = online)
        Spacer(Modifier.height(6.dp))

        Transcript(
            turns = turns,
            partial = "",
            listening = false,
            thinkingText = if (thinking) thinkingStatus else null,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        )

        if (!callActive && ledger.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            PostCallSummary(
                entries = ledger,
                onUndo = { entry ->
                    scope.launch {
                        val reply = CallLedger.undo(entry.id)
                        if (reply != null) {
                            Toast.makeText(context, reply, Toast.LENGTH_SHORT).show()
                        }
                    }
                },
                onDismiss = { CallLedger.clear() },
            )
        }

        val quickReplies = ChatHints.quickReplies(turns.lastOrNull()?.takeIf { !it.fromUser }?.text)
        if (quickReplies.isNotEmpty() && !thinking) {
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                quickReplies.forEach { reply ->
                    OutlinedButton(onClick = { service?.sendText(reply) }) { Text(reply) }
                }
            }
        }

        // Ideas for what to ask, when nothing else is offered: whole questions are sent,
        // ones that need a detail fill the box for you to finish.
        if (quickReplies.isEmpty() && !thinking && draft.isBlank() && service != null) {
            Spacer(Modifier.height(8.dp))
            androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(ChatHints.suggestions(java.time.LocalTime.now().hour)) { suggestion ->
                    androidx.compose.material3.AssistChip(
                        onClick = {
                            if (suggestion.endsWith("…")) {
                                draft = suggestion.removeSuffix("…") + " "
                            } else {
                                service?.sendText(suggestion)
                            }
                        },
                        label = { Text(suggestion) },
                    )
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        val send = {
            val typed = draft.trim()
            if (typed.isNotEmpty() && service != null) {
                service?.sendText(typed)
                draft = ""
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .glass(RoundedCornerShape(28.dp), strength = 0.78f)
                .padding(start = 6.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextField(
                value = draft,
                onValueChange = {
                    // Load the clever model once typing starts, not every time the page
                    // is glanced at: typing a question covers most of the load.
                    if (draft.isEmpty() && it.isNotEmpty()) service?.warmChat()
                    draft = it
                },
                placeholder = { Text("Message Secretary…") },
                maxLines = 4,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    disabledContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    disabledIndicatorColor = Color.Transparent,
                ),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { send() }),
                modifier = Modifier.weight(1f),
            )
            val canSend = draft.isNotBlank() && service != null
            Surface(
                shape = CircleShape,
                color = if (canSend) JwTheme.colors.forest else Color.Transparent,
                contentColor = if (canSend) JwTheme.colors.brass else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(42.dp),
            ) {
                IconButton(onClick = { send() }, enabled = canSend) {
                    Icon(
                        Icons.AutoMirrored.Filled.Send,
                        contentDescription = "Send",
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }

        Spacer(Modifier.height(6.dp))
    }
    }
}

/** Glowing orb at the centre of the call sheet. */
@Composable
private fun CallOrb(
    active: Boolean,
    speaking: Boolean,
    loading: Boolean,
    size: Dp,
) {
    val halo = rememberInfiniteTransition(label = "halo")
    val glow by halo.animateFloat(
        initialValue = 0.25f,
        targetValue = if (active) 0.65f else 0.25f,
        animationSpec = infiniteRepeatable(tween(1600), RepeatMode.Reverse),
        label = "glow",
    )
    val pulse by halo.animateFloat(
        initialValue = 0.94f,
        targetValue = if (speaking) 1.06f else 1f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "pulse",
    )

    Box(
        modifier = Modifier.size(size),
        contentAlignment = Alignment.Center,
    ) {
        // Soft halo behind the orb, breathing only while the call is live.
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(if (active) JwTheme.colors.callBar else MaterialTheme.colorScheme.surfaceVariant)
                .alpha(if (active) glow * 0.35f else 0.06f),
        )
        Box(
            modifier = Modifier
                .size(size * 0.7f * pulse)
                .clip(CircleShape)
                .background(
                    when {
                        !active -> MaterialTheme.colorScheme.surface
                        speaking -> MaterialTheme.colorScheme.primaryContainer
                        else -> JwTheme.colors.callGreen
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (loading) {
                Text(
                    text = "✆",
                    color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.displaySmall,
                )
            } else {
                Icon(
                    imageVector = Icons.Filled.Mic,
                    contentDescription = null,
                    tint = if (active) JwTheme.colors.onCall else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(size * 0.28f),
                )
            }
        }
    }
}

/** Ticking call timer, shown once the line is connected. */
@Composable
private fun CallTimer(startedAt: Long, running: Boolean) {
    var now by remember(startedAt) { mutableLongStateOf(startedAt) }
    LaunchedEffect(startedAt, running) {
        if (!running) return@LaunchedEffect
        while (true) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }
    val elapsed = if (running && startedAt > 0) ((now - startedAt) / 1_000).coerceAtLeast(0) else 0
    val minutes = elapsed / 60
    val seconds = elapsed % 60
    Text(
        text = "%02d:%02d".format(minutes, seconds),
        style = MaterialTheme.typography.titleLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** The row of light bars under the name, alive while the call is. */
@Composable
private fun SpeakingBars(active: Boolean, speaking: Boolean, level: Float) {
    val transition = rememberInfiniteTransition(label = "bars")
    val wave by transition.animateFloat(
        initialValue = 0.25f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(520), RepeatMode.Reverse),
        label = "wave",
    )
    val heights = List(9) { index ->
        val stagger = ((index % 3) + 1) / 3f
        when {
            !active -> 6.dp
            speaking || level > 0.05f -> (12 + 26 * wave * stagger + 22 * level).dp
            else -> 8.dp
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
        heights.forEach { height ->
            Box(
                modifier = Modifier
                    .width(6.dp)
                    .height(height)
                    .clip(CircleShape)
                    .background(if (active) JwTheme.colors.callBar else MaterialTheme.colorScheme.surfaceVariant),
            )
        }
    }
}

@Composable
private fun Transcript(
    turns: List<AssistantTurn>,
    partial: String,
    listening: Boolean,
    modifier: Modifier = Modifier,
    thinkingText: String? = null,
) {
    Box(
        modifier = modifier.glass(RoundedCornerShape(JwTokens.sheetRadius), strength = 0.46f),
    ) {
        val listState = rememberLazyListState()
        val itemCount = turns.size + (if (partial.isNotBlank()) 1 else 0) + (if (thinkingText != null) 1 else 0)
        val viewport = listState.layoutInfo.viewportSize.height

        // Follow the conversation to its newest line: a reply replacing the
        // "thinking" line keeps the count the same, a long reply grows, and
        // the keyboard shrinks the space, so all of them count. Scrolled to
        // the very end of the last item, not just its top.
        LaunchedEffect(itemCount, turns.lastOrNull()?.text, thinkingText, partial, viewport) {
            if (itemCount > 0) listState.animateScrollToItem(itemCount - 1, Int.MAX_VALUE / 2)
        }

        if (itemCount == 0) {
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text(
                    text = if (listening) {
                        "Say “what’s next”, “who owes me” or “log two hours for Smiths”."
                    } else {
                        "Ask “what’s next”, “who owes me” or “log two hours for Smiths”. " +
                            "Everything stays on this phone."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 12.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(turns) { turn ->
                    Bubble(text = turn.text, fromUser = turn.fromUser)
                }
                if (partial.isNotBlank()) {
                    item {
                        Bubble(text = partial, fromUser = true, pending = true)
                    }
                }
                if (thinkingText != null) {
                    item {
                        Bubble(text = thinkingText, fromUser = false, pending = true)
                    }
                }
            }
        }
    }
}

/**
 * Everything the last call changed, one row per action, each with its own
 * undo — the two-second check on the drive before trusting the paperwork.
 */
@Composable
private fun PostCallSummary(
    entries: List<CallLedger.Entry>,
    onUndo: (CallLedger.Entry) -> Unit,
    onDismiss: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(JwTokens.controlRadius),
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(start = 14.dp, end = 4.dp, top = 2.dp, bottom = 2.dp)) {
            // One line of header with Dismiss on it, then a row per change:
            // compact, so the conversation keeps the space.
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (entries.size == 1) "Changed just now" else "Changed just now (${entries.size})",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onDismiss, contentPadding = PaddingValues(horizontal = 10.dp)) {
                    Text("Dismiss", style = MaterialTheme.typography.bodySmall)
                }
            }
            val shown = entries.takeLast(2)
            shown.forEach { entry ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Undo,
                        contentDescription = null,
                        modifier = Modifier
                            .size(14.dp)
                            .alpha(if (entry.undo != null) 1f else 0.25f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = entry.label,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (entry.undo != null) {
                        TextButton(
                            onClick = { onUndo(entry) },
                            contentPadding = PaddingValues(horizontal = 8.dp),
                        ) { Text("Undo") }
                    }
                }
            }
            if (entries.size > shown.size) {
                Text(
                    text = "…and ${entries.size - shown.size} earlier",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 22.dp, bottom = 6.dp),
                )
            }
        }
    }
}

@Composable
private fun Bubble(text: String, fromUser: Boolean, pending: Boolean = false) {
    val container = if (fromUser) {
        JwTheme.colors.forest
    } else {
        MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)
    }
    // A streaming partial is a rumour, not a fact: dimmed grey and italic
    // until the turn finalises, so live Nemotron feedback reads as provisional.
    val content = when {
        fromUser && pending -> JwTheme.colors.onForestMuted.copy(alpha = 0.7f)
        fromUser -> JwTheme.colors.onForestMuted
        pending -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> MaterialTheme.colorScheme.onSurface
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (fromUser) Arrangement.End else Arrangement.Start,
    ) {
        Surface(
            // A chat bubble: rounded, with the corner nearest its speaker squared off.
            shape = RoundedCornerShape(
                topStart = 20.dp,
                topEnd = 20.dp,
                bottomStart = if (fromUser) 20.dp else 6.dp,
                bottomEnd = if (fromUser) 6.dp else 20.dp,
            ),
            color = if (fromUser && pending) container.copy(alpha = 0.55f) else container,
            contentColor = content,
            modifier = Modifier.widthIn(max = 300.dp),
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                fontStyle = if (pending) FontStyle.Italic else FontStyle.Normal,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
            )
        }
    }
}

/** A round in-call control: Mute, Speaker or End. */
@Composable
private fun RoundControl(
    label: String,
    container: Color,
    content: Color,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Surface(
            shape = CircleShape,
            color = container,
            contentColor = content,
            modifier = Modifier.size(66.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                IconButton(onClick = onClick) { icon() }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun CallButton(
    label: String,
    container: Color,
    content: Color,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Surface(
            shape = CircleShape,
            color = container,
            contentColor = content,
            modifier = Modifier.size(68.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                IconButton(onClick = onClick) { icon() }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Dial out: start the call on the green button, not when the tab opens. */
private fun startCall(context: Context) {
    ContextCompat.startForegroundService(
        context,
        Intent(context, AssistantService::class.java),
    )
}

private fun micGranted(context: Context): Boolean = ContextCompat.checkSelfPermission(
    context,
    Manifest.permission.RECORD_AUDIO,
) == PackageManager.PERMISSION_GRANTED


@Composable
private fun SecretaryStatus(callActive: Boolean, muted: Boolean, speaking: Boolean, thinking: Boolean, online: Boolean) {
    val (dot, text) = when {
        callActive && muted -> JwTheme.colors.attention to "On call · muted"
        callActive && speaking -> MaterialTheme.colorScheme.primary to "On call · speaking"
        callActive && thinking -> MaterialTheme.colorScheme.primary to "On call · thinking"
        callActive -> MaterialTheme.colorScheme.primary to "On call · listening"
        else -> MaterialTheme.colorScheme.outline to "Type below, or tap the phone to talk"
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp)) {
        Box(Modifier.size(8.dp).background(dot, CircleShape))
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!online) {
            Spacer(Modifier.width(10.dp))
            Text(
                "Offline: answers from the phone only",
                style = MaterialTheme.typography.labelMedium,
                color = JwTheme.colors.attention,
            )
        }
    }
}

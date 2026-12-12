package uk.co.jwgardenservices.crm.ui.voice

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.MutableStateFlow
import uk.co.jwgardenservices.crm.ui.CrmViewModel
import uk.co.jwgardenservices.crm.ui.common.SegmentedPillTabs
import uk.co.jwgardenservices.crm.ui.theme.JwTokens
import uk.co.jwgardenservices.crm.voice.MissedCalls
import uk.co.jwgardenservices.crm.voice.SecretaryStore

enum class SecretaryMode { Talk, Inbox, Chase, Social }

/**
 * Where Secretary can send the owner: a Secretary view ("talk", "inbox",
 * "chase", "social") or an app screen ("quotes", "invoices", "schedule",
 * "clients", "enquiries"). Provided by the main scaffold, used by the chat
 * cards, the Home and Business microphones, and the links between views.
 */
fun interface SecretaryLinks {
    fun open(screen: String)
}

val LocalSecretaryLinks = staticCompositionLocalOf { SecretaryLinks { } }

/** A view asked for from elsewhere (the chat, a microphone), picked up on arrival. */
object SecretaryNav {
    val requested = MutableStateFlow<SecretaryMode?>(null)

    fun modeFor(screen: String): SecretaryMode? = when (screen) {
        "talk" -> SecretaryMode.Talk
        "inbox" -> SecretaryMode.Inbox
        "chase" -> SecretaryMode.Chase
        "social" -> SecretaryMode.Social
        else -> null
    }
}

/**
 * The Secretary tab: the assistant (type or talk), the inbox where new enquiries are
 * sorted and replies drafted, the chase list (quiet quotes and missed calls),
 * and the social desk that writes posts from recent jobs. The call sheet only
 * binds the voice service while Talk is showing, so other views free the mic.
 */
@Composable
fun SecretaryScreen(
    viewModel: CrmViewModel,
    initialMode: SecretaryMode = SecretaryMode.Talk,
    onOpenSettings: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val followups by SecretaryStore.quoteFollowups.collectAsStateWithLifecycle()
    val handledCalls by SecretaryStore.missedCalls.collectAsStateWithLifecycle()
    var mode by rememberSaveable(initialMode) { mutableStateOf(initialMode) }
    val requested by SecretaryNav.requested.collectAsStateWithLifecycle()
    LaunchedEffect(requested) {
        requested?.let {
            mode = it
            SecretaryNav.requested.value = null
        }
    }
    var callsSeen by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) { SecretaryStore.load() }
    LaunchedEffect(mode) { callsSeen++ }

    val newCount = state.enquiries.count { it.status == "new" }
    val chaseCount = remember(state.quotes, followups, handledCalls, callsSeen) {
        quotesToChase(state.quotes, followups).size +
            callsToChase(MissedCalls.recent(context), handledCalls).size
    }
    val contentModifier = Modifier
        .fillMaxSize()
        .padding(
            start = JwTokens.screenPadding,
            end = JwTokens.screenPadding,
            top = JwTokens.sectionGap,
        )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        SegmentedPillTabs(
            options = SecretaryMode.entries,
            selected = mode,
            onSelect = { mode = it },
            label = {
                when (it) {
                    SecretaryMode.Talk -> "Chat"
                    SecretaryMode.Inbox -> if (newCount > 0) "Inbox $newCount" else "Inbox"
                    SecretaryMode.Chase -> if (chaseCount > 0) "Chase $chaseCount" else "Chase"
                    SecretaryMode.Social -> "Social"
                }
            },
            modifier = Modifier.padding(
                start = JwTokens.screenPadding,
                end = JwTokens.screenPadding,
                top = JwTokens.sectionGap,
            ),
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            when (mode) {
                SecretaryMode.Talk -> AssistantScreen(onOpenSettings = onOpenSettings)
                SecretaryMode.Inbox -> SecretaryInbox(viewModel = viewModel, modifier = contentModifier)
                SecretaryMode.Chase -> SecretaryChase(viewModel = viewModel, modifier = contentModifier)
                SecretaryMode.Social -> SecretarySocial(modifier = contentModifier)
            }
        }
    }
}

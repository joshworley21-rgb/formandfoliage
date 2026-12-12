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
import uk.co.jwgardenservices.crm.ui.CrmViewModel
import uk.co.jwgardenservices.crm.ui.common.SegmentedPillTabs
import uk.co.jwgardenservices.crm.ui.theme.JwTokens
import uk.co.jwgardenservices.crm.voice.MissedCalls
import uk.co.jwgardenservices.crm.voice.SecretaryStore

enum class SecretaryMode { Talk, Inbox, Chase, Social }

/**
 * Opens the Secretary pop-up from anywhere in the app (the floating button,
 * the Home and Business microphones). Provided by the main scaffold.
 */
val LocalOpenSecretary = staticCompositionLocalOf<(SecretaryMode) -> Unit> { {} }

/**
 * Secretary: talk to the voice assistant, the inbox where new enquiries are
 * sorted and replies drafted, the chase list (quiet quotes and missed calls),
 * and the social desk that writes posts from recent jobs. The call sheet only
 * binds the voice service while Talk is showing, so other views free the mic.
 */
@Composable
fun SecretaryScreen(
    viewModel: CrmViewModel,
    initialMode: SecretaryMode = SecretaryMode.Talk,
) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val followups by SecretaryStore.quoteFollowups.collectAsStateWithLifecycle()
    val handledCalls by SecretaryStore.missedCalls.collectAsStateWithLifecycle()
    var mode by rememberSaveable(initialMode) { mutableStateOf(initialMode) }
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
                    SecretaryMode.Talk -> "Talk"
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
                SecretaryMode.Talk -> AssistantScreen()
                SecretaryMode.Inbox -> SecretaryInbox(viewModel = viewModel, modifier = contentModifier)
                SecretaryMode.Chase -> SecretaryChase(viewModel = viewModel, modifier = contentModifier)
                SecretaryMode.Social -> SecretarySocial(modifier = contentModifier)
            }
        }
    }
}

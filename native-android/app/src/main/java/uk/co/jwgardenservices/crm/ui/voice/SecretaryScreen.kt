package uk.co.jwgardenservices.crm.ui.voice

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import uk.co.jwgardenservices.crm.ui.CrmViewModel
import uk.co.jwgardenservices.crm.ui.common.SegmentedPillTabs
import uk.co.jwgardenservices.crm.ui.theme.JwTokens

private enum class SecretaryMode { Call, Inbox }

/**
 * Secretary, the assistant tab: the voice call, and the inbox where new
 * enquiries are sorted and replies drafted. The call sheet only binds the
 * voice service while Call is showing, so switching to Inbox frees the mic.
 */
@Composable
fun SecretaryScreen(viewModel: CrmViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var mode by rememberSaveable { mutableStateOf(SecretaryMode.Call) }
    val newCount = state.enquiries.count { it.status == "new" }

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
                    SecretaryMode.Call -> "Call"
                    SecretaryMode.Inbox -> if (newCount > 0) "Inbox ($newCount)" else "Inbox"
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
                SecretaryMode.Call -> AssistantScreen()
                SecretaryMode.Inbox -> SecretaryInbox(
                    viewModel = viewModel,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(
                            start = JwTokens.screenPadding,
                            end = JwTokens.screenPadding,
                            top = JwTokens.sectionGap,
                        ),
                )
            }
        }
    }
}

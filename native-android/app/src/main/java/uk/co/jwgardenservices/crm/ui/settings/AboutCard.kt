package uk.co.jwgardenservices.crm.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import uk.co.jwgardenservices.crm.BuildConfig
import uk.co.jwgardenservices.crm.data.update.AppUpdater
import uk.co.jwgardenservices.crm.ui.common.SectionCard
import uk.co.jwgardenservices.crm.ui.theme.JwTokens

/** Settings → This phone: which version is installed, and a check for a newer one. */
@Composable
fun AboutCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by AppUpdater.state.collectAsState()
    var checking by remember { mutableStateOf(false) }
    var checked by remember { mutableStateOf<Boolean?>(null) }

    SectionCard(
        title = "App version",
        subtitle = "Version ${BuildConfig.VERSION_NAME}",
        leadingIcon = Icons.Outlined.SystemUpdate,
    ) {
        Column(
            modifier = Modifier.padding(JwTokens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val status = when (val s = state) {
                is AppUpdater.State.Available -> "${s.release.tag} is ready to install."
                is AppUpdater.State.Downloading -> "Downloading ${s.release.tag}: ${(s.progress * 100).toInt()}%"
                is AppUpdater.State.NeedsPermission -> "Allow \"Install unknown apps\" for this app, then tap Install."
                is AppUpdater.State.Failed -> s.message
                AppUpdater.State.Idle -> when (checked) {
                    true -> "You're on the latest version."
                    false -> "Couldn't check just now. Try again when you have signal."
                    null -> null
                }
            }
            status?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium)
            }
            val release = when (val s = state) {
                is AppUpdater.State.Available -> s.release
                is AppUpdater.State.NeedsPermission -> s.release
                is AppUpdater.State.Failed -> s.release
                else -> null
            }
            if (release != null) {
                OutlinedButton(onClick = { scope.launch { AppUpdater.install(context, release) } }) {
                    Text("Install ${release.tag}")
                }
            } else if (state !is AppUpdater.State.Downloading) {
                OutlinedButton(
                    enabled = !checking,
                    onClick = {
                        scope.launch {
                            checking = true
                            checked = AppUpdater.check(context, force = true)
                            checking = false
                        }
                    },
                ) { Text(if (checking) "Checking…" else "Check for updates") }
            }
        }
    }
}

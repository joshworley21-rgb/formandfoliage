package uk.co.jwgardenservices.crm.ui.dashboard

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import uk.co.jwgardenservices.crm.data.update.AppUpdater
import uk.co.jwgardenservices.crm.ui.common.JwCard
import uk.co.jwgardenservices.crm.ui.common.PillButton
import uk.co.jwgardenservices.crm.ui.common.PillStyle

/** "Update available" at the top of Home, with one tap to download and install. Hidden otherwise. */
@Composable
fun UpdateCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by AppUpdater.state.collectAsState()
    LaunchedEffect(Unit) { AppUpdater.check(context) }

    val (title, detail, button) = when (val s = state) {
        AppUpdater.State.Idle -> return
        is AppUpdater.State.Available ->
            Triple("Update available: ${s.release.tag}", "Installs over this version and keeps your data.", "Install")
        is AppUpdater.State.Downloading ->
            Triple("Downloading ${s.release.tag}…", "${(s.progress * 100).toInt()}%", null)
        is AppUpdater.State.NeedsPermission ->
            Triple(
                "One more step for ${s.release.tag}",
                "Allow \"Install unknown apps\" for this app in the screen that opened, then tap Install.",
                "Install",
            )
        is AppUpdater.State.Failed -> Triple("Update ${s.release.tag} didn't download", s.message, "Try again")
    }
    val release = when (val s = state) {
        is AppUpdater.State.Available -> s.release
        is AppUpdater.State.Downloading -> s.release
        is AppUpdater.State.NeedsPermission -> s.release
        is AppUpdater.State.Failed -> s.release
        AppUpdater.State.Idle -> return
    }

    JwCard(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (button != null) {
                Spacer(Modifier.width(8.dp))
                PillButton(
                    label = button,
                    onClick = { scope.launch { AppUpdater.install(context, release) } },
                    style = PillStyle.Forest,
                )
            }
        }
        (state as? AppUpdater.State.Downloading)?.let { downloading ->
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(progress = { downloading.progress }, modifier = Modifier.fillMaxWidth())
        }
    }
}

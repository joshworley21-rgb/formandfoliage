package uk.co.jwgardenservices.crm.ui.settings

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import uk.co.jwgardenservices.crm.data.site.SiteWatch
import uk.co.jwgardenservices.crm.ui.common.SectionCard
import uk.co.jwgardenservices.crm.ui.common.SettingSwitchRow
import uk.co.jwgardenservices.crm.ui.theme.JwTokens

/** Settings: the optional time-on-site tracking, with the location permissions it needs. */
@Composable
fun SiteTrackingCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var enabled by remember { mutableStateOf(SiteWatch.isEnabled(context)) }
    // Bumped after each permission answer so the status lines re-read it.
    var checks by remember { mutableIntStateOf(0) }
    val foreground = remember(checks) { SiteWatch.hasForeground(context) }
    val background = remember(checks) { SiteWatch.hasBackground(context) }

    val askBackground = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        checks++
        scope.launch { SiteWatch.arm(context) }
    }
    val askForeground = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        checks++
        if (result.values.any { it }) {
            SiteWatch.setEnabled(context, true)
            enabled = true
            scope.launch { SiteWatch.arm(context) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !SiteWatch.hasBackground(context)) {
                askBackground.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            }
        }
    }

    SectionCard(
        title = "Time on site",
        subtitle = "Fill in your hours from when you arrive and leave.",
        leadingIcon = Icons.Outlined.Place,
    ) {
        Column(
            modifier = Modifier.padding(JwTokens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SettingSwitchRow(
                title = "Track time on site",
                description = "The phone notices arriving at and leaving each of today's jobs. At 5pm you confirm " +
                    "the day's visits in one tap. Times stay on this phone.",
                checked = enabled && foreground,
                onCheckedChange = { checked ->
                    if (!checked) {
                        SiteWatch.setEnabled(context, false)
                        enabled = false
                    } else if (!SiteWatch.hasForeground(context)) {
                        askForeground.launch(
                            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                        )
                    } else {
                        SiteWatch.setEnabled(context, true)
                        enabled = true
                        scope.launch { SiteWatch.arm(context) }
                    }
                },
            )
            if (enabled && foreground && !background) {
                Text(
                    "To work while the app is closed, choose \"Allow all the time\" for location.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = { askBackground.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) }) {
                    Text("Allow all the time")
                }
            }
        }
    }
}

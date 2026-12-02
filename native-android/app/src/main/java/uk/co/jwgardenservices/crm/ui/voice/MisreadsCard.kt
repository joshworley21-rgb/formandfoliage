package uk.co.jwgardenservices.crm.ui.voice

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import uk.co.jwgardenservices.crm.ui.common.SectionCard
import uk.co.jwgardenservices.crm.ui.common.ShareText
import uk.co.jwgardenservices.crm.ui.theme.JwTokens
import uk.co.jwgardenservices.crm.voice.MisreadLog

/**
 * Every "no, I meant…" from calls: what was heard, how it was taken, and what
 * was meant. Share the list so the misreads can be fixed one by one.
 */
@Composable
fun MisreadsCard() {
    val context = LocalContext.current
    var entries by remember { mutableStateOf(MisreadLog.read(context)) }
    SectionCard(
        title = "Misheard commands",
        subtitle = "Every time you said \"no, I meant…\" on a call.",
        leadingIcon = Icons.Outlined.RecordVoiceOver,
    ) {
        Column(
            modifier = Modifier.padding(JwTokens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (entries.isEmpty()) {
                Text(
                    "None yet. When the secretary gets one wrong, say \"no, I meant…\" and it's noted here.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                entries.takeLast(5).reversed().forEach { e ->
                    Column {
                        Text("“${e.heard}”", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Took it as ${e.understoodAs.replace('_', ' ')} · meant “${e.meant}”",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (entries.size > 5) {
                    Text(
                        "…and ${entries.size - 5} more in the shared list.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { ShareText.share(context, MisreadLog.asText(context), "Secretary misreads") }) {
                        Text("Share list")
                    }
                    TextButton(onClick = {
                        MisreadLog.clear(context)
                        entries = emptyList()
                    }) { Text("Clear") }
                }
            }
        }
    }
}

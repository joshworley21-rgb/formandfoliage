package uk.co.jwgardenservices.crm.ui.voice

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import uk.co.jwgardenservices.crm.voice.AssistantPreferences
import uk.co.jwgardenservices.crm.voice.KokoroEngine
import uk.co.jwgardenservices.crm.voice.VoiceLines
import java.util.Locale

/**
 * Hear the call voice before a real call: speed, a handful of real lines the
 * assistant says (built from the same phrase pools), and anything typed. Played
 * through the call's own clause-by-clause path, so it sounds like the call.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VoiceTestCard(speakerId: Int) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val savedSpeed by AssistantPreferences.speedFlow(context)
        .collectAsStateWithLifecycle(initialValue = AssistantPreferences.DEFAULT_SPEED)
    var speed by remember(savedSpeed) { mutableFloatStateOf(savedSpeed) }
    var playing by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var typed by remember { mutableStateOf("") }

    fun play(label: String, text: String) {
        if (text.isBlank()) return
        job?.cancel()
        KokoroEngine.get(context).stopPlayback()
        playing = label
        job = scope.launch {
            try {
                KokoroEngine.get(context).speakStreaming(text, speakerId, speed)
            } catch (_: Exception) {
                // The speech path logs its own errors.
            } finally {
                if (playing == label) playing = null
            }
        }
    }

    fun stop() {
        job?.cancel()
        KokoroEngine.get(context).stopPlayback()
        playing = null
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
        Text("Test the voice", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
        Text(
            "Hear real call lines with your voice and speed, the way a call says them.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Speed", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(end = 8.dp))
            Slider(
                value = speed,
                onValueChange = { speed = it },
                onValueChangeFinished = {
                    scope.launch { AssistantPreferences.setSpeed(context, speed) }
                    play("speed", "This is how quickly I'll talk on a call.")
                },
                valueRange = AssistantPreferences.MIN_SPEED..AssistantPreferences.MAX_SPEED,
                steps = 9,
                modifier = Modifier.weight(1f),
            )
            Text(
                String.format(Locale.UK, "%.2f×", speed),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(start = 8.dp),
            )
        }

        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            sampleLines().forEach { (label, line) ->
                AssistChip(
                    onClick = { if (playing == label) stop() else play(label, line()) },
                    label = { Text(label) },
                    leadingIcon = {
                        Icon(
                            if (playing == label) Icons.Outlined.GraphicEq else Icons.Outlined.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.padding(0.dp),
                        )
                    },
                    colors = AssistChipDefaults.assistChipColors(),
                )
            }
        }

        OutlinedTextField(
            value = typed,
            onValueChange = { typed = it.take(400) },
            label = { Text("Type anything to hear it") },
            placeholder = { Text("e.g. a client's name or a street") },
            modifier = Modifier.fillMaxWidth(),
            trailingIcon = {
                IconButton(
                    enabled = typed.isNotBlank(),
                    onClick = { if (playing == "typed") stop() else play("typed", typed) },
                ) {
                    Icon(
                        if (playing == "typed") Icons.Outlined.Stop else Icons.Outlined.PlayArrow,
                        contentDescription = "Say it",
                    )
                }
            },
        )
        Text(
            "Something said wrong? Add it under Pronunciations so it is said your way.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (playing != null) {
            TextButton(onClick = { stop() }) { Text("Stop") }
        }
    }
}

/** Real lines, fresh from the phrase pools each tap, so variety can be heard too. */
private fun sampleLines(): List<Pair<String, () -> String>> = listOf(
    "Greeting" to { VoiceLines.briefingGreeting("You've got Simon first at nine, and two more today.") },
    "Hi again" to { VoiceLines.pickupAgain() },
    "Thinking" to { VoiceLines.filler(VoiceLines.FillerTopic.Diary, 0) },
    "Logged" to { "Sorted — three hours at Mrs Jones's, £135. That's you done for today." },
    "Money" to { "This week you've taken £1,240 from eleven visits. Simon's still owing £87.50." },
    "Nudge" to { "Before you go — Mrs Jones' invoice for £240.00 is three weeks overdue. Want me to send a reminder?" },
    "Sign-off" to { VoiceLines.signOff() },
)

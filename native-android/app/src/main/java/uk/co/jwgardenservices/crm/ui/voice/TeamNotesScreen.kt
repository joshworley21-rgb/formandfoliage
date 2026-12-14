package uk.co.jwgardenservices.crm.ui.voice

import uk.co.jwgardenservices.crm.ui.common.friendly
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import uk.co.jwgardenservices.crm.ui.common.EmptyState
import uk.co.jwgardenservices.crm.ui.theme.JwTokens
import uk.co.jwgardenservices.crm.voice.Helper
import uk.co.jwgardenservices.crm.voice.TeamStore

/**
 * Team notes: short facts every helper reads before answering. Helpers save
 * them from chat ("noted for the team"); here the owner can see, add, correct
 * and delete them.
 */
@Composable
fun TeamNotesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var notes by remember { mutableStateOf<List<TeamStore.Note>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    var editingId by remember { mutableStateOf<String?>(null) }

    fun apply(result: Result<List<TeamStore.Note>>) {
        result
            .onSuccess { notes = it }
            .onFailure { error ->
                Toast.makeText(context, error.friendly("Couldn't reach the team."), Toast.LENGTH_SHORT).show()
            }
    }

    LaunchedEffect(Unit) {
        apply(TeamStore.loadNotes())
        loading = false
    }

    fun save() {
        val text = input.trim()
        if (text.isEmpty() || saving) return
        saving = true
        scope.launch {
            val result = TeamStore.saveNote(text, editingId)
            apply(result)
            if (result.isSuccess) {
                input = ""
                editingId = null
            }
            saving = false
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
            modifier = Modifier.fillMaxWidth().padding(end = 8.dp),
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
            }
            Text(
                "Team notes",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
        }
        Text(
            "Every helper reads these before answering. Tell any of them something to " +
                "remember, or add it here.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = JwTokens.screenPadding),
        )

        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                notes.isEmpty() -> EmptyState(
                    icon = Icons.Outlined.EditNote,
                    title = "No notes yet",
                    body = "Tell any helper something to remember, like \"the Smiths are away in January\", or add it below.",
                    modifier = Modifier.align(Alignment.Center).padding(JwTokens.screenPadding),
                )
                else -> LazyColumn(contentPadding = PaddingValues(vertical = 8.dp)) {
                    items(notes, key = { it.id }) { note ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = JwTokens.screenPadding, end = 4.dp, top = 6.dp, bottom = 6.dp),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(note.content, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    if (note.savedBy == "owner") "Added by you" else "Noted by ${Helper.of(note.savedBy).title}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(onClick = {
                                editingId = note.id
                                input = note.content
                            }) {
                                Icon(Icons.Outlined.Edit, contentDescription = "Edit note")
                            }
                            IconButton(onClick = {
                                scope.launch {
                                    apply(TeamStore.deleteNote(note.id))
                                    if (editingId == note.id) {
                                        editingId = null
                                        input = ""
                                    }
                                }
                            }) {
                                Icon(Icons.Outlined.Delete, contentDescription = "Delete note")
                            }
                        }
                        HorizontalDivider(modifier = Modifier.padding(start = JwTokens.screenPadding))
                    }
                }
            }
        }

        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().padding(JwTokens.screenPadding),
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it.take(300) },
                placeholder = { Text("Something every helper should know") },
                modifier = Modifier.fillMaxWidth(),
                maxLines = 4,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { save() }, enabled = input.isNotBlank() && !saving) {
                    if (saving) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Text(if (editingId == null) "Add note" else "Save change")
                    }
                }
                if (editingId != null) {
                    TextButton(onClick = {
                        editingId = null
                        input = ""
                    }) { Text("Cancel") }
                }
            }
        }
    }
}

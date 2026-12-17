package uk.co.jwgardenservices.crm.ui.voice

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.OffsetDateTime
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import uk.co.jwgardenservices.crm.ui.common.EmptyState
import uk.co.jwgardenservices.crm.ui.common.SectionLabel
import uk.co.jwgardenservices.crm.ui.common.friendly
import uk.co.jwgardenservices.crm.ui.theme.JwTokens
import uk.co.jwgardenservices.crm.voice.TeamStore

private val UK: ZoneId = ZoneId.of("Europe/London")
private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.UK)
private val DAY = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.UK)

/**
 * What the Telegram assistant changed in the CRM over the last week, by day.
 * Undo stays in Telegram (/done), where each change was made.
 */
@Composable
fun AssistantActivityScreen(onBack: () -> Unit) {
    var rows by remember { mutableStateOf<List<TeamStore.Activity>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        TeamStore.loadActivity()
            .onSuccess { rows = it }
            .onFailure { error = it.friendly("Couldn't load the activity") }
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(end = 8.dp)) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back") }
            Column(Modifier.weight(1f)) {
                Text("What the assistant did", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    "Changes made from Telegram in the last week. Undo them there with /done.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        val list = rows
        when {
            error != null && list == null -> Text(
                error.orEmpty(),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(JwTokens.screenPadding),
            )
            list == null -> Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(JwTokens.screenPadding),
            ) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text("Loading…", style = MaterialTheme.typography.bodySmall)
            }
            list.isEmpty() -> EmptyState(
                icon = Icons.Outlined.History,
                title = "Nothing yet",
                body = "When you log hours, book or move a job from Telegram, it shows here.",
                modifier = Modifier.padding(JwTokens.screenPadding),
            )
            else -> {
                val byDay = list.groupBy { at(it.createdAt)?.toLocalDate() }
                LazyColumn(
                    contentPadding = PaddingValues(JwTokens.screenPadding),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    byDay.forEach { (day, items) ->
                        item(key = "day-$day") {
                            SectionLabel(dayLabel(day), modifier = Modifier.padding(top = 8.dp))
                        }
                        items(items, key = { it.id }) { row ->
                            Row(verticalAlignment = Alignment.Top) {
                                Text(
                                    at(row.createdAt)?.format(TIME) ?: "",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.width(48.dp),
                                )
                                Text(row.content, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun at(iso: String) = runCatching { OffsetDateTime.parse(iso).atZoneSameInstant(UK) }.getOrNull()

private fun dayLabel(day: LocalDate?): String {
    if (day == null) return "Earlier"
    val today = LocalDate.now(UK)
    return when (day) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        else -> day.format(DAY)
    }
}

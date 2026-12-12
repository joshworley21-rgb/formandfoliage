package uk.co.jwgardenservices.crm.ui.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import uk.co.jwgardenservices.crm.data.model.Client
import uk.co.jwgardenservices.crm.data.model.ScheduledJob
import uk.co.jwgardenservices.crm.domain.formatTime
import uk.co.jwgardenservices.crm.domain.parseTimestamp
import uk.co.jwgardenservices.crm.ui.clients.shortAddress
import uk.co.jwgardenservices.crm.ui.common.ContactButtons
import uk.co.jwgardenservices.crm.ui.common.JwCard
import uk.co.jwgardenservices.crm.ui.common.SectionLabel
import java.time.Instant

/**
 * The working day at the top of Home: the next job in full, with call and
 * navigate to hand, then the rest of today on a line each. Hidden once
 * nothing is left today.
 */
@Composable
fun TodayCard(jobs: List<ScheduledJob>, clients: List<Client>, now: Instant = Instant.now(), onOpenSchedule: () -> Unit) {
    val byId = clients.associateBy { it.id }
    val remaining = jobs
        .filter { it.status == "scheduled" }
        .mapNotNull { job -> parseTimestamp(job.startsAt)?.let { job to it } }
        .filter { (job, starts) -> starts.plusSeconds(job.durationMinutes * 60L).isAfter(now) }
        .sortedBy { it.second }
    if (remaining.isEmpty()) return
    val (next, startsAt) = remaining.first()
    val client = byId[next.clientId]
    val started = !startsAt.isAfter(now)
    JwCard(modifier = Modifier.fillMaxWidth(), onClick = onOpenSchedule) {
        SectionLabel(if (started) "Now" else "Next · ${startsAt.formatTime()}")
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = client?.name ?: "Client",
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = listOfNotNull(shortAddress(client?.address), hours(next.durationMinutes)).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            ContactButtons(
                phone = client?.phone,
                address = client?.address,
                clientName = client?.name,
                defaultMessage = client?.let { "Hi ${it.name}, I'm on my way." },
            )
        }
        val later = remaining.drop(1)
        if (later.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            HorizontalDivider()
            Spacer(Modifier.height(6.dp))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                later.take(4).forEach { (job, starts) ->
                    Row {
                        Text(
                            text = starts.formatTime(),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.width(52.dp),
                        )
                        Text(
                            text = byId[job.clientId]?.name ?: "Client",
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (later.size > 4) {
                    Text(
                        "and ${later.size - 4} more today",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

private fun hours(minutes: Int): String = when {
    minutes % 60 == 0 -> "${minutes / 60} h"
    minutes > 60 -> "${minutes / 60} h ${minutes % 60} min"
    else -> "$minutes min"
}

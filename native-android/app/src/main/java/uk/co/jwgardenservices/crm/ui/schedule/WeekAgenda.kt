package uk.co.jwgardenservices.crm.ui.schedule

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import uk.co.jwgardenservices.crm.data.model.Client
import uk.co.jwgardenservices.crm.data.model.ScheduledJob
import uk.co.jwgardenservices.crm.domain.DayRain
import uk.co.jwgardenservices.crm.domain.RainPlan
import uk.co.jwgardenservices.crm.domain.formatTime
import uk.co.jwgardenservices.crm.domain.parseTimestamp
import uk.co.jwgardenservices.crm.ui.common.JwCard
import uk.co.jwgardenservices.crm.ui.theme.JwTheme
import uk.co.jwgardenservices.crm.ui.theme.JwTokens
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val dayName = DateTimeFormatter.ofPattern("EEE", Locale.UK)
private val dayTitle = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.UK)

/**
 * The week as seven tappable day pills: the date, a dot per job (up to three)
 * and rain. The chosen day is filled, today is ringed.
 */
@Composable
internal fun WeekStrip(
    days: List<LocalDate>,
    jobsByDay: Map<LocalDate, List<ScheduledJob>>,
    rain: Map<LocalDate, DayRain>,
    today: LocalDate,
    selected: LocalDate,
    onSelect: (LocalDate) -> Unit,
) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        days.forEach { day ->
            val isSelected = day == selected
            val count = jobsByDay[day].orEmpty().count { it.status != "cancelled" }
            Surface(
                onClick = { onSelect(day) },
                modifier = Modifier.weight(1f).heightIn(min = 76.dp),
                shape = RoundedCornerShape(JwTokens.smallRadius),
                color = if (isSelected) JwTheme.colors.forest else JwTheme.colors.track,
                contentColor = if (isSelected) JwTheme.colors.onForestMuted else MaterialTheme.colorScheme.onSurface,
                border = if (day == today && !isSelected) BorderStroke(2.dp, JwTheme.colors.brass) else null,
            ) {
                Column(
                    modifier = Modifier.padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = day.format(dayName),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isSelected) JwTheme.colors.brass else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(text = day.dayOfMonth.toString(), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                        repeat(count.coerceAtMost(3)) {
                            Box(
                                Modifier.size(5.dp).background(
                                    if (isSelected) JwTheme.colors.brass else MaterialTheme.colorScheme.primary,
                                    CircleShape,
                                ),
                            )
                        }
                        if (RainPlan.isWet(rain[day])) {
                            Icon(
                                Icons.Outlined.WaterDrop,
                                contentDescription = "Rain likely",
                                tint = JwTheme.colors.info,
                                modifier = Modifier.size(11.dp),
                            )
                        }
                        if (count == 0 && !RainPlan.isWet(rain[day])) Spacer(Modifier.height(5.dp))
                    }
                }
            }
        }
    }
}

/** The chosen day in full: a card per job, Mark done on its day, one Add button. */
@Composable
internal fun DayAgenda(
    day: LocalDate,
    today: LocalDate,
    jobs: List<ScheduledJob>,
    clients: List<Client>,
    wet: Boolean,
    isStaff: Boolean,
    onOpenJob: (ScheduledJob) -> Unit,
    onMarkDone: (ScheduledJob) -> Unit,
    onAdd: (LocalDate) -> Unit,
    /** Other things on the day (Google Calendar events), shown above the jobs. */
    extra: (@Composable () -> Unit)? = null,
    /** Directions for the day's stops, when there are addresses. */
    onRoute: (() -> Unit)? = null,
    showAdd: Boolean = true,
) {
    val byId = clients.associateBy { it.id }
    val rows = jobs.filter { it.status != "cancelled" }.sortedBy { it.startsAt }
    JwCard(modifier = Modifier.fillMaxWidth(), padding = PaddingValues(0.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 6.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = if (day == today) "Today" else day.format(dayTitle),
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = when {
                        rows.isEmpty() -> "Nothing booked"
                        rows.size == 1 -> "1 job"
                        else -> "${rows.size} jobs"
                    } + if (day == today) " · " + day.format(dayTitle) else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (wet) {
                Icon(Icons.Outlined.WaterDrop, contentDescription = null, tint = JwTheme.colors.info, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Rain", style = MaterialTheme.typography.bodySmall, color = JwTheme.colors.info)
            }
            onRoute?.let {
                TextButton(onClick = it, contentPadding = PaddingValues(horizontal = 10.dp)) { Text("Route") }
            }
        }
        extra?.let {
            Column(Modifier.padding(horizontal = 12.dp)) { it() }
        }
        rows.forEachIndexed { index, job ->
            if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
            val client = byId[job.clientId]
            val done = job.status == "done"
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenJob(job) }
                    .heightIn(min = 64.dp)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Column(Modifier.width(62.dp)) {
                    Text(
                        text = parseTimestamp(job.startsAt)?.formatTime() ?: "—",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = hoursLabel(job.durationMinutes),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        text = client?.name ?: "Client",
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val sub = listOfNotNull(
                        uk.co.jwgardenservices.crm.ui.clients.shortAddress(client?.address),
                        job.notes?.trim()?.takeIf { it.isNotEmpty() },
                    ).joinToString(" · ")
                    if (sub.isNotEmpty()) {
                        Text(
                            text = sub,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                when {
                    done -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Done", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    }
                    job.status == "scheduled" && !day.isAfter(today) -> OutlinedButton(
                        onClick = { onMarkDone(job) },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        modifier = Modifier.heightIn(min = 36.dp),
                    ) { Text("Mark done", style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false) }
                }
            }
        }
        if (!isStaff && showAdd) {
            TextButton(onClick = { onAdd(day) }, modifier = Modifier.padding(start = 6.dp, bottom = 6.dp)) {
                Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (day == today) "Add a job today" else "Add a job on ${day.format(dayName)} ${day.dayOfMonth}")
            }
        } else {
            Spacer(Modifier.height(8.dp))
        }
    }
}

/** The rest of the week, a line each, so the week still reads at a glance. */
@Composable
internal fun LaterThisWeek(
    days: List<LocalDate>,
    jobsByDay: Map<LocalDate, List<ScheduledJob>>,
    clients: List<Client>,
    onSelectDay: (LocalDate) -> Unit,
) {
    val byId = clients.associateBy { it.id }
    val rows = days.flatMap { day ->
        jobsByDay[day].orEmpty().filter { it.status != "cancelled" }.sortedBy { it.startsAt }.map { day to it }
    }
    if (rows.isEmpty()) return
    JwCard(modifier = Modifier.fillMaxWidth(), padding = PaddingValues(0.dp)) {
        Text(
            text = "Rest of the week",
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
        )
        rows.forEach { (day, job) ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelectDay(day) }
                    .heightIn(min = 44.dp)
                    .padding(horizontal = 16.dp, vertical = 6.dp),
            ) {
                Text(
                    text = "${day.format(dayName)} ${day.dayOfMonth}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.width(62.dp),
                )
                Text(
                    text = parseTimestamp(job.startsAt)?.formatTime() ?: "—",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.width(52.dp),
                )
                Text(
                    text = byId[job.clientId]?.name ?: "Client",
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (job.status == "done") {
                    Icon(Icons.Outlined.CheckCircle, contentDescription = "Done", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                }
            }
        }
        Spacer(Modifier.height(6.dp))
    }
}

private fun hoursLabel(minutes: Int): String {
    val h = minutes / 60
    val m = minutes % 60
    return when {
        h == 0 -> "$m min"
        m == 0 -> "$h h"
        m == 30 -> "$h½ h"
        else -> "${h}h ${m}m"
    }
}

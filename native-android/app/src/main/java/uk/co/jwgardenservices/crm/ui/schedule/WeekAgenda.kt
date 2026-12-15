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
import androidx.compose.material.icons.automirrored.outlined.Assignment
import androidx.compose.material.icons.outlined.NearMe
import androidx.compose.material.icons.outlined.Route
import androidx.compose.ui.platform.LocalContext
import uk.co.jwgardenservices.crm.domain.moneyCompact
import uk.co.jwgardenservices.crm.ui.common.openNavigation
import uk.co.jwgardenservices.crm.ui.dashboard.jobPrice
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
private val dayHeading = DateTimeFormatter.ofPattern("EEEE d", Locale.UK)

/**
 * The week as seven tappable day pills, Meadow style: the weekday's letter,
 * the date and a dot when work is booked (a drop when rain is likely). The
 * chosen day is filled green with a lime dot, today is ringed.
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
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        days.forEach { day ->
            val isSelected = day == selected
            val count = jobsByDay[day].orEmpty().count { it.status != "cancelled" }
            Surface(
                onClick = { onSelect(day) },
                modifier = Modifier.weight(1f).heightIn(min = 68.dp),
                shape = RoundedCornerShape(14.dp),
                color = if (isSelected) JwTheme.colors.forest else JwTheme.colors.track,
                contentColor = if (isSelected) JwTheme.colors.onForestMuted else MaterialTheme.colorScheme.onSurface,
                border = if (day == today && !isSelected) BorderStroke(1.5.dp, JwTheme.colors.forest) else null,
            ) {
                Column(
                    modifier = Modifier.padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = day.format(dayName).take(1),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isSelected) JwTheme.colors.onForestMuted.copy(alpha = 0.75f) else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(text = day.dayOfMonth.toString(), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Box(Modifier.height(7.dp), contentAlignment = Alignment.Center) {
                        if (RainPlan.isWet(rain[day])) {
                            Icon(
                                Icons.Outlined.WaterDrop,
                                contentDescription = "Rain likely",
                                tint = if (isSelected) JwTheme.colors.brass else JwTheme.colors.info,
                                modifier = Modifier.size(9.dp),
                            )
                        } else if (count > 0) {
                            Box(
                                Modifier.size(4.dp).background(
                                    if (isSelected) JwTheme.colors.brass else MaterialTheme.colorScheme.onSurfaceVariant,
                                    CircleShape,
                                ),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * The chosen day as a timeline, Meadow style: the time on the left and a card
 * per job. Today's next job is the green card with Job sheet, Mark done and
 * Navigate to hand; done jobs fade with a tick; Mark done stays on every job
 * that is due. One Add button closes the day.
 */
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
    hideMoney: Boolean = false,
) {
    val byId = clients.associateBy { it.id }
    val context = LocalContext.current
    val palette = JwTheme.colors
    val rows = jobs.filter { it.status != "cancelled" }.sortedBy { it.startsAt }
    val focus = if (day == today) rows.firstOrNull { it.status == "scheduled" } else null
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = day.format(dayHeading),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = when {
                        rows.isEmpty() -> "Nothing booked"
                        rows.size == 1 -> "1 job"
                        else -> "${rows.size} jobs"
                    } + if (day == today) " · today" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (wet) {
                Icon(Icons.Outlined.WaterDrop, contentDescription = null, tint = palette.info, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Rain", style = MaterialTheme.typography.bodySmall, color = palette.info)
                Spacer(Modifier.width(8.dp))
            }
            onRoute?.let {
                Surface(
                    onClick = it,
                    shape = RoundedCornerShape(JwTokens.chipRadius),
                    color = palette.brass,
                    contentColor = palette.onBrass,
                    modifier = Modifier.heightIn(min = 40.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    ) {
                        Icon(Icons.Outlined.Route, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text("Route", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
        extra?.let { it() }
        rows.forEach { job ->
            val client = byId[job.clientId]
            val done = job.status == "done"
            val due = job.status == "scheduled" && !day.isAfter(today)
            val price = jobPrice(job, client).takeIf { it > 0 && !hideMoney }?.let(::moneyCompact)
            val sub = listOfNotNull(
                job.notes?.lineSequence()?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() },
                uk.co.jwgardenservices.crm.ui.clients.shortAddress(client?.address),
            ).joinToString(" · ")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.width(56.dp)) {
                    Text(
                        text = parseTimestamp(job.startsAt)?.formatTime() ?: "—",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = hoursLabel(job.durationMinutes),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                    )
                }
                if (job == focus) {
                    Surface(
                        onClick = { onOpenJob(job) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(16.dp),
                        color = palette.forest,
                        contentColor = palette.onForestMuted,
                    ) {
                        Column(Modifier.padding(14.dp)) {
                            JobTitleRow(client?.name ?: "Client", price)
                            if (sub.isNotEmpty()) {
                                Text(sub, style = MaterialTheme.typography.bodySmall, color = palette.onForestMuted.copy(alpha = 0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Spacer(Modifier.height(12.dp))
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Surface(
                                    onClick = { onOpenJob(job) },
                                    shape = RoundedCornerShape(JwTokens.chipRadius),
                                    color = palette.brass,
                                    contentColor = palette.onBrass,
                                    modifier = Modifier.weight(1f).heightIn(min = 40.dp),
                                ) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(vertical = 10.dp),
                                    ) {
                                        Icon(Icons.AutoMirrored.Outlined.Assignment, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Text("Job sheet", style = MaterialTheme.typography.labelLarge)
                                    }
                                }
                                FocusIcon(Icons.Outlined.CheckCircle, "Mark ${client?.name ?: "job"} done") { onMarkDone(job) }
                                val address = client?.address?.trim()?.takeIf { it.isNotEmpty() }
                                if (address != null) {
                                    FocusIcon(Icons.Outlined.NearMe, "Navigate to ${client.name}") { openNavigation(context, address) }
                                }
                            }
                        }
                    }
                } else {
                    Surface(
                        onClick = { onOpenJob(job) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(16.dp),
                        color = if (done) palette.track else MaterialTheme.colorScheme.surface,
                        border = if (done) null else BorderStroke(JwTokens.hairline, palette.cardBorder),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.heightIn(min = 60.dp).padding(horizontal = 14.dp, vertical = 10.dp),
                        ) {
                            Column(Modifier.weight(1f)) {
                                JobTitleRow(
                                    client?.name ?: "Client",
                                    if (done) null else price,
                                    faded = done,
                                )
                                if (sub.isNotEmpty()) {
                                    Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            when {
                                done -> Icon(
                                    Icons.Outlined.CheckCircle,
                                    contentDescription = "Done",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(start = 8.dp).size(20.dp),
                                )
                                due -> OutlinedButton(
                                    onClick = { onMarkDone(job) },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                    modifier = Modifier.padding(start = 8.dp).heightIn(min = 36.dp),
                                ) { Text("Mark done", style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false) }
                            }
                        }
                    }
                }
            }
        }
        if (!isStaff && showAdd) {
            TextButton(onClick = { onAdd(day) }) {
                Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (day == today) "Add a job today" else "Add a job on ${day.format(dayName)} ${day.dayOfMonth}")
            }
        }
    }
}

@Composable
private fun JobTitleRow(name: String, price: String?, faded: Boolean = false) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = name,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = if (faded) MaterialTheme.colorScheme.onSurfaceVariant else androidx.compose.ui.graphics.Color.Unspecified,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (price != null) {
            Text(price, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 8.dp))
        }
    }
}

@Composable
private fun FocusIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, description: String, onClick: () -> Unit) {
    val ink = JwTheme.colors.onForestMuted
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = androidx.compose.ui.graphics.Color.Transparent,
        contentColor = ink,
        border = BorderStroke(1.dp, ink.copy(alpha = 0.35f)),
        modifier = Modifier.size(40.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = description, modifier = Modifier.size(18.dp))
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

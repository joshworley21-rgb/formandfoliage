package uk.co.jwgardenservices.crm.ui.dashboard

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.Assignment
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.NearMe
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import uk.co.jwgardenservices.crm.data.model.Client
import uk.co.jwgardenservices.crm.data.model.ScheduledJob
import uk.co.jwgardenservices.crm.data.model.Visit
import uk.co.jwgardenservices.crm.domain.formatTime
import uk.co.jwgardenservices.crm.domain.moneyCompact
import uk.co.jwgardenservices.crm.domain.parseTimestamp
import uk.co.jwgardenservices.crm.domain.rotaWeekTotals
import uk.co.jwgardenservices.crm.ui.clients.shortAddress
import uk.co.jwgardenservices.crm.ui.common.SectionLabel
import uk.co.jwgardenservices.crm.ui.common.dialNumber
import uk.co.jwgardenservices.crm.ui.common.openNavigation
import uk.co.jwgardenservices.crm.ui.theme.JwTheme
import uk.co.jwgardenservices.crm.ui.theme.JwTokens
import java.time.Instant
import java.time.LocalDate

/**
 * The working day at the top of Home, as in the Meadow design: the next
 * visit as a green hero card with Navigate, Call and Job sheet to hand, then
 * today's figures, then the rest of today on a card each. Once nothing is
 * left today the hero says so and points at Billing.
 */
@Composable
fun TodayCard(
    jobs: List<ScheduledJob>,
    clients: List<Client>,
    visits: List<Visit>,
    today: LocalDate,
    now: Instant = Instant.now(),
    onOpenSchedule: () -> Unit,
    onOpenInvoices: () -> Unit,
    onOpenBusiness: () -> Unit,
    /** Opens Finish visit for a job that has started; null hides the button. */
    onFinish: ((ScheduledJob) -> Unit)? = null,
) {
    val byId = clients.associateBy { it.id }
    val dayJobs = jobs.filter { it.status != "cancelled" }
    val remaining = dayJobs
        .filter { it.status == "scheduled" }
        .mapNotNull { job -> parseTimestamp(job.startsAt)?.let { job to it } }
        .filter { (job, starts) -> starts.plusSeconds(job.durationMinutes * 60L).isAfter(now) }
        .sortedBy { it.second }

    Column(verticalArrangement = Arrangement.spacedBy(JwTokens.sectionGap)) {
        val next = remaining.firstOrNull()
        if (next != null) {
            NextVisitHero(
                next.first,
                next.second,
                byId[next.first.clientId],
                now,
                onOpenSchedule,
                onFinish?.let { finish -> { finish(next.first) } },
            )
        } else {
            DoneHero(hadWork = dayJobs.isNotEmpty(), onOpenInvoices = onOpenInvoices, onOpenSchedule = onOpenSchedule)
        }

        DayFigures(dayJobs, clients, visits, today)

        val later = remaining.drop(1)
        if (later.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("Later today", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Surface(onClick = onOpenSchedule, color = Color.Transparent, shape = RoundedCornerShape(JwTokens.chipRadius)) {
                    Row(
                        modifier = Modifier.heightIn(min = 44.dp).padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text("View rota", style = MaterialTheme.typography.labelLarge, color = linkColour())
                        Icon(Icons.AutoMirrored.Outlined.ArrowForward, null, tint = linkColour(), modifier = Modifier.size(14.dp))
                    }
                }
            }
            later.take(4).forEach { (job, starts) ->
                LaterRow(job, starts, byId[job.clientId], onOpenSchedule)
            }
            if (later.size > 4) {
                Text(
                    "and ${later.size - 4} more today",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Surface(
            onClick = onOpenBusiness,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            shape = RoundedCornerShape(JwTokens.chipRadius),
            color = JwTheme.colors.track,
            contentColor = linkColour(),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(vertical = 13.dp),
            ) {
                Icon(Icons.Outlined.Insights, null, modifier = Modifier.size(18.dp))
                Text("Business review", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
private fun linkColour(): Color =
    if (MaterialTheme.colorScheme.background.red < 0.5f) JwTheme.colors.brass else JwTheme.colors.forest

/** The client's own price for a booked job: fixed, or hourly rate × duration. */
internal fun jobPrice(job: ScheduledJob, client: Client?): Double = when {
    client == null -> 0.0
    client.billingMode.equals("fixed", ignoreCase = true) -> client.fixedPrice
    else -> client.hourlyRate * job.durationMinutes / 60.0
}

@Composable
private fun NextVisitHero(
    job: ScheduledJob,
    startsAt: Instant,
    client: Client?,
    now: Instant,
    onOpenSchedule: () -> Unit,
    onFinish: (() -> Unit)? = null,
) {
    val palette = JwTheme.colors
    val context = LocalContext.current
    val ink = palette.onForestMuted
    val started = !startsAt.isAfter(now)
    val ends = startsAt.plusSeconds(job.durationMinutes * 60L)
    val price = jobPrice(job, client)
    Surface(
        onClick = onOpenSchedule,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(JwTokens.cardRadius),
        color = palette.forest,
        contentColor = ink,
    ) {
        Column {
            MeadowArt(Modifier.fillMaxWidth().height(84.dp))
            Column(Modifier.padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 18.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    SectionLabel(if (started) "On site now" else "Next visit", onForest = true)
                    Text(
                        "${startsAt.formatTime()} – ${ends.formatTime()}",
                        style = MaterialTheme.typography.labelSmall.copy(letterSpacing = MaterialTheme.typography.labelMedium.letterSpacing),
                        color = ink,
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    client?.name ?: "Client",
                    style = MaterialTheme.typography.headlineMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                // Notes from the last visit ("From 12 Jun: check the ties") are shown
                // apart, so they're the first thing read at the gate.
                val noteLines = job.notes?.lineSequence()?.map { it.trim() }?.filter { it.isNotEmpty() }?.toList().orEmpty()
                val fromLast = noteLines.filter { it.startsWith("From ") && ':' in it }
                val what = noteLines.firstOrNull { it !in fromLast } ?: "Garden visit"
                Text(
                    listOfNotNull(what, price.takeIf { it > 0 }?.let(::moneyCompact)).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = ink.copy(alpha = 0.9f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                fromLast.takeLast(2).forEach { line ->
                    Text(
                        "Last time: " + line.substringAfter(':').trim(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = ink,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                shortAddress(client?.address)?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = ink.copy(alpha = 0.9f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(16.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val address = client?.address?.trim()?.takeIf { it.isNotEmpty() }
                    Surface(
                        onClick = { address?.let { openNavigation(context, it) } },
                        enabled = address != null,
                        modifier = Modifier.weight(1f).heightIn(min = 46.dp),
                        shape = RoundedCornerShape(JwTokens.chipRadius),
                        color = palette.brass.copy(alpha = if (address != null) 1f else 0.5f),
                        contentColor = palette.onBrass,
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(vertical = 12.dp),
                        ) {
                            Icon(Icons.Outlined.NearMe, null, modifier = Modifier.size(18.dp))
                            Text(if (address != null) "Navigate" else "No address saved", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                    val phone = client?.phone?.trim()?.takeIf { it.isNotEmpty() }
                    HeroIcon(Icons.Outlined.Call, if (phone != null) "Call ${client?.name ?: "client"}" else "No phone number saved", enabled = phone != null) {
                        phone?.let { dialNumber(context, it) }
                    }
                    HeroIcon(Icons.AutoMirrored.Outlined.Assignment, "Job sheet for ${client?.name ?: "this job"}") {
                        uk.co.jwgardenservices.crm.ui.main.PendingNavigation.openJobSheet.value = job.id
                        onOpenSchedule()
                    }
                }
                // On site: finish the visit from here, hours, materials and notes together.
                if (started && onFinish != null) {
                    Spacer(Modifier.height(10.dp))
                    Surface(
                        onClick = onFinish,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        shape = RoundedCornerShape(JwTokens.chipRadius),
                        color = palette.brass,
                        contentColor = palette.onBrass,
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 12.dp)) {
                            Text("Finish visit", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HeroIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val ink = JwTheme.colors.onForestMuted
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = Color.Transparent,
        contentColor = ink.copy(alpha = if (enabled) 1f else 0.4f),
        border = BorderStroke(1.dp, ink.copy(alpha = 0.35f)),
        modifier = Modifier.size(46.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = description, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun DoneHero(hadWork: Boolean, onOpenInvoices: () -> Unit, onOpenSchedule: () -> Unit) {
    val palette = JwTheme.colors
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(JwTokens.cardRadius),
        color = palette.forest,
        contentColor = palette.onForestMuted,
    ) {
        Column {
            MeadowArt(Modifier.fillMaxWidth().height(84.dp))
            Column(Modifier.padding(18.dp)) {
                Text(
                    if (hadWork) "All done for today" else "Nothing booked today",
                    style = MaterialTheme.typography.headlineMedium,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    if (hadWork) "Finished work is ready to bill." else "Plan the week from the rota.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.onForestMuted.copy(alpha = 0.9f),
                )
                Spacer(Modifier.height(16.dp))
                Surface(
                    onClick = if (hadWork) onOpenInvoices else onOpenSchedule,
                    shape = RoundedCornerShape(JwTokens.chipRadius),
                    color = palette.brass,
                    contentColor = palette.onBrass,
                    modifier = Modifier.heightIn(min = 46.dp),
                ) {
                    Text(
                        if (hadWork) "Go to billing" else "Open rota",
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 13.dp),
                    )
                }
            }
        }
    }
}

/** Visits done · Booked · On site, for today, between two hairlines. */
@Composable
private fun DayFigures(dayJobs: List<ScheduledJob>, clients: List<Client>, visits: List<Visit>, today: LocalDate) {
    val counted = dayJobs.filter { it.status != "missed" }
    val done = counted.count { it.status == "done" }
    val booked = rotaWeekTotals(today, today, visits, dayJobs, clients, 0.0, 0.0).income
    val minutes = counted.sumOf { it.durationMinutes }
    val onSite = if (minutes % 60 == 0) "${minutes / 60}h" else "${minutes / 60}h ${minutes % 60}m"
    Column {
        HorizontalDivider(color = JwTheme.colors.cardBorder)
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).padding(vertical = 10.dp)) {
            DayFigure("Visits done", "$done of ${counted.size}", Modifier.weight(1f))
            VerticalHairline()
            DayFigure("Booked", moneyCompact(booked), Modifier.weight(1f).padding(start = 12.dp))
            VerticalHairline()
            DayFigure("On site", onSite, Modifier.weight(1f).padding(start = 12.dp))
        }
        HorizontalDivider(color = JwTheme.colors.cardBorder)
    }
}

@Composable
private fun VerticalHairline() {
    Box(Modifier.width(1.dp).fillMaxHeight().background(JwTheme.colors.cardBorder))
}

@Composable
private fun DayFigure(label: String, value: String, modifier: Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.bodySmall.copy(fontSize = MaterialTheme.typography.labelMedium.fontSize), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun LaterRow(job: ScheduledJob, starts: Instant, client: Client?, onClick: () -> Unit) {
    val palette = JwTheme.colors
    val price = jobPrice(job, client)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            starts.formatTime(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(56.dp),
        )
        Surface(
            onClick = onClick,
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, palette.cardBorder),
        ) {
            Row(Modifier.height(IntrinsicSize.Min)) {
                Box(Modifier.width(3.dp).fillMaxHeight().background(palette.brass))
                Column(Modifier.weight(1f).padding(horizontal = 14.dp, vertical = 12.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            client?.name ?: "Client",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (price > 0) {
                            Text(moneyCompact(price), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 8.dp))
                        }
                    }
                    val what = job.notes?.lineSequence()?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }
                    val line = listOfNotNull(what, shortAddress(client?.address)).joinToString(" · ")
                    if (line.isNotEmpty()) {
                        Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/** The little landscape at the top of the hero: hills, cypress trees, a farmhouse and the sun. */
@Composable
private fun MeadowArt(modifier: Modifier) {
    Canvas(modifier.clearAndSetSemantics {}) {
        val w = size.width
        val h = size.height
        fun x(f: Float) = w * f
        fun y(f: Float) = h * f
        drawRect(Color(0xFFDFE8CF))
        drawCircle(Color(0xFFF6E7A6), radius = h * 0.22f, center = Offset(x(0.74f), y(0.44f)))
        val back = Path().apply {
            moveTo(0f, y(0.62f))
            quadraticBezierTo(x(0.22f), y(0.28f), x(0.47f), y(0.56f))
            quadraticBezierTo(x(0.72f), y(0.80f), w, y(0.44f))
            lineTo(w, h); lineTo(0f, h); close()
        }
        drawPath(back, Color(0xFFA9C58F))
        val front = Path().apply {
            moveTo(0f, y(0.78f))
            quadraticBezierTo(x(0.30f), y(0.50f), x(0.58f), y(0.72f))
            quadraticBezierTo(x(0.80f), y(0.86f), w, y(0.66f))
            lineTo(w, h); lineTo(0f, h); close()
        }
        drawPath(front, Color(0xFF6F9A63))
        listOf(0.62f to 0.88f, 0.72f to 0.97f).forEach { (from, to) ->
            drawPath(
                Path().apply { moveTo(x(0.16f), y(to)); quadraticBezierTo(x(0.42f), y(from), x(0.68f), y(to)) },
                Color(0xFF5C8752),
                style = Stroke(width = 2.dp.toPx()),
            )
        }
        val tree = Color(0xFF2F5A3A)
        listOf(0.05f to 0.56f, 0.10f to 0.50f, 0.16f to 0.58f, 0.84f to 0.52f, 0.90f to 0.47f, 0.96f to 0.55f).forEach { (fx, fy) ->
            val rw = h * 0.07f
            val rh = h * 0.17f
            drawOval(tree, topLeft = Offset(x(fx) - rw, y(fy) - rh), size = Size(rw * 2, rh * 2))
            drawRect(tree, topLeft = Offset(x(fx) - 1.dp.toPx(), y(fy) + rh * 0.8f), size = Size(2.dp.toPx(), h * 0.09f))
        }
        val hx = x(0.53f)
        val hy = y(0.48f)
        val hw = h * 0.40f
        val hh = h * 0.20f
        drawRect(Color(0xFFF5EFE4), topLeft = Offset(hx, hy), size = Size(hw, hh))
        drawPath(
            Path().apply { moveTo(hx - hw * 0.12f, hy + hh * 0.1f); lineTo(hx + hw / 2, hy - hh * 0.65f); lineTo(hx + hw * 1.12f, hy + hh * 0.1f); close() },
            Color(0xFFC8664A),
        )
        drawRect(Color(0xFF6B8BB0), topLeft = Offset(hx + hw * 0.28f, hy + hh * 0.3f), size = Size(hw * 0.18f, hh * 0.32f))
        drawRect(Color(0xFF8A5A3C), topLeft = Offset(hx + hw * 0.62f, hy + hh * 0.42f), size = Size(hw * 0.17f, hh * 0.58f))
    }
}

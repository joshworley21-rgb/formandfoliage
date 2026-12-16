package uk.co.jwgardenservices.crm.ui.dashboard

import uk.co.jwgardenservices.crm.ui.common.PullToSync
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Thunderstorm
import androidx.compose.material.icons.outlined.AcUnit
import androidx.compose.material.icons.outlined.Umbrella
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.WbCloudy
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import uk.co.jwgardenservices.crm.domain.annualRunningCosts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.abs
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.temporal.TemporalAdjusters
import uk.co.jwgardenservices.crm.core.TaxReservePrefs
import uk.co.jwgardenservices.crm.data.model.Invoice
import uk.co.jwgardenservices.crm.data.model.ScheduledJob
import uk.co.jwgardenservices.crm.data.model.Settings
import uk.co.jwgardenservices.crm.data.model.Visit
import uk.co.jwgardenservices.crm.domain.SelfAssessment
import uk.co.jwgardenservices.crm.domain.buildReminderSummary
import uk.co.jwgardenservices.crm.domain.daysOverdue
import uk.co.jwgardenservices.crm.domain.estimateSelfAssessmentTax
import uk.co.jwgardenservices.crm.domain.estimatedTaxYearProfit
import uk.co.jwgardenservices.crm.domain.formatDayMonth
import uk.co.jwgardenservices.crm.domain.formatTime
import uk.co.jwgardenservices.crm.domain.formatWeekday
import uk.co.jwgardenservices.crm.domain.hoursLabel
import uk.co.jwgardenservices.crm.domain.localDate
import uk.co.jwgardenservices.crm.domain.money
import uk.co.jwgardenservices.crm.domain.moneyCompact
import uk.co.jwgardenservices.crm.domain.rotaWeekTotals
import uk.co.jwgardenservices.crm.domain.monthlyRunningCosts
import uk.co.jwgardenservices.crm.domain.overdueInvoices
import uk.co.jwgardenservices.crm.domain.parseDate
import uk.co.jwgardenservices.crm.domain.parseTimestamp
import uk.co.jwgardenservices.crm.domain.taxSetAside
import uk.co.jwgardenservices.crm.domain.ukTaxYearContaining
import uk.co.jwgardenservices.crm.domain.ukTaxYearLabel
import uk.co.jwgardenservices.crm.ui.CrmViewModel
import uk.co.jwgardenservices.crm.ui.common.ErrorState
import uk.co.jwgardenservices.crm.ui.common.HeaderIconAction
import uk.co.jwgardenservices.crm.ui.common.LoadingState
import uk.co.jwgardenservices.crm.ui.onDay
import uk.co.jwgardenservices.crm.ui.theme.JwTheme
import uk.co.jwgardenservices.crm.ui.theme.JwTokens
import uk.co.jwgardenservices.crm.voice.VoiceLines
import uk.co.jwgardenservices.crm.ui.common.CompactScreenHeader
import uk.co.jwgardenservices.crm.ui.common.JwCard
import uk.co.jwgardenservices.crm.ui.common.PillButton
import uk.co.jwgardenservices.crm.ui.common.PillStyle
import uk.co.jwgardenservices.crm.ui.common.RecessedCard
import uk.co.jwgardenservices.crm.ui.common.SectionLabel
import uk.co.jwgardenservices.crm.ui.common.SegmentedPillTabs

private enum class HomeTab(val label: String) {
    Week("This week"),
    Today("Today"),
    Cash("Cash flow"),
}

@Composable
fun DashboardScreen(
    viewModel: CrmViewModel,
    onOpenSchedule: () -> Unit,
    onOpenInvoices: () -> Unit,
    onOpenSecretary: () -> Unit = {},
    onOpenBusiness: () -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val today by androidx.compose.runtime.produceState(LocalDate.now()) {
        while (true) {
            value = LocalDate.now()
            kotlinx.coroutines.delay(60_000)
        }
    }
    val weekStart = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    val weekEnd = weekStart.plusDays(6)
    val lastWeekStart = weekStart.minusDays(7)
    val lastWeekEnd = weekStart.minusDays(1)
    val month = YearMonth.from(today)
    val taxRate by TaxReservePrefs.ratePercent.collectAsStateWithLifecycle()
    val taxFromProfit by TaxReservePrefs.fromProfit.collectAsStateWithLifecycle()
    val expectedProfit by TaxReservePrefs.expectedProfit.collectAsStateWithLifecycle()
    val taxOnFullInvoice by TaxReservePrefs.fullInvoice.collectAsStateWithLifecycle()
    val paymentsOnAccount by TaxReservePrefs.paymentsOnAccount.collectAsStateWithLifecycle()
    val labourRate = state.settings?.labourRate ?: 0.0
    var tab by remember { mutableStateOf(HomeTab.Week) }
    var projected by remember { mutableStateOf(false) }
    var statDrag by remember { mutableStateOf(0f) }
    val forecast by uk.co.jwgardenservices.crm.data.weather.RainForecast.days.collectAsStateWithLifecycle()
    val weatherContext = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.runtime.LaunchedEffect(Unit) {
        uk.co.jwgardenservices.crm.data.weather.RainForecast.refresh(weatherContext)
    }

    val clientNames = remember(state.clients) { state.clients.associate { it.id to it.name } }
    val weekVisits = state.visits.filter { visit ->
        !visit.missed && parseDate(visit.visitDate)?.let { !it.isBefore(weekStart) && !it.isAfter(weekEnd) } == true
    }
    val lastWeekVisits = state.visits.filter { visit ->
        !visit.missed && parseDate(visit.visitDate)?.let {
            !it.isBefore(lastWeekStart) && !it.isAfter(lastWeekEnd)
        } == true
    }
    val monthVisits = state.visits.filter { visit ->
        !visit.missed && parseDate(visit.visitDate)?.let { YearMonth.from(it) == month } == true
    }
    val weekIncome = weekVisits.sumOf { it.amount }
    val weekMaterials = weekVisits.sumOf { it.materialsCost }
    val weekLabour = weekVisits.sumOf { it.hours } * labourRate
    val weekOverheads = state.runningCosts.monthlyRunningCosts() * 12.0 / 52.0
    // Like for like: last week up to the same weekday, not all of it against a part week.
    val sameDayLastWeek = today.minusDays(7)
    val lastWeekSoFar = lastWeekVisits.filter { parseDate(it.visitDate)?.isAfter(sameDayLastWeek) != true }
    val elapsedShare = today.dayOfWeek.value / 7.0
    val lastWeekNet = lastWeekSoFar.sumOf { it.amount } -
        lastWeekSoFar.sumOf { it.materialsCost } -
        lastWeekSoFar.sumOf { it.hours } * labourRate - weekOverheads * elapsedShare
    val weekNet = weekIncome - weekMaterials - weekLabour - weekOverheads * (today.dayOfWeek.value / 7.0)
    val monthIncome = monthVisits.sumOf { it.amount }
    // "Done + booked" is the Rota's own sum (logged visits plus booked jobs not yet
    // logged), so Home and the Rota's Week totals always show the same figure.
    val weekTotals = rotaWeekTotals(weekStart, weekEnd, state.visits, state.jobs, state.clients, labourRate, weekOverheads)
    val monthTotals = rotaWeekTotals(
        month.atDay(1), month.atEndOfMonth(), state.visits, state.jobs, state.clients, labourRate, 0.0,
    )
    val weekProjected = weekTotals.income
    val monthProjected = monthTotals.income

    val scheduled = state.jobs.filter { it.status == "scheduled" }
    val weekJobs = scheduled.filter { job ->
        parseTimestamp(job.startsAt)?.localDate()?.let {
            !it.isBefore(weekStart) && !it.isAfter(weekEnd)
        } == true
    }
    val todayJobs = scheduled.onDay(today)
    val weekHours = weekJobs.sumOf { it.durationMinutes / 60.0 }

    val outstanding = state.invoices.filter { it.status == "sent" }
        .sumOf { it.balance }
    val overdue = remember(state.invoices, today) { overdueInvoices(state.invoices, today) }
    val unbilled = state.visits.filter { !it.billed && it.invoiceId == null && !it.missed }
    val unbilledTotal = unbilled.sumOf { it.amount }
    val reminders = remember(state.jobs, state.invoices, state.visits, today) {
        buildReminderSummary(state.jobs, state.invoices, state.visits, today)
    }

    val series = (0..6).map { offset ->
        val day = weekStart.plusDays(offset.toLong())
        val visits = weekVisits.filter { parseDate(it.visitDate) == day }
        DaySeries(
            day = day,
            revenue = visits.sumOf { it.amount },
            labour = visits.sumOf { it.hours } * labourRate,
        )
    }
    val busiest = series.maxByOrNull { it.revenue }
    val topClient = weekVisits
        .groupBy { it.clientId }
        .mapValues { (_, visits) -> visits.sumOf { it.amount } }
        .maxByOrNull { it.value }

    // Finish visit, opened from the job on site now.
    var finishing by remember { mutableStateOf<uk.co.jwgardenservices.crm.data.model.ScheduledJob?>(null) }
    finishing?.let { job ->
        FinishVisitDialog(job = job, state = state, viewModel = viewModel, onClose = { finishing = null })
    }

    if (state.loading) {
        Column(modifier = Modifier.fillMaxSize()) {
            CompactScreenHeader(title = "Home")
            LoadingState("Loading your workspace…", Modifier.padding(horizontal = JwTokens.screenPadding))
        }
        return
    }

    Column(modifier = Modifier.fillMaxSize()) {
        CompactScreenHeader(
            title = "${when (LocalTime.now().hour) {
                in 0..11 -> "Morning"
                in 12..17 -> "Afternoon"
                else -> "Evening"
            }}, ${VoiceLines.OWNER_NAME}",
            subtitle = today.formatWeekday(),
            subtitleTrailing = { TodayWeather(forecast[today]) },
            actions = {
                HeaderIconAction(
                    icon = Icons.Outlined.NotificationsNone,
                    contentDescription = "Reminders",
                    onClick = onOpenInvoices,
                )

            },
        )

        PullToSync(
            onRefresh = { viewModel.refreshNow() },
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .fillMaxWidth(),
            contentPadding = PaddingValues(
                start = JwTokens.screenPadding,
                end = JwTokens.screenPadding,
                top = JwTokens.sectionGap,
                bottom = 32.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(JwTokens.sectionGap),
        ) {
        // A new version of the app, when GitHub has one; hidden otherwise.
        item {
            UpdateCard()
        }

        // The working day first: the next job, with call and navigate to hand.
        item {
            TodayCard(
                jobs = state.jobs.onDay(today),
                clients = state.clients,
                visits = state.visits,
                today = today,
                onOpenSchedule = onOpenSchedule,
                onOpenInvoices = onOpenInvoices,
                onOpenBusiness = onOpenBusiness,
                onFinish = { finishing = it },
            )
        }
        // Straight under the next job: visits done but not yet marked, so the
        // day's work is finished while it's fresh. (Changes still waiting for
        // signal show in the banner above every screen.)
        item {
            NeedsMarkingCard(state = state, viewModel = viewModel)
        }

        // Visits taken off the rota that still need a new date.
        item {
            OnHoldCard(state = state, viewModel = viewModel, today = today)
        }

        // What the team is waiting on you for: replies to send, quotes to nudge.
        item {
            uk.co.jwgardenservices.crm.ui.voice.TeamWaitingCard()
        }

        item {
            ReminderBanner(
                reminders = reminders,
                unbilledTotal = unbilledTotal,
                onClick = if (reminders.overdue.isEmpty() && unbilledTotal <= 0.0 &&
                    reminders.tomorrowJobs.isNotEmpty()) onOpenSchedule else onOpenInvoices,
            )
        }

        item {
            DueAgainCard(state = state, viewModel = viewModel)
        }

        // The week's weather: wind, rain and a spraying guide for planning.
        item {
            WeekWeatherCard(forecast = forecast, today = today)
        }

        // Week and month so far. "Logged" or "Logged + booked" by tap (and
        // TalkBack); the old swipe still works too.
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SegmentedPillTabs(
                options = listOf(false, true),
                selected = projected,
                onSelect = { projected = it },
                label = { if (it) "Logged + booked" else "Logged" },
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(Unit) {
                        detectHorizontalDragGestures(
                            onDragStart = { statDrag = 0f },
                            onDragEnd = {
                                if (abs(statDrag) > 36f) projected = !projected
                                statDrag = 0f
                            },
                            onHorizontalDrag = { _, amount -> statDrag += amount },
                        )
                    },
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                HomeStat(
                    label = "This week",
                    value = moneyCompact(weekIncome),
                    projectedValue = moneyCompact(weekProjected),
                    projected = projected,
                    detail = "${weekVisits.size} ${if (weekVisits.size == 1) "visit" else "visits"} · so far",
                    hint = if (projected) "Done + booked, as on the Rota" else "Work logged so far",
                    modifier = Modifier.weight(1f),
                )
                HomeStat(
                    label = "This month",
                    value = moneyCompact(monthIncome),
                    projectedValue = moneyCompact(monthProjected),
                    projected = projected,
                    detail = "${monthVisits.size} ${if (monthVisits.size == 1) "visit" else "visits"} · so far",
                    hint = if (projected) "Done + booked this month" else "Work logged so far",
                    modifier = Modifier.weight(1f),
                )
            }
            }
        }

        // The business review, folded to one line: the detail is a tap away.
        item {
            FieldReviewCard(state, today, onOpenSchedule, onOpenSecretary)
        }

        if (state.error != null) {
            item {
                ErrorState(state.error!!, viewModel::refresh)
            }
        }

        item {
            JwCard(modifier = Modifier.fillMaxWidth(), padding = PaddingValues(0.dp)) {
                    SegmentedPillTabs(
                        options = HomeTab.entries,
                        selected = tab,
                        onSelect = { tab = it },
                        label = { it.label },
                        modifier = Modifier.padding(12.dp),
                    )
                    when (tab) {
                        HomeTab.Week -> WeekPanel(
                            weekIncome = weekIncome,
                            weekMaterials = weekMaterials,
                            weekLabour = weekLabour,
                            weekOverheads = weekOverheads,
                            weekNet = weekNet,
                            lastWeekNet = lastWeekNet,
                            series = series,
                            today = today,
                            busiest = busiest,
                            topClientName = topClient?.key?.let { clientNames[it] ?: "Client" },
                            topClientValue = topClient?.value ?: 0.0,
                            hoursDone = weekVisits.sumOf { it.hours },
                            totals = weekTotals,
                            weekHours = weekHours,
                        )
                        HomeTab.Today -> TodayPanel(
                            jobs = todayJobs,
                            clientNames = clientNames,
                            overdue = overdue,
                            clientName = { id -> clientNames[id] ?: "Client" },
                            onOpenSchedule = onOpenSchedule,
                        )
                        HomeTab.Cash -> CashPanel(
                            outstanding = outstanding,
                            overdue = overdue,
                            unbilledTotal = unbilledTotal,
                            unpaid = state.invoices.filter { it.status == "sent" },
                            clientName = { id -> clientNames[id] ?: "Client" },
                            today = today,
                            onOpenInvoices = onOpenInvoices,
                        )
                    }
            }
        }

        item {
            if (taxFromProfit) {
                ProfitTaxPotBand(
                    invoices = state.invoices,
                    visits = state.visits,
                    annualRunningCosts = state.runningCosts.annualRunningCosts(),
                    today = today,
                    expectedProfit = expectedProfit.takeIf { it > 0 },
                    oneOffs = state.runningCosts,
                )
            } else {
                FlatTaxPotBand(
                    ratePercent = taxRate,
                    fullInvoice = taxOnFullInvoice,
                    paymentsOnAccount = paymentsOnAccount,
                    invoices = state.invoices,
                    visits = state.visits,
                    today = today,
                )
            }
        }

        item {
            Text(
                text = "Business holds your running costs, profit and the coach.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        }
        }
    }
}

/**
 * One of the two KPI cards recessed into the header. The hint and the page
 * dots each get their own line, so neither can run into the other however
 * narrow the phone.
 */
@Composable
private fun HomeStat(
    label: String,
    value: String,
    projectedValue: String,
    projected: Boolean,
    detail: String,
    hint: String,
    modifier: Modifier = Modifier,
) {
    val palette = JwTheme.colors
    RecessedCard(modifier = modifier, padding = PaddingValues(12.dp)) {
        SectionLabel(label, onForest = true)
        Spacer(Modifier.height(4.dp))
        Text(
            text = if (projected) projectedValue else value,
            style = MaterialTheme.typography.headlineMedium,
            color = palette.brass,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = if (projected) "done + booked" else detail,
            style = MaterialTheme.typography.bodySmall,
            color = palette.onForestMuted.copy(alpha = 0.8f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = hint,
            style = MaterialTheme.typography.labelMedium.copy(
                fontSize = 10.sp,
                lineHeight = 12.sp,
            ),
            color = palette.onForestMuted.copy(alpha = 0.7f),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Clip,
        )
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf(!projected, projected).forEach { on ->
                Box(
                    modifier = Modifier
                        .size(width = if (on) 12.dp else 5.dp, height = 5.dp)
                        .background(
                            if (on) palette.brass else palette.onForestMuted.copy(alpha = 0.3f),
                            CircleShape,
                        ),
                )
            }
        }
    }
}

/** What needs doing next, with the one ochre action on the screen. */
@Composable
private fun ReminderBanner(
    reminders: uk.co.jwgardenservices.crm.domain.ReminderSummary,
    unbilledTotal: Double,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val text = when {
        reminders.overdue.isNotEmpty() ->
            "${reminders.overdue.size} ${if (reminders.overdue.size == 1) "invoice" else "invoices"} overdue"
        unbilledTotal > 0.0 -> "${money(unbilledTotal)} ready to invoice"
        reminders.tomorrowJobs.isNotEmpty() ->
            "${reminders.tomorrowJobs.size} booked tomorrow"
        else -> "No reminders today"
    }
    val actionLabel = if (reminders.overdue.isEmpty() && unbilledTotal <= 0.0 &&
        reminders.tomorrowJobs.isEmpty()
    ) {
        "+ Add"
    } else {
        "Review"
    }
    JwCard(
        modifier = modifier.fillMaxWidth(),
        onClick = onClick,
        padding = PaddingValues(start = 12.dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .background(JwTheme.colors.track, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Outlined.PushPin,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
            Spacer(Modifier.width(10.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            PillButton(label = actionLabel, onClick = onClick)
        }
    }
}

private data class DaySeries(val day: LocalDate, val revenue: Double, val labour: Double)

@Composable
private fun WeekPanel(
    weekIncome: Double,
    weekMaterials: Double,
    weekLabour: Double,
    weekOverheads: Double,
    weekNet: Double,
    lastWeekNet: Double,
    series: List<DaySeries>,
    today: LocalDate,
    busiest: DaySeries?,
    topClientName: String?,
    topClientValue: Double,
    hoursDone: Double,
    totals: uk.co.jwgardenservices.crm.domain.RotaWeekTotals,
    weekHours: Double,
) {
    val delta = weekNet - lastWeekNet
    Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = if (delta < 0) "↓" else "↑",
                style = MaterialTheme.typography.titleMedium,
                color = if (delta < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = "${money(kotlin.math.abs(delta))} net",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (delta < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            )
            Text(
                text = " vs last week by this day",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(14.dp))
        SectionLabel("This week, day by day")
        Spacer(Modifier.height(8.dp))
        WeekBars(series = series, today = today)
        Spacer(Modifier.height(12.dp))
        HorizontalDivider()
        SummaryRow("Busiest day", if ((busiest?.revenue ?: 0.0) > 0.0) {
            "${busiest!!.day.formatWeekday().substringBefore(" ")} · ${money(busiest.revenue)}"
        } else {
            "—"
        })
        SummaryRow("Top client", if (topClientName != null) "$topClientName · ${money(topClientValue)}" else "—")
        SummaryRow("Hours", "${hoursLabel(hoursDone)} done · ${hoursLabel(weekHours)} still booked")
        HorizontalDivider()
        Spacer(Modifier.height(12.dp))
        // The same figures as the Rota's Week totals: logged visits plus booked jobs.
        SectionLabel("Profit & loss · done + booked")
        SummaryRow("Income", money(totals.income))
        if (totals.labour > 0.0) SummaryRow("Labour", money(totals.labour))
        if (totals.materials > 0.0) SummaryRow("Materials", money(totals.materials))
        if (weekOverheads > 0.0) SummaryRow("Running costs", money(weekOverheads))
        SummaryRow("Net profit", money(totals.net), emphasis = true)
    }
}

@Composable
private fun WeekBars(series: List<DaySeries>, today: LocalDate) {
    val max = maxOf(1.0, series.maxOfOrNull { maxOf(it.revenue, it.labour) } ?: 1.0)
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(120.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            series.forEach { day ->
                val isToday = day.day == today
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .background(
                            if (isToday) JwTheme.colors.track else Color.Transparent,
                            RoundedCornerShape(JwTokens.tinyRadius),
                        )
                        .padding(vertical = 5.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Row(
                        modifier = Modifier.height(78.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        Box(
                            modifier = Modifier
                                .width(7.dp)
                                .height((78 * (day.revenue / max)).dp.coerceAtLeast(3.dp))
                                .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)),
                        )
                        Box(
                            modifier = Modifier
                                .width(7.dp)
                                .height((78 * (day.labour / max)).dp.coerceAtLeast(3.dp))
                                .background(
                                    JwTheme.colors.brass,
                                    RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp),
                                ),
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = day.day.formatWeekday().take(3),
                        style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                        color = if (isToday) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Legend(MaterialTheme.colorScheme.primary, "Revenue")
            Legend(JwTheme.colors.brass, "Labour")
        }
    }
}

@Composable
private fun Legend(colour: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .background(colour, RoundedCornerShape(JwTokens.microRadius)),
        )
        Spacer(Modifier.width(5.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SummaryRow(label: String, value: String, emphasis: Boolean = false) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = if (emphasis) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun TodayPanel(
    jobs: List<ScheduledJob>,
    clientNames: Map<String, String>,
    overdue: List<Invoice>,
    clientName: (String) -> String,
    onOpenSchedule: () -> Unit,
) {
    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
        if (overdue.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(JwTokens.smallRadius),
                color = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "${overdue.size} ${if (overdue.size == 1) "invoice is" else "invoices are"} overdue · ${money(overdue.sumOf { it.balance })}",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(12.dp),
                )
            }
            Spacer(Modifier.height(10.dp))
        }
        if (jobs.isEmpty()) {
            Text(
                text = "Nothing booked today. Tap Rota to book the first one.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 8.dp),
            )
        } else {
            jobs.forEachIndexed { index, job ->
                if (index > 0) HorizontalDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .background(
                                if (index == 0) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.outline,
                                CircleShape,
                            ),
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = clientNames[job.clientId] ?: "Client",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = "${parseTimestamp(job.startsAt)?.formatTime() ?: "—"} · ${job.durationMinutes} min",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        text = job.notes.orEmpty().take(24),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(80.dp),
                        textAlign = TextAlign.End,
                    )
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        PillButton(
            label = "Open rota",
            onClick = onOpenSchedule,
            style = PillStyle.Quiet,
            fill = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun CashPanel(
    outstanding: Double,
    overdue: List<Invoice>,
    unbilledTotal: Double,
    unpaid: List<Invoice>,
    clientName: (String) -> String,
    today: LocalDate,
    onOpenInvoices: () -> Unit,
) {
    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Column(modifier = Modifier.weight(1f)) {
                SectionLabel("Owed to you")
                Text(
                    text = money(outstanding),
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = money(unbilledTotal),
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = "unbilled",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        if (unpaid.isEmpty()) {
            Text(
                text = "No unpaid invoices.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 8.dp),
            )
        } else {
            unpaid.take(5).forEachIndexed { index, invoice ->
                if (index > 0) HorizontalDivider()
                val late = daysOverdue(invoice, today)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = clientName(invoice.clientId),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "${invoice.number}${if (late > 0) " · $late ${if (late == 1L) "day" else "days"} over" else ""}",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (late > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        text = money(invoice.balance),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        PillButton(
            label = "Open invoices",
            onClick = onOpenInvoices,
            style = PillStyle.Quiet,
            fill = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * The tax pot from this year's profit and the real bands: what to have put
 * aside so far, what the year is on course for, and the January payment on
 * account that catches people out.
 */
@Composable
internal fun ProfitTaxPotBand(
    invoices: List<Invoice>,
    visits: List<Visit>,
    annualRunningCosts: Double,
    today: LocalDate,
    expectedProfit: Double? = null,
    oneOffs: List<uk.co.jwgardenservices.crm.data.model.RunningCost> = emptyList(),
) {
    val pot = remember(invoices, visits, annualRunningCosts, today, expectedProfit, oneOffs) {
        uk.co.jwgardenservices.crm.domain.TaxPot.work(invoices, visits, annualRunningCosts, today, expectedProfit, oneOffs)
    }
    val year = remember(today) { ukTaxYearContaining(today) }
    val estimate = pot.estimateToDate
    JwCard(modifier = Modifier.fillMaxWidth()) {
        SectionLabel("Tax pot · ${ukTaxYearLabel(year)}")
        Spacer(Modifier.height(4.dp))
        Text(text = money(estimate.total), style = MaterialTheme.typography.headlineMedium)
        Text(
            text = "To have put aside so far, from ${money(pot.profitToDate.coerceAtLeast(0.0))} profit " +
                "(invoiced, less materials and running costs).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        HorizontalDivider()
        pot.ratePercent?.let { rate ->
            SummaryRow(
                if (expectedProfit != null) "Your year" else "On course for",
                "£${String.format(java.util.Locale.UK, "%,.0f", pot.projectedProfit ?: 0.0)} profit · ~£${String.format(java.util.Locale.UK, "%,.0f", pot.projectedTax ?: 0.0)} tax",
            )
            Text(
                text = "Put aside about ${rate.toInt()}% of each invoice's profit — the year's tax spread evenly, " +
                    "so the £12,570 allowance is shared across the year." +
                    if (expectedProfit == null) " Set your expected profit in Settings → Tax if much of this year's work isn't in the app." else "",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (pot.ratePercent != null) {
            // Already said above.
        } else if (estimate.profit <= SelfAssessment.PERSONAL_ALLOWANCE) {
            Text(
                text = "Under the £12,570 tax-free allowance so far — nothing to put aside yet. " +
                    "After that, about 26p of each £1 of profit.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            SummaryRow("Income tax", money(estimate.incomeTax))
            SummaryRow("Class 4 National Insurance", money(estimate.class4))
        }

        pot.paymentOnAccount?.let { poa ->
            Spacer(Modifier.height(6.dp))
            Text(
                text = "January: on top of this year's bill, HMRC usually asks for half of next " +
                    "year's in advance — about £${String.format(java.util.Locale.UK, "%,.0f", poa)} — then the same again in July. " +
                    "Keep the pot until 31 January.",
                style = MaterialTheme.typography.bodySmall,
                color = JwTheme.colors.attention,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = "England rates, no other income. A guide, not tax advice.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * The flat tax pot, reconciled: what paid invoices put in, less what has
 * already gone to HMRC on account, equals what the pot should hold; unpaid
 * invoices shown separately as what is still to come.
 */
@Composable
internal fun FlatTaxPotBand(
    ratePercent: Double,
    fullInvoice: Boolean,
    paymentsOnAccount: Double,
    invoices: List<Invoice>,
    visits: List<Visit>,
    today: LocalDate,
) {
    val pot = remember(invoices, visits, ratePercent, fullInvoice, paymentsOnAccount, today) {
        uk.co.jwgardenservices.crm.domain.FlatTaxPot.work(
            invoices,
            visits,
            ratePercent,
            if (fullInvoice) uk.co.jwgardenservices.crm.domain.FlatTaxPot.Basis.FullInvoice
            else uk.co.jwgardenservices.crm.domain.FlatTaxPot.Basis.AfterExpenses,
            paymentsOnAccount,
            today,
        )
    }
    val year = remember(today) { ukTaxYearContaining(today) }
    val pct = if (ratePercent % 1.0 == 0.0) ratePercent.toInt().toString() else ratePercent.toString()
    fun invoicesWord(n: Int) = if (n == 1) "1 paid invoice" else "$n paid invoices"
    JwCard(modifier = Modifier.fillMaxWidth()) {
        SectionLabel("Tax pot · ${ukTaxYearLabel(year)}")
        Spacer(Modifier.height(4.dp))
        Text(text = money(pot.shouldHoldNow.coerceAtLeast(0.0)), style = MaterialTheme.typography.headlineMedium)
        Text(
            text = "Should be in your tax pot now",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        HorizontalDivider()
        SummaryRow("Set aside from ${invoicesWord(pot.paidCount)}", money(pot.savedFromPaid))
        if (pot.paymentsOnAccount > 0) {
            SummaryRow("Payments on account already paid", "−" + money(pot.paymentsOnAccount))
        }
        SummaryRow("Should be in the pot", money(pot.shouldHoldNow.coerceAtLeast(0.0)), emphasis = true)
        if (pot.unpaidCount > 0) {
            Spacer(Modifier.height(6.dp))
            SummaryRow(
                if (pot.unpaidCount == 1) "To add when 1 unpaid invoice is paid" else "To add when ${pot.unpaidCount} unpaid invoices are paid",
                money(pot.waitingOnUnpaid),
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = "$pct% of each paid invoice" + (if (fullInvoice) "" else "'s profit after job expenses") +
                ", kept as a buffer for your tax bill and payments on account. Change it in Settings → Tax.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** The running tax pot for the current UK self-assessment year (6 April - 5 April). */
@Composable
private fun TaxPotBand(
    ratePercent: Double,
    invoices: List<Invoice>,
    visits: List<Visit>,
    today: LocalDate,
) {
    val pot = remember(invoices, ratePercent, today) { taxSetAside(invoices, ratePercent, today) }
    val estimate = remember(invoices, visits, today) {
        estimateSelfAssessmentTax(estimatedTaxYearProfit(invoices, visits, today))
    }
    val year = remember(today) { ukTaxYearContaining(today) }
    if (ratePercent <= 0.0) {
        JwCard(modifier = Modifier.fillMaxWidth()) {
            SectionLabel("Income tax")
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Set your tax rate in Settings → Tax and this card will show what " +
                    "to put aside and an estimated HMRC bill.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }
    JwCard(modifier = Modifier.fillMaxWidth()) {
        SectionLabel("Tax to set aside · ${ukTaxYearLabel(year)}")
        Spacer(Modifier.height(4.dp))
        Text(
            text = money(pot),
            style = MaterialTheme.typography.headlineMedium,
        )
        Text(
            text = "${if (ratePercent % 1.0 == 0.0) ratePercent.toInt() else ratePercent}% " +
                "of invoiced this tax year",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        HorizontalDivider()
        val detail = if (estimate.profit <= SelfAssessment.PERSONAL_ALLOWANCE) {
            "Under the £12,570 allowance so far — no income tax or Class 4 on this profit."
        } else {
            "Income tax ${money(estimate.incomeTax)} + Class 4 NICs ${money(estimate.class4)} " +
                "after the £12,570 allowance."
        }
        SummaryRow("Estimated HMRC bill", "~${money(estimate.total)}")
        SummaryRow(
            "Net after tax",
            money((estimate.profit - estimate.total).coerceAtLeast(0.0)),
            emphasis = true,
        )
        Text(
            text = detail,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** The little weather beside Home's date: an icon for the sky and the day's high. */
@Composable
private fun TodayWeather(day: uk.co.jwgardenservices.crm.domain.DayRain?) {
    val sky = uk.co.jwgardenservices.crm.domain.skyFor(day?.weatherCode) ?: return
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val (icon, label) = when (sky) {
        uk.co.jwgardenservices.crm.domain.Sky.Clear -> androidx.compose.material.icons.Icons.Outlined.WbSunny to "Sunny"
        uk.co.jwgardenservices.crm.domain.Sky.PartCloud -> androidx.compose.material.icons.Icons.Outlined.WbCloudy to "Partly cloudy"
        uk.co.jwgardenservices.crm.domain.Sky.Cloud -> androidx.compose.material.icons.Icons.Outlined.Cloud to "Cloudy"
        uk.co.jwgardenservices.crm.domain.Sky.Fog -> androidx.compose.material.icons.Icons.Outlined.Cloud to "Foggy"
        uk.co.jwgardenservices.crm.domain.Sky.Rain -> androidx.compose.material.icons.Icons.Outlined.Umbrella to "Rain"
        uk.co.jwgardenservices.crm.domain.Sky.Snow -> androidx.compose.material.icons.Icons.Outlined.AcUnit to "Snow"
        uk.co.jwgardenservices.crm.domain.Sky.Storm -> androidx.compose.material.icons.Icons.Outlined.Thunderstorm to "Thunderstorms"
    }
    Text(" · ", style = MaterialTheme.typography.bodySmall, color = muted)
    Icon(
        icon,
        contentDescription = label,
        tint = if (sky == uk.co.jwgardenservices.crm.domain.Sky.Clear) JwTheme.colors.peach else muted,
        modifier = Modifier.size(15.dp),
    )
    day?.highC?.let {
        Text(" ${it}°C", style = MaterialTheme.typography.bodySmall, color = muted)
    }
}

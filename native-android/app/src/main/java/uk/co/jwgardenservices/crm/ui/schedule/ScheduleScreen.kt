package uk.co.jwgardenservices.crm.ui.schedule

import uk.co.jwgardenservices.crm.ui.common.friendly
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.outlined.WaterDrop
import uk.co.jwgardenservices.crm.domain.RainPlan
import uk.co.jwgardenservices.crm.domain.DayRain
import uk.co.jwgardenservices.crm.data.weather.RainForecast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.outlined.EventRepeat
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.automirrored.outlined.Assignment
import androidx.compose.material.icons.outlined.EventAvailable
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Navigation
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.widget.Toast
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.TemporalAdjusters
import kotlinx.coroutines.launch
import uk.co.jwgardenservices.crm.ui.common.JwAlertDialog
import uk.co.jwgardenservices.crm.data.model.Client
import uk.co.jwgardenservices.crm.data.model.JobDraft
import uk.co.jwgardenservices.crm.data.model.ScheduledJob
import uk.co.jwgardenservices.crm.data.model.Visit
import uk.co.jwgardenservices.crm.data.model.VisitDraft
import uk.co.jwgardenservices.crm.voice.CalendarEvent
import uk.co.jwgardenservices.crm.voice.CalendarSync
import uk.co.jwgardenservices.crm.voice.CalendarTag
import uk.co.jwgardenservices.crm.domain.editableVisits
import uk.co.jwgardenservices.crm.domain.formatDayMonth
import uk.co.jwgardenservices.crm.domain.formatDayMonthYear
import uk.co.jwgardenservices.crm.domain.formatTime
import uk.co.jwgardenservices.crm.domain.formatWeekday
import uk.co.jwgardenservices.crm.domain.hoursLabel
import uk.co.jwgardenservices.crm.domain.localDate
import uk.co.jwgardenservices.crm.domain.money
import uk.co.jwgardenservices.crm.domain.moneyCompact
import uk.co.jwgardenservices.crm.domain.monthlyRunningCosts
import uk.co.jwgardenservices.crm.domain.parseDate
import uk.co.jwgardenservices.crm.domain.parseTimestamp
import uk.co.jwgardenservices.crm.domain.priceVisit
import uk.co.jwgardenservices.crm.domain.rotaWeekTotals
import uk.co.jwgardenservices.crm.domain.todayIso
import uk.co.jwgardenservices.crm.ui.CrmViewModel
import uk.co.jwgardenservices.crm.ui.common.EmptyState
import uk.co.jwgardenservices.crm.ui.common.ErrorState
import uk.co.jwgardenservices.crm.ui.common.GoldFab
import uk.co.jwgardenservices.crm.ui.common.LoadingState
import uk.co.jwgardenservices.crm.ui.common.ShareText
import uk.co.jwgardenservices.crm.ui.common.StatusChip
import uk.co.jwgardenservices.crm.ui.theme.JwTheme
import uk.co.jwgardenservices.crm.ui.theme.JwTokens
import uk.co.jwgardenservices.crm.voice.VoiceLines
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import uk.co.jwgardenservices.crm.ui.common.CompactScreenHeader
import uk.co.jwgardenservices.crm.ui.common.ForestCard
import uk.co.jwgardenservices.crm.ui.common.ForestFigure
import uk.co.jwgardenservices.crm.ui.common.HeaderStepper
import uk.co.jwgardenservices.crm.ui.common.JwCard
import uk.co.jwgardenservices.crm.ui.common.PillStyle
import uk.co.jwgardenservices.crm.ui.common.PillButton
import uk.co.jwgardenservices.crm.ui.common.SectionLabel
import uk.co.jwgardenservices.crm.ui.common.SegmentedPillTabs


private enum class RotaView(val label: String) {
    Week("Week"),
    Month("Month"),
    List("List"),
}

@Composable
fun ScheduleScreen(viewModel: CrmViewModel, isStaff: Boolean) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val today = LocalDate.now()
    var rotaView by remember { mutableStateOf(RotaView.Week) }
    var weekCursor by remember { mutableStateOf(today) }
    var recurringOnly by remember { mutableStateOf(false) }
    var hideMoney by remember { mutableStateOf(false) }
    var selectedDay by remember { mutableStateOf(LocalDate.now()) }
    // The week view's tapped day: its jobs listed under the board. Null = the whole week.
    var focusDay by remember { mutableStateOf<LocalDate?>(null) }
    // Tapping a day in the calendar focuses the agenda on just that day;
    // null shows the running round again.
    var focusedDay by remember { mutableStateOf<LocalDate?>(null) }

    val days = remember(selectedDay, focusedDay) {
        focusedDay?.let { listOf(it) }
            ?: (0..20).map { selectedDay.plusDays(it.toLong()) }
    }
    val jobsByDay: Map<LocalDate, List<ScheduledJob>> = remember(state.jobs) {
        state.jobs
            .filter { it.status != "cancelled" }
            .mapNotNull { job ->
                parseTimestamp(job.startsAt)?.localDate()?.let { day -> day to job }
            }
            .groupBy({ it.first }, { it.second })
    }
    val clientNames = remember(state.clients) { state.clients.associate { it.id to it.name } }
    val claimedVisitIds = remember(state.jobs) {
        state.jobs.mapNotNull { it.visitId }.toSet()
    }

    // Google/device calendars, read live. Business events keep their titles;
    // personal ones only appear as blocked time.
    val calendarContext = LocalContext.current
    val calendarTags by CalendarSync.tagsFlow(calendarContext)
        .collectAsStateWithLifecycle(initialValue = emptyMap())
    var calendarEvents by remember { mutableStateOf<List<CalendarEvent>>(emptyList()) }
    // Re-read when the day changes or a calendar is tagged in Settings.
    LaunchedEffect(selectedDay, focusedDay, calendarTags) {
        val from = focusedDay ?: selectedDay
        calendarEvents = if (CalendarSync.hasPermission(calendarContext)) {
            runCatching { CalendarSync.events(calendarContext, from, from.plusDays(20)) }
                .getOrDefault(emptyList())
        } else {
            emptyList()
        }
    }
    val eventsByDay: Map<LocalDate, List<CalendarEvent>> = remember(calendarEvents) {
        calendarEvents
            .groupBy { it.start.localDate() }
            .mapValues { (_, events) -> events.sortedBy { it.start } }
    }
    val hasAny = jobsByDay.values.any { it.isNotEmpty() } ||
        eventsByDay.values.any { it.isNotEmpty() }

    val weekStart = weekCursor.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    val weekDays = (0..6).map { weekStart.plusDays(it.toLong()) }
    val rainContext = androidx.compose.ui.platform.LocalContext.current
    val rain by RainForecast.days.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { RainForecast.refresh(rainContext) }
    var rainDay by remember { mutableStateOf<LocalDate?>(null) }
    val weekJobs = state.jobs.filter { job ->
        job.status != "cancelled" &&
            parseTimestamp(job.startsAt)?.localDate()?.let {
                !it.isBefore(weekStart) && !it.isAfter(weekStart.plusDays(6))
            } == true
    }
    val labourRate = state.settings?.labourRate ?: 0.0
    val weeklyOverheads = state.runningCosts.monthlyRunningCosts() * 12.0 / 52.0
    val totals = remember(
        weekStart,
        state.visits,
        state.jobs,
        state.clients,
        labourRate,
        weeklyOverheads,
    ) {
        rotaWeekTotals(
            weekStart = weekStart,
            weekEnd = weekStart.plusDays(6),
            visits = state.visits,
            jobs = state.jobs,
            clients = state.clients,
            labourRate = labourRate,
            weeklyOverheads = weeklyOverheads,
        )
    }
    val weekIncome = totals.income
    val weekMaterials = totals.materials
    val weekHours = weekJobs.sumOf { it.durationMinutes / 60.0 }
    val weekLabour = totals.labour
    val weekOverheads = totals.overheads
    val weekNet = totals.net
    val weekSummary = weekJobs
        .groupBy { it.clientId }
        .map { (clientId, jobs) ->
            Triple(
                clientNames[clientId] ?: "Client",
                jobs.mapNotNull { parseTimestamp(it.startsAt)?.localDate() }.distinct().size,
                jobs.sumOf { it.durationMinutes } / 60.0,
            )
        }
        .sortedByDescending { it.third }
    val weekWorkedDays = weekJobs
        .mapNotNull { parseTimestamp(it.startsAt)?.localDate() }
        .distinct()
        .size

    val agendaDays = when (rotaView) {
        RotaView.Month -> focusedDay?.let { listOf(it) } ?: days
        RotaView.List -> days
        RotaView.Week -> emptyList()
    }
    var monthCursor by remember { mutableStateOf(YearMonth.now()) }
    val rangeLabel = when (rotaView) {
        RotaView.Week -> "Week of ${weekStart.formatDayMonth()} – " +
            "${weekStart.plusDays(6).formatDayMonth()}"
        RotaView.Month -> monthCursor.format(
            java.time.format.DateTimeFormatter.ofPattern("MMMM yyyy", java.util.Locale.UK),
        )
        RotaView.List -> "Next three weeks"
    }

    var booking by remember { mutableStateOf(false) }
    var bookingDate by remember { mutableStateOf<LocalDate?>(null) }
    var editing by remember { mutableStateOf<ScheduledJob?>(null) }
    var completing by remember { mutableStateOf<ScheduledJob?>(null) }
    var seriesJob by remember { mutableStateOf<ScheduledJob?>(null) }
    var movingJob by remember { mutableStateOf<ScheduledJob?>(null) }
    var pendingSeriesMove by remember { mutableStateOf<Pair<ScheduledJob, LocalDate>?>(null) }
    var sheetJob by remember { mutableStateOf<ScheduledJob?>(null) }
    // Home's "Job sheet" button: open that job's sheet as soon as it is known.
    val askedJobId by uk.co.jwgardenservices.crm.ui.main.PendingNavigation.openJobSheet.collectAsStateWithLifecycle()
    LaunchedEffect(askedJobId, state.jobs) {
        val id = askedJobId ?: return@LaunchedEffect
        state.jobs.firstOrNull { it.id == id }?.let { job ->
            sheetJob = job
            uk.co.jwgardenservices.crm.ui.main.PendingNavigation.openJobSheet.value = null
        }
    }
    // A run's earlier visits to mark done together.
    var markingRun by remember { mutableStateOf<ScheduledJob?>(null) }
    fun pastUnmarked(job: ScheduledJob): List<ScheduledJob> {
        val now = java.time.Instant.now()
        return state.jobs.filter { other ->
            other.seriesId == job.seriesId && other.status == "scheduled" &&
                parseTimestamp(other.startsAt)?.isBefore(now) == true
        }.sortedBy { it.startsAt }
    }
    var saveError by remember { mutableStateOf<String?>(null) }
    var route by remember { mutableStateOf<Pair<String, List<RouteStop>>?>(null) }
    val listState = rememberLazyListState()
    val appContext = LocalContext.current

    fun moveSingle(job: ScheduledJob, day: LocalDate) {
        val starts = parseTimestamp(job.startsAt) ?: return
        scope.launch {
            try {
                viewModel.saveJob(
                    JobDraft(
                        id = job.id,
                        clientId = job.clientId,
                        date = day.toString(),
                        time = starts.formatTime(),
                        durationMinutes = job.durationMinutes,
                        notes = job.notes,
                    ),
                )
                Toast.makeText(
                    appContext,
                    "Moved to ${day.formatDayMonth()}",
                    Toast.LENGTH_SHORT,
                ).show()
            } catch (error: Exception) {
                Toast.makeText(
                    appContext,
                    error.friendly("Could not move the job"),
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    fun moveJobTo(job: ScheduledJob, day: LocalDate) {
        // Part of a repeating run? Ask before carrying the rest of the run with it.
        if (job.seriesId != null) {
            pendingSeriesMove = job to day
            return
        }
        moveSingle(job, day)
    }

    fun closeDialogs() {
        booking = false
        bookingDate = null
        editing = null
        completing = null
        seriesJob = null
        movingJob = null
        pendingSeriesMove = null
        sheetJob = null
        saveError = null
    }

    if (state.loading) {
        Column(Modifier.fillMaxSize()) {
            CompactScreenHeader(title = "Rota", subtitle = "Plan the round")
            LoadingState(modifier = Modifier.padding(horizontal = JwTokens.screenPadding))
        }
        return
    }

    Box(modifier = Modifier.fillMaxSize()) {
    Column(modifier = Modifier.fillMaxSize()) {
    CompactScreenHeader(
        title = "Rota",
        subtitle = rangeLabel,
        actions = {
            HeaderStepper(
                label = "Today",
                onPrevious = {
                    when (rotaView) {
                        RotaView.Week -> weekCursor = weekCursor.minusWeeks(1)
                        RotaView.Month -> monthCursor = monthCursor.minusMonths(1)
                        RotaView.List -> selectedDay = selectedDay.minusWeeks(1)
                    }
                },
                onLabel = {
                    selectedDay = today
                    weekCursor = today
                    monthCursor = YearMonth.now()
                    focusedDay = if (rotaView == RotaView.Month) today else null
                },
                onNext = {
                    when (rotaView) {
                        RotaView.Week -> weekCursor = weekCursor.plusWeeks(1)
                        RotaView.Month -> monthCursor = monthCursor.plusMonths(1)
                        RotaView.List -> selectedDay = selectedDay.plusWeeks(1)
                    }
                },
            )
        },
    )
    LazyColumn(
        state = listState,
        modifier = Modifier
            .weight(1f)
            .fillMaxWidth(),
        contentPadding = PaddingValues(
            start = JwTokens.screenPadding,
            end = JwTokens.screenPadding,
            top = 4.dp,
            bottom = 88.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(JwTokens.sectionGap),
    ) {
        item {
            RotaUtilities(
                recurringOnly = recurringOnly,
                hideMoney = hideMoney,
                onRecurring = { recurringOnly = !recurringOnly },
                onShare = {
                    val text = buildString {
                        appendLine("Rota — $rangeLabel")
                        weekDays.forEach { day ->
                            val jobs = jobsByDay[day].orEmpty().sortedBy { it.startsAt }
                            if (jobs.isNotEmpty()) {
                                appendLine(
                                    day.formatDayMonth() + ": " + jobs.joinToString("; ") { job ->
                                        val start = parseTimestamp(job.startsAt)?.formatTime() ?: "—"
                                        "${clientNames[job.clientId] ?: "Client"} $start"
                                    },
                                )
                            }
                        }
                    }
                    ShareText.share(appContext, text, "Share schedule")
                },
                onHideMoney = { hideMoney = !hideMoney },
            )
        }

        item {
            RotaViewTabs(
                view = rotaView,
                onView = { next ->
                    rotaView = next
                    focusedDay = if (next == RotaView.Month) selectedDay else null
                    if (next == RotaView.Week) weekCursor = selectedDay
                },
            )
        }

        if (rotaView == RotaView.Week) {
            item {
                WeekTotals(
                    income = weekIncome,
                    labour = weekLabour,
                    overheads = weekOverheads,
                    net = weekNet,
                    materials = weekMaterials,
                    hideMoney = hideMoney,
                    done = totals.visitIncome,
                    booked = totals.scheduledIncome,
                )
            }
            if (!isStaff) {
                // The first wet day this week (from today) with work booked, and the
                // first dry day after it in the forecast.
                val wet = weekDays.firstOrNull { day ->
                    !day.isBefore(today) && RainPlan.isWet(rain[day]) &&
                        jobsByDay[day].orEmpty().any { it.status == "scheduled" }
                }
                val dry = wet?.let { RainPlan.nextDryDay(it, rain) }
                if (wet != null) {
                    item {
                        RainBanner(
                            day = wet,
                            rain = rain.getValue(wet),
                            jobCount = jobsByDay[wet].orEmpty().count { it.status == "scheduled" },
                            moveTo = dry,
                            today = today,
                            onMove = { rainDay = wet },
                        )
                    }
                } else {
                    // Visits already moved off a wet day whose clients still need telling.
                    val left = rainDaysLeftToTell(rainContext, (0..13).map { today.minusDays(7).plusDays(it.toLong()) })
                    left.firstOrNull()?.let { day ->
                        item {
                            JwCard(modifier = Modifier.fillMaxWidth()) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        "Rain day ${day.formatDayMonth()}: some clients not told yet",
                                        modifier = Modifier.weight(1f),
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    PillButton(label = "Open list", onClick = { rainDay = day }, style = PillStyle.Forest)
                                }
                            }
                        }
                    }
                }
            }
            // A day strip, the chosen day in full, then the rest of the week.
            val shownDay = focusDay?.takeIf { it in weekDays } ?: today.takeIf { it in weekDays } ?: weekDays.first()
            item {
                WeekStrip(
                    days = weekDays,
                    jobsByDay = jobsByDay.mapValues { (_, list) -> list.filter { !recurringOnly || it.seriesId != null } },
                    rain = rain,
                    today = today,
                    selected = shownDay,
                    onSelect = { focusDay = it },
                )
            }
            item {
                val shownJobs = jobsByDay[shownDay].orEmpty().filter { !recurringOnly || it.seriesId != null }
                val shownStops = shownJobs.filter { it.status != "cancelled" }.sortedBy { it.startsAt }.map { job ->
                    val client = state.clients.firstOrNull { it.id == job.clientId }
                    RouteStop(
                        time = parseTimestamp(job.startsAt),
                        client = client?.name ?: clientNames[job.clientId] ?: "Client",
                        address = client?.address,
                        phone = client?.phone,
                    )
                }
                DayAgenda(
                    day = shownDay,
                    today = today,
                    jobs = shownJobs,
                    clients = state.clients,
                    wet = RainPlan.isWet(rain[shownDay]),
                    isStaff = isStaff,
                    hideMoney = hideMoney,
                    onRoute = if (shownStops.any { !it.address.isNullOrBlank() }) ({
                        route = shownDay.formatDayMonthYear() to shownStops
                    }) else null,
                    onOpenJob = { sheetJob = it },
                    onMarkDone = { job ->
                        saveError = null
                        completing = job
                    },
                    onAdd = { d ->
                        saveError = null
                        bookingDate = d
                        booking = true
                    },
                )
            }
            item {
                LaterThisWeek(
                    days = weekDays.filter { it != shownDay && !it.isBefore(minOf(today, shownDay)) },
                    jobsByDay = jobsByDay.mapValues { (_, list) -> list.filter { !recurringOnly || it.seriesId != null } },
                    clients = state.clients,
                    onSelectDay = { focusDay = it },
                )
            }
            // Working alone, a staff summary is a list of one: shown once there is a team.
            if (state.team.isNotEmpty()) item {
                StaffSummary(
                    staffNames = state.team.mapNotNull {
                        it.name?.takeIf { name -> name.isNotBlank() } ?: it.email
                    },
                    ownerName = VoiceLines.OWNER_NAME,
                    days = weekWorkedDays,
                    hours = weekHours,
                )
            }
            return@LazyColumn
        }

        if (rotaView == RotaView.Month) {
            item {
                MonthCalendar(
                    jobs = jobsByDay,
                    calendarEventDays = eventsByDay.mapValues { (_, events) -> events.size },
                    month = monthCursor,
                    selectedDay = selectedDay,
                    onMonthChange = { monthCursor = it },
                    onSelectDay = { day ->
                        selectedDay = day
                        focusedDay = day
                        monthCursor = YearMonth.from(day)
                        scope.launch { listState.animateScrollToItem(2) }
                    },
                    canDrag = !isStaff,
                    clientName = { id -> clientNames[id] ?: "Client" },
                    onMove = { job, day -> moveJobTo(job, day) },
                )
            }
        }

        val focused = focusedDay
        if (focused != null && rotaView == RotaView.Month) {
            item {
                TextButton(onClick = { focusedDay = null }) {
                    Text("Showing ${focused.formatDayMonth()} — show the whole round")
                }
            }
        }

        if (state.error != null) {
            item { ErrorState(state.error!!, viewModel::refresh) }
        }

        if (state.clients.isEmpty()) {
            item {
                EmptyState(
                    icon = Icons.Outlined.EventAvailable,
                    title = if (isStaff) "No clients yet" else "Add a client first",
                    body = if (isStaff) {
                        "Your employer's clients will appear here once they are added."
                    } else {
                        "A job belongs to a client, so add one from the Clients tab and then book it here."
                    },
                )
            }
            return@LazyColumn
        }

        if (!hasAny) {
            item {
                EmptyState(
                    icon = Icons.Outlined.EventAvailable,
                    title = "Nothing booked",
                    body = when {
                        !CalendarSync.hasPermission(calendarContext) ->
                            "Allow calendar access in Settings → Google Calendar to show " +
                                "Google events here. Jobs booked in the app still appear."
                        calendarTags.values.none { it != CalendarTag.Ignore } ->
                            "Calendar access is on, but no calendar is tagged yet. In Settings " +
                                "→ Google Calendar set yours to Mixed (Personal: prefix)."
                        else -> "Book the first job with the button above. Repeating runs go on " +
                            "the calendar all at once."
                    },
                )
            }
        }

        // Month and List: a card per day, the same as the Week view's day.
        agendaDays.forEach { day ->
            val jobs = jobsByDay[day].orEmpty().sortedBy { it.startsAt }
            val events = eventsByDay[day].orEmpty()
            if (day == selectedDay || jobs.isNotEmpty() || events.isNotEmpty()) {
                val stops = jobs.map { job ->
                    val client = state.clients.firstOrNull { it.id == job.clientId }
                    RouteStop(
                        time = parseTimestamp(job.startsAt),
                        client = client?.name ?: clientNames[job.clientId] ?: "Client",
                        address = client?.address,
                        phone = client?.phone,
                    )
                }
                item(key = "day-$day") {
                    DayAgenda(
                        day = day,
                        today = today,
                        jobs = jobs,
                        clients = state.clients,
                        wet = RainPlan.isWet(rain[day]),
                        isStaff = isStaff,
                        onOpenJob = { sheetJob = it },
                        onMarkDone = { job ->
                            saveError = null
                            completing = job
                        },
                        onAdd = { d ->
                            saveError = null
                            bookingDate = d
                            booking = true
                        },
                        extra = if (events.isEmpty()) null else ({
                            events.forEach { CalendarEventRow(it) }
                        }),
                        onRoute = if (stops.any { !it.address.isNullOrBlank() }) ({
                            route = day.formatDayMonthYear() to stops
                        }) else null,
                        // Month and List have the + button in the corner.
                        showAdd = false,
                        hideMoney = hideMoney,
                    )
                }
            }
        }
    }
    }

    // The week view has a + under every day; a second add button there was the same thing twice.
    if (!isStaff && rotaView != RotaView.Week) {
        GoldFab(
            onClick = {
                saveError = null
                bookingDate = today
                booking = true
            },
            contentDescription = "Add a job",
            icon = Icons.Outlined.Add,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(JwTokens.fabMargin),
        )
    }
    }

    route?.let { (title, stops) ->
        RouteDialog(
            title = "Route for $title",
            stops = stops,
            onDismiss = { route = null },
        )
    }

    if (booking) {
        JobEditorDialog(
            settings = state.settings,
            existing = null,
            defaultDate = bookingDate,
            clients = state.clients,
            jobs = state.jobs,
            onCreateClient = { draft -> viewModel.addClientForBooking(draft) },
            saving = state.saving,
            errorMessage = saveError,
            onDismiss = { if (!state.saving) closeDialogs() },
            onSave = { draft ->
                scope.launch {
                    saveError = null
                    try {
                        viewModel.saveJob(draft)
                        closeDialogs()
                    } catch (error: Exception) {
                        saveError = error.friendly("Could not book the job")
                    }
                }
            },
            onBookSeries = { draft ->
                scope.launch {
                    saveError = null
                    try {
                        viewModel.bookSeries(draft)
                        closeDialogs()
                    } catch (error: Exception) {
                        saveError = error.friendly("Could not book the run")
                    }
                }
            },
            onDelete = null,
        )
    }

    editing?.let { job ->
        JobEditorDialog(
            settings = state.settings,
            existing = job,
            clients = state.clients,
            saving = state.saving,
            errorMessage = saveError,
            onDismiss = { if (!state.saving) closeDialogs() },
            onSave = { draft ->
                scope.launch {
                    saveError = null
                    try {
                        viewModel.saveJob(draft)
                        closeDialogs()
                    } catch (error: Exception) {
                        saveError = error.friendly("Could not save the job")
                    }
                }
            },
            onBookSeries = {},
            onEditSeries = {
                editing = null
                saveError = null
                seriesJob = job
            },
            onSaveRun = job.seriesId?.let { seriesId ->
                { time: String, minutes: Int, notes: String?, weekday: java.time.DayOfWeek? ->
                    scope.launch {
                        saveError = null
                        try {
                            // One change: a new day (if any) plus time, length and notes.
                            viewModel.editSeries(
                                uk.co.jwgardenservices.crm.data.model.SeriesEditInput(
                                    seriesId = seriesId, startTime = time, frequency = null,
                                    durationMinutes = minutes, notes = notes,
                                    weekday = weekday, alsoRetime = weekday != null,
                                ),
                            )
                            closeDialogs()
                            android.widget.Toast.makeText(calendarContext, "Run updated", android.widget.Toast.LENGTH_SHORT).show()
                        } catch (error: Exception) {
                            saveError = error.friendly("Could not change the run")
                        }
                    }
                }
            },
            onDelete = { wholeSeries ->
                scope.launch {
                    saveError = null
                    try {
                        viewModel.deleteJob(
                            id = job.id,
                            wholeSeriesId = if (wholeSeries) job.seriesId else null,
                        )
                        closeDialogs()
                    } catch (error: Exception) {
                        saveError = error.friendly("Could not delete the job")
                    }
                }
            },
        )
    }

    completing?.let { job ->
        val jobDay = parseTimestamp(job.startsAt)?.localDate()?.toString()
        val alreadyLogged = jobDay?.let { day ->
            state.visits.firstOrNull {
                it.clientId == job.clientId && it.visitDate == day && it.id !in claimedVisitIds
            }
        }
        CompleteJobDialog(
            job = job,
            client = if (isStaff) null else state.clients.find { it.id == job.clientId },
            clientName = clientNames[job.clientId] ?: "Client",
            isStaff = isStaff,
            alreadyLogged = if (isStaff) null else alreadyLogged,
            saving = state.saving,
            errorMessage = saveError,
            onDismiss = { if (!state.saving) closeDialogs() },
            onUseLogged = {
                alreadyLogged?.let { visit ->
                    scope.launch {
                        saveError = null
                        try {
                            viewModel.completeJobWithVisit(job.id, visit.id)
                            closeDialogs()
                        } catch (error: Exception) {
                            saveError = error.friendly("Could not complete the job")
                        }
                    }
                }
            },
            onComplete = { hours, materials, materialsNote, description, missed, amount, nextTime ->
                if (isStaff) {
                    scope.launch {
                        saveError = null
                        try {
                            viewModel.staffCompleteJob(job.id, hours, description)
                            closeDialogs()
                        } catch (error: Exception) {
                            saveError = error.friendly("Could not complete the job")
                        }
                    }
                } else {
                    jobDay?.let { day ->
                        scope.launch {
                            saveError = null
                            try {
                                viewModel.saveVisit(
                                    VisitDraft(
                                        clientId = job.clientId,
                                        visitDate = day,
                                        hours = hours,
                                        materialsCost = materials,
                                        materialsNote = materialsNote,
                                        description = description,
                                        amount = amount,
                                        missed = missed,
                                        completesJobId = job.id,
                                        jobOutcome = if (missed) "missed" else "done",
                                    ),
                                )
                                val nextOn = nextTime?.let {
                                    runCatching { viewModel.noteForNextVisit(job.clientId, it) }.getOrNull()
                                }
                                uk.co.jwgardenservices.crm.ui.dashboard.savedMessage(
                                    calendarContext,
                                    offline = state.offline,
                                    nextTime = nextTime,
                                    nextOn = nextOn,
                                )
                                closeDialogs()
                            } catch (error: Exception) {
                                saveError = error.friendly("Could not complete the job")
                            }
                        }
                    }
                }
            },
        )
    }

    rainDay?.let { wet ->
        RainRebookDialog(
            wet = wet,
            jobs = state.jobs,
            clients = state.clients,
            forecast = rain,
            saving = state.saving,
            saveJob = { viewModel.saveJob(it) },
            onClose = { rainDay = null },
        )
    }

    sheetJob?.let { job ->
        JobSheetDialog(
            job = job,
            clientName = clientNames[job.clientId] ?: "Client",
            clientPhone = state.clients.firstOrNull { it.id == job.clientId }?.phone,
            clientAddress = state.clients.firstOrNull { it.id == job.clientId }?.address,
            viewModel = viewModel,
            onClose = { sheetJob = null },
            onMarkDone = {
                sheetJob = null
                saveError = null
                completing = job
            },
            onMove = if (isStaff) null else ({
                sheetJob = null
                saveError = null
                movingJob = job
            }),
            onEdit = if (isStaff) null else ({
                sheetJob = null
                saveError = null
                editing = job
            }),
            pastUnmarkedInRun = if (isStaff || job.seriesId == null) 0 else pastUnmarked(job).size,
            onMarkRunDone = if (isStaff || job.seriesId == null) null else ({
                sheetJob = null
                saveError = null
                markingRun = job
            }),
        )
    }

    markingRun?.let { job ->
        val client = state.clients.firstOrNull { it.id == job.clientId }
        if (client == null) {
            markingRun = null
        } else {
            MarkRunDoneDialog(
                client = client,
                jobs = pastUnmarked(job),
                saving = state.saving,
                errorMessage = saveError,
                alreadyLogged = pastUnmarked(job).filter { past ->
                    val day = parseTimestamp(past.startsAt)?.localDate()?.toString()
                    state.visits.any { it.clientId == past.clientId && it.visitDate == day && !it.missed }
                }.map { it.id }.toSet(),
                onDismiss = { if (!state.saving) markingRun = null },
                onConfirm = { picks ->
                    scope.launch {
                        saveError = null
                        try {
                            val source = uk.co.jwgardenservices.crm.domain.BillingSource(client.billingMode, client.hourlyRate, client.fixedPrice)
                            picks.forEach { (past, hours) ->
                                val day = parseTimestamp(past.startsAt)?.localDate()?.toString() ?: return@forEach
                                viewModel.saveVisit(
                                    VisitDraft(
                                        clientId = past.clientId,
                                        visitDate = day,
                                        hours = hours,
                                        materialsCost = 0.0,
                                        materialsNote = null,
                                        description = past.notes,
                                        amount = uk.co.jwgardenservices.crm.domain.priceVisit(source, hours, 0.0),
                                        missed = false,
                                        completesJobId = past.id,
                                        jobOutcome = "done",
                                    ),
                                )
                            }
                            markingRun = null
                            android.widget.Toast.makeText(
                                calendarContext,
                                "${picks.size} ${if (picks.size == 1) "visit" else "visits"} marked done — ready to bill",
                                android.widget.Toast.LENGTH_SHORT,
                            ).show()
                        } catch (error: Exception) {
                            saveError = error.friendly("Could not mark them done")
                        }
                    }
                },
            )
        }
    }

    movingJob?.let { job ->
        MoveJobDialog(
            job = job,
            clientName = clientNames[job.clientId] ?: "Client",
            settings = state.settings,
            client = state.clients.find { it.id == job.clientId },
            saving = state.saving,
            errorMessage = saveError,
            onMoveRun = job.seriesId?.let { seriesId ->
                { day: java.time.LocalDate, time: String ->
                    scope.launch {
                        saveError = null
                        try {
                            val from = parseTimestamp(job.startsAt)
                            val move = uk.co.jwgardenservices.crm.domain.RotaBooking.runMove(
                                from?.localDate() ?: day, from?.formatTime() ?: time, day, time,
                            )
                            viewModel.editSeries(
                                uk.co.jwgardenservices.crm.data.model.SeriesEditInput(
                                    seriesId = seriesId,
                                    startTime = time,
                                    frequency = null,
                                    durationMinutes = job.durationMinutes,
                                    notes = job.notes,
                                    weekday = move.weekday,
                                    alsoRetime = move.weekday != null,
                                ),
                            )
                            movingJob = null
                            val dayName = day.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.UK)
                            android.widget.Toast.makeText(
                                calendarContext,
                                "All future visits moved to ${dayName}s at $time",
                                android.widget.Toast.LENGTH_SHORT,
                            ).show()
                        } catch (error: Exception) {
                            saveError = error.friendly("Could not move the run")
                        }
                    }
                }
            },
            onDismiss = {
                if (!state.saving) {
                    movingJob = null
                    saveError = null
                }
            },
            onMove = { date, time ->
                scope.launch {
                    saveError = null
                    try {
                        viewModel.saveJob(
                            JobDraft(
                                id = job.id,
                                clientId = job.clientId,
                                date = date,
                                time = time,
                                durationMinutes = job.durationMinutes,
                                notes = job.notes,
                            ),
                        )
                        movingJob = null
                    } catch (error: Exception) {
                        saveError = error.friendly("Could not move the job")
                    }
                }
            },
        )
    }

    pendingSeriesMove?.let { (job, day) ->
        val currentDay = parseTimestamp(job.startsAt)?.localDate()?.formatDayMonth() ?: "this visit"
        JwAlertDialog(
            onDismissRequest = { pendingSeriesMove = null },
            title = { Text("Move the whole run?") },
            text = {
                Text(
                    "This visit on $currentDay is part of a repeating run. Move just this visit, " +
                        "or this visit and every future one in the run? Done and past visits are left alone.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingSeriesMove = null
                        scope.launch {
                            try {
                                viewModel.moveSeriesFrom(job.id, day)
                                Toast.makeText(
                                    appContext,
                                    "Run moved to ${day.formatDayMonth()}",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            } catch (error: Exception) {
                                Toast.makeText(
                                    appContext,
                                    error.friendly("Could not move the run"),
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        }
                    },
                ) { Text("This and future") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        pendingSeriesMove = null
                        moveSingle(job, day)
                    }) { Text("Just this one") }
                    TextButton(onClick = { pendingSeriesMove = null }) { Text("Cancel") }
                }
            },
        )
    }

    seriesJob?.let { job ->
        SeriesDialog(
            job = job,
            jobs = state.jobs.filter { it.seriesId == job.seriesId },
            saving = state.saving,
            errorMessage = saveError,
            onDismiss = {
                if (!state.saving) {
                    seriesJob = null
                    saveError = null
                }
            },
            onSave = { input ->
                scope.launch {
                    saveError = null
                    try {
                        viewModel.editSeries(input)
                        seriesJob = null
                    } catch (error: Exception) {
                        saveError = error.friendly("Could not update the run")
                    }
                }
            },
        )
    }
}

@Composable
private fun RotaUtilities(
    recurringOnly: Boolean,
    hideMoney: Boolean,
    onRecurring: () -> Unit,
    onShare: () -> Unit,
    onHideMoney: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        UtilityLink(
            icon = Icons.Outlined.Repeat,
            label = "Recurring visits",
            active = recurringOnly,
            onClick = onRecurring,
        )
        UtilityLink(
            icon = Icons.Outlined.Share,
            label = "Share schedule",
            onClick = onShare,
        )
        Spacer(Modifier.weight(1f))
        UtilityLink(
            icon = if (hideMoney) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
            label = if (hideMoney) "Show £" else "Hide £",
            active = hideMoney,
            onClick = onHideMoney,
        )
    }
}

@Composable
private fun UtilityLink(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    val colour = if (active) {
        MaterialTheme.colorScheme.onSurface
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(JwTokens.chipRadius))
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(15.dp),
            tint = if (active) JwTheme.colors.brassDeep else colour,
        )
        Spacer(Modifier.width(5.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
            color = colour,
            maxLines = 1,
        )
    }
}

@Composable
private fun RotaViewTabs(view: RotaView, onView: (RotaView) -> Unit) {
    SegmentedPillTabs(
        options = RotaView.entries,
        selected = view,
        onSelect = onView,
        label = { it.label },
    )
}

@Composable
private fun WeekTotals(
    income: Double,
    labour: Double,
    overheads: Double,
    net: Double,
    materials: Double,
    hideMoney: Boolean,
    done: Double = income,
    booked: Double = 0.0,
) {
    fun value(amount: Double): String = if (hideMoney) "•••" else moneyCompact(amount)
    ForestCard(modifier = Modifier.fillMaxWidth()) {
        SectionLabel("Week totals", onForest = true)
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ForestFigure("Income", value(income), Modifier.weight(1f))
            // Nothing paid out means profit equals income: two £0 boxes say nothing.
            if (labour > 0.0) ForestFigure("Labour", value(labour), Modifier.weight(1f))
            if (overheads > 0.0) ForestFigure("Overheads", value(overheads), Modifier.weight(1f))
            if (labour > 0.0 || overheads > 0.0) ForestFigure("Net profit", value(net), Modifier.weight(1f))
        }
        // The split Home shows: logged visits, then jobs booked but not logged yet.
        if (booked > 0.0) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = "${value(done)} done · ${value(booked)} booked",
                style = MaterialTheme.typography.bodySmall,
                color = JwTheme.colors.onForestMuted.copy(alpha = 0.75f),
            )
        }
        if (materials > 0.0) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Overheads include ${if (hideMoney) "materials" else moneyCompact(materials)} logged this week.",
                style = MaterialTheme.typography.bodySmall,
                color = JwTheme.colors.onForestMuted.copy(alpha = 0.62f),
            )
        }
    }
}

/** "Rain on Tue 1 Dec: 80% chance, about 6 mm. 3 jobs booked." with a one-tap move. */
@Composable
private fun RainBanner(
    day: LocalDate,
    rain: DayRain,
    jobCount: Int,
    moveTo: LocalDate?,
    today: LocalDate,
    onMove: () -> Unit,
) {
    val fmt = java.time.format.DateTimeFormatter.ofPattern("EEE d MMM", java.util.Locale.UK)
    val label = when (day) {
        today -> "today"
        today.plusDays(1) -> "tomorrow"
        else -> day.format(fmt)
    }
    JwCard(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.WaterDrop, contentDescription = null, tint = JwTheme.colors.info)
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("Rain $label", style = MaterialTheme.typography.titleSmall)
                Text(
                    text = "${RainPlan.describe(rain)}. $jobCount ${if (jobCount == 1) "job" else "jobs"} booked.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            PillButton(
                label = "Rebook",
                onClick = onMove,
                style = PillStyle.Forest,
            )
        }
    }
}

@Composable
internal fun WeekBoard(
    days: List<LocalDate>,
    jobsByDay: Map<LocalDate, List<ScheduledJob>>,
    today: LocalDate,
    rain: Map<LocalDate, DayRain> = emptyMap(),
    clients: List<Client>,
    clientNames: Map<String, String>,
    isStaff: Boolean,
    recurringOnly: Boolean,
    onOpenJob: (ScheduledJob) -> Unit,
    onAdd: (LocalDate) -> Unit,
    selectedDay: LocalDate? = null,
    onSelectDay: (LocalDate) -> Unit = {},
) {
    // All seven days across the screen at once: each job is a compact tile
    // (time and name); tapping it opens the full details.
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        days.forEach { day ->
            val jobs = jobsByDay[day].orEmpty()
                .filter { !recurringOnly || it.seriesId != null }
                .sortedBy { it.startsAt }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val isToday = day == today
                val selected = day == selectedDay
                // Tap a day to see just that day underneath; tap again for the week.
                Surface(
                    onClick = { onSelectDay(day) },
                    modifier = Modifier.fillMaxWidth(),
                    border = if (selected) androidx.compose.foundation.BorderStroke(2.dp, JwTheme.colors.brass) else null,
                    shape = RoundedCornerShape(JwTokens.smallRadius),
                    color = if (isToday) JwTheme.colors.forest else JwTheme.colors.track,
                    contentColor = if (isToday) {
                        JwTheme.colors.onForestMuted
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                ) {
                    Column(
                        modifier = Modifier.padding(vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = day.format(java.time.format.DateTimeFormatter.ofPattern(
                                "EEE",
                                java.util.Locale.UK,
                            )).uppercase().take(3),
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            color = if (isToday) {
                                JwTheme.colors.brass
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                        Text(
                            text = day.dayOfMonth.toString(),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        if (RainPlan.isWet(rain[day])) {
                            Icon(
                                imageVector = Icons.Outlined.WaterDrop,
                                contentDescription = "Rain likely",
                                tint = JwTheme.colors.info,
                                modifier = Modifier.size(12.dp),
                            )
                        }
                    }
                }
                val wet = RainPlan.isWet(rain[day])
                jobs.forEach { job ->
                    WeekJobTile(
                        job = job,
                        clientName = rotaName(clientNames[job.clientId] ?: "Client"),
                        wet = wet && job.status != "done",
                        onClick = { onOpenJob(job) },
                    )
                }
                if (!isStaff) {
                    DashedAddSlot(onClick = { onAdd(day) }, compact = true)
                }
            }
        }
    }
}

/**
 * A client's name short enough for a seventh of the screen: the bracketed part
 * dropped ("Hazel (Badgers oak)" → "Hazel") and "and" as "&".
 */
internal fun rotaName(name: String): String =
    name.replace(Regex("\\s*\\(.*?\\)"), "").replace(Regex("\\s+and\\s+", RegexOption.IGNORE_CASE), " & ").trim()
        .ifEmpty { name }

/** One booking in the seven-day view: time on top, then the client, three lines at most. */
@Composable
private fun WeekJobTile(
    job: ScheduledJob,
    clientName: String,
    onClick: () -> Unit,
    wet: Boolean = false,
) {
    val starts = parseTimestamp(job.startsAt)
    val done = job.status == "done"
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(JwTokens.tinyRadius),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            JwTokens.hairline,
            // Brass is kept for create/review actions; a booking is outlined in the page's own line colour.
            if (done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(horizontal = 3.dp, vertical = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = starts?.formatTime() ?: "—",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    modifier = Modifier.weight(1f, fill = false),
                )
                // Rain forecast on the job itself, not only in a banner above.
                if (wet) {
                    Icon(
                        imageVector = Icons.Outlined.WaterDrop,
                        contentDescription = "Rain likely",
                        tint = JwTheme.colors.info,
                        modifier = Modifier.size(10.dp),
                    )
                }
            }
            Text(
                text = clientName,
                // The body font, not the narrow-column figures font: names wrap between words.
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp, lineHeight = 13.sp, letterSpacing = 0.sp),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 3,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun DashedAddSlot(onClick: () -> Unit, compact: Boolean = false) {
    val dashedColour = JwTheme.colors.dashed
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(JwTokens.controlRadius))
            .clickable(onClick = onClick)
            .drawBehind {
                drawRoundRect(
                    color = dashedColour,
                    style = Stroke(
                        width = 1.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(9f, 7f)),
                    ),
                    cornerRadius = CornerRadius(JwTokens.controlRadius.toPx()),
                )
            }
            .padding(vertical = if (compact) 6.dp else 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (compact) "+" else "+ Add",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun StaffSummary(
    staffNames: List<String>,
    ownerName: String,
    days: Int,
    hours: Double,
) {
    JwCard(modifier = Modifier.fillMaxWidth(), padding = PaddingValues(0.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Staff Summary — This Week",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = Icons.Outlined.KeyboardArrowUp,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
            HorizontalDivider()
            if (staffNames.isEmpty()) {
                StaffRow(ownerName, days, hours)
            } else {
                staffNames.forEachIndexed { index, name ->
                    if (index > 0) {
                        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    }
                    StaffRow(name, null, null)
                }
                Text(
                    text = "Staff hours need jobs assigned to people; that isn't recorded yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
    }
}

@Composable
private fun StaffRow(name: String, days: Int?, hours: Double?) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = name,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = days?.let { "$it ${if (it == 1) "day" else "days"}" } ?: "— days",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = hours?.let { "${it.toInt()} hrs" } ?: "— hrs",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun DayHeading(day: LocalDate, isToday: Boolean) {
    if (isToday) {
        ForestCard(
            modifier = Modifier.fillMaxWidth(),
            padding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SectionLabel("Today", onForest = true)
                Text(
                    text = day.formatDayMonthYear(),
                    style = MaterialTheme.typography.titleMedium,
                    color = JwTheme.colors.brass,
                )
            }
        }
    } else {
        SectionLabel(day.formatWeekday(), modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun CalendarEventRow(event: CalendarEvent) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(JwTokens.cardRadius),
        color = JwTheme.colors.track,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (event.allDay) "All day" else event.start.formatTime(),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.width(64.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = event.title,
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = if (event.business) {
                        "${event.calendarName} · Google Calendar"
                    } else {
                        "Personal · busy only"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun JobRow(
    job: ScheduledJob,
    clientName: String,
    isStaff: Boolean,
    onSheet: () -> Unit,
    onEdit: () -> Unit,
    onMove: () -> Unit,
    onComplete: () -> Unit,
) {
    val starts = parseTimestamp(job.startsAt)
    val ends = starts?.plusSeconds(job.durationMinutes * 60L)
    val scheduled = job.status == "scheduled"
    // A coloured edge says where it stands at a glance: green done, red missed,
    // the brand colour still to do. Time on the left, start over finish.
    val accent = when (job.status) {
        "done" -> JwTheme.colors.positive
        "missed" -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.primary
    }
    JwCard(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(JwTokens.cardRadius))
            .clickable(enabled = !isStaff, onClick = onEdit),
        padding = PaddingValues(0.dp),
    ) {
        Row(modifier = Modifier.height(androidx.compose.foundation.layout.IntrinsicSize.Min)) {
            androidx.compose.foundation.layout.Box(
                Modifier
                    .width(5.dp)
                    .fillMaxHeight()
                    .background(accent),
            )
            Column(modifier = Modifier.padding(start = 14.dp, end = 10.dp, top = 12.dp, bottom = 8.dp)) {
                Row(verticalAlignment = Alignment.Top) {
                    Column(modifier = Modifier.width(56.dp)) {
                        Text(
                            text = starts?.formatTime() ?: "—",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        ends?.let {
                            Text(
                                text = it.formatTime(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            clientName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        )
                        Text(
                            text = listOfNotNull(
                                jobLength(job.durationMinutes),
                                "repeats".takeIf { job.seriesId != null },
                                "visit logged".takeIf { !scheduled && job.visitId != null },
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    when (job.status) {
                        "done" -> StatusChip(
                            label = "Done",
                            color = JwTheme.colors.positive,
                            container = JwTheme.colors.positive.copy(alpha = 0.12f),
                        )
                        "missed" -> StatusChip(
                            label = "Missed",
                            color = MaterialTheme.colorScheme.error,
                            container = MaterialTheme.colorScheme.error.copy(alpha = 0.10f),
                        )
                        else -> Unit
                    }
                }

                if (!job.notes.isNullOrBlank()) {
                    Text(
                        text = job.notes.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 56.dp, top = 6.dp),
                    )
                }

                // Labelled actions, like the client cards. Tapping the card edits it.
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(start = 48.dp, top = 6.dp),
                ) {
                    if (scheduled) {
                        uk.co.jwgardenservices.crm.ui.common.LabelledAction(Icons.Outlined.CheckCircle, "Done") { onComplete() }
                        if (!isStaff) {
                            uk.co.jwgardenservices.crm.ui.common.LabelledAction(Icons.Outlined.EventRepeat, "Move") { onMove() }
                        }
                    }
                    uk.co.jwgardenservices.crm.ui.common.LabelledAction(Icons.AutoMirrored.Outlined.Assignment, "Job sheet") { onSheet() }
                }
            }
        }
    }
}

/** "3h", "1h 30m", "45m": easier to read than "180 min". */
internal fun jobLength(minutes: Int): String {
    val h = minutes / 60
    val m = minutes % 60
    return when {
        h == 0 -> "${m}m"
        m == 0 -> "${h}h"
        else -> "${h}h ${m}m"
    }
}

/** This week's bookings in order, a line each: day and time, full name, short address. */
@Composable
internal fun WeekJobList(
    days: List<LocalDate>,
    jobsByDay: Map<LocalDate, List<ScheduledJob>>,
    today: LocalDate,
    clients: List<Client>,
    recurringOnly: Boolean,
    onOpenJob: (ScheduledJob) -> Unit,
    onMarkDone: ((ScheduledJob) -> Unit)? = null,
    onAdd: ((LocalDate) -> Unit)? = null,
    onClearDay: (() -> Unit)? = null,
    title: String = "This week",
) {
    val byId = clients.associateBy { it.id }
    val rows = days.flatMap { day ->
        jobsByDay[day].orEmpty()
            .filter { (!recurringOnly || it.seriesId != null) && it.status != "cancelled" }
            .sortedBy { it.startsAt }
            .map { day to it }
    }
    if (rows.isEmpty() && onClearDay == null) return
    JwCard(modifier = Modifier.fillMaxWidth(), padding = PaddingValues(0.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 0.dp).heightIn(min = 44.dp),
        ) {
            Text(text = title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            onClearDay?.let { TextButton(onClick = it) { Text("Whole week") } }
        }
        if (rows.isEmpty()) {
            Text(
                text = "Nothing booked.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }
        rows.forEachIndexed { index, (day, job) ->
            if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
            val client = byId[job.clientId]
            val past = day.isBefore(today) || job.status == "done"
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenJob(job) }
                    .heightIn(min = 52.dp)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Column(Modifier.width(64.dp)) {
                    Text(
                        text = if (day == today) "Today" else day.format(java.time.format.DateTimeFormatter.ofPattern("EEE d", java.util.Locale.UK)),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (day == today) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = if (day == today) FontWeight.SemiBold else FontWeight.Normal,
                    )
                    Text(
                        text = parseTimestamp(job.startsAt)?.formatTime() ?: "—",
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        text = client?.name ?: "Client",
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (past) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                    uk.co.jwgardenservices.crm.ui.clients.shortAddress(client?.address)?.let {
                        Text(
                            text = it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        )
                    }
                }
                if (job.status == "done") {
                    Text("Done", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                } else if (onMarkDone != null && job.status == "scheduled" && !day.isAfter(today)) {
                    // Its day has come: mark it straight from the list.
                    androidx.compose.material3.OutlinedButton(
                        onClick = { onMarkDone(job) },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        modifier = Modifier.heightIn(min = 36.dp),
                    ) { Text("Mark done", style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false) }
                }
            }
        }
        onAdd?.let { add ->
            days.singleOrNull()?.let { day ->
                TextButton(onClick = { add(day) }, modifier = Modifier.padding(start = 6.dp, bottom = 6.dp)) {
                    Text("+ Add a job on ${day.format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM", java.util.Locale.UK))}")
                }
            }
        }
        if (onAdd == null) Spacer(Modifier.height(6.dp))
    }
}

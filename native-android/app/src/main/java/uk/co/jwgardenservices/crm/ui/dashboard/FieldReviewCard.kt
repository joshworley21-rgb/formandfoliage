package uk.co.jwgardenservices.crm.ui.dashboard

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.launch
import uk.co.jwgardenservices.crm.data.garden.GardenNotes
import uk.co.jwgardenservices.crm.data.weather.RainForecast
import uk.co.jwgardenservices.crm.ui.common.DateField
import uk.co.jwgardenservices.crm.domain.*
import uk.co.jwgardenservices.crm.ui.CrmUiState

@Composable
internal fun FieldReviewCard(state: CrmUiState, today: LocalDate, openRota: () -> Unit, openTeam: () -> Unit) {
    val context = LocalContext.current
    val owner = state.settings?.userId ?: return
    val prefs = remember(owner) { context.getSharedPreferences("field-review-$owner", Context.MODE_PRIVATE) }
    var page by remember(owner) { mutableStateOf("") }
    // Folded to one line on Home; the field work comes first.
    var open by androidx.compose.runtime.saveable.rememberSaveable(owner) { mutableStateOf(false) }
    val forecast by RainForecast.days.collectAsStateWithLifecycle()
    val tomorrow = today.plusDays(1)
    val gaps = remember(state.jobs, tomorrow) { diaryGaps(state.jobs, tomorrow) }
    val display = remember { DateTimeFormatter.ofPattern("EEE d MMM, HH:mm", Locale.UK) }
    val labour = state.settings?.labourRate ?: 0.0
    val hours = gaps.filter { it.start.toLocalDate() < tomorrow.plusDays(7) }.sumOf { it.minutes } / 60.0
    val fmt = { n: Double -> "%.1f".format(Locale.UK, n) }
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Business review", style = MaterialTheme.typography.titleMedium)
                    Text("${fmt(hours)}h free over the next 7 days", style = MaterialTheme.typography.bodyMedium)
                }
                TextButton(onClick = { open = !open }) { Text(if (open) "Hide" else "Open") }
            }
            if (open) {
            Text("Mon–Fri, 08:00–17:00 · 15 min either side of bookings", style = MaterialTheme.typography.bodySmall)
            Row {
                listOf("Rates", "Diary", "Records").forEach { name ->
                    FilterChip(selected = page == name, onClick = { page = if (page == name) "" else name },
                        label = { Text(name) }, modifier = Modifier.padding(end = 6.dp))
                }
            }
            if (page == "Rates") {
                var minutes by remember(owner) { mutableStateOf(prefs.getString("minutes", "0").orEmpty()) }
                var cost by remember(owner) { mutableStateOf(prefs.getString("cost", "0").orEmpty()) }
                var target by remember(owner) { mutableStateOf(prefs.getString("target", "35").orEmpty()) }
                val travel = minutes.toIntOrNull()?.takeIf { it in 0..600 }
                val expense = cost.toDoubleOrNull()?.takeIf { it in 0.0..10000.0 }
                val rate = target.toDoubleOrNull()?.takeIf { it in 0.0..10000.0 }
                val monthStart = today.withDayOfMonth(1)
                fun earned(start: LocalDate, end: LocalDate) = state.visits.filter { visit ->
                    !visit.missed && parseDate(visit.visitDate)?.let { it in start..end } == true
                }.sumOf { it.amount }
                val prior = earned(monthStart.minusYears(1), today.minusYears(1))
                Text("Work logged this month ${money(earned(monthStart, today))}")
                Text(if (prior == 0.0) "No comparable work in last year's records" else "Same dates last year ${money(prior)}")
                Text("Last 90 days · contribution per hour", style = MaterialTheme.typography.titleMedium)
                Text("After materials, labour (${money(labour)}/h including travel) and journey costs. Excludes overheads and tax.")
                OutlinedTextField(minutes, { minutes = it }, label = { Text("Travel minutes per visit") }, singleLine = true)
                OutlinedTextField(cost, { cost = it }, label = { Text("Journey cost per visit (£)") }, singleLine = true)
                OutlinedTextField(target, { target = it }, label = { Text("Target per hour (£)") }, singleLine = true)
                if (travel != null && expense != null && rate != null) {
                    LaunchedEffect(minutes, cost, target) {
                        prefs.edit().putString("minutes", minutes).putString("cost", cost).putString("target", target).apply()
                    }
                    val results = remember(state.clients, state.visits, today, labour, travel, expense) {
                        gardenResults(state.clients, state.visits, today, labour, travel, expense)
                    }
                    Text("${results.count { it.hourly < rate }} below target · ${results.size} with logged hours")
                    var all by remember { mutableStateOf(false) }
                    results.take(if (all) results.size else 5).forEach { r ->
                        HorizontalDivider()
                        Text("${r.client.name} · ${money(r.hourly)}/h", style = MaterialTheme.typography.titleMedium)
                        Text("${r.visits} visits · ${fmt(r.time)}h · ${money(r.contribution)} contribution")
                        val reviewKey = "review-" + r.client.id
                        var reviewed by remember(owner, reviewKey) { mutableStateOf(prefs.getString(reviewKey, null)) }
                        val due = parseDate(reviewed)?.plusYears(1)
                        if (due == null || due <= today) {
                            TextButton(onClick = {
                                reviewed = today.toString()
                                prefs.edit().putString(reviewKey, reviewed).apply()
                            }) { Text(if (due == null) "Mark rate reviewed today" else "Annual review due · mark reviewed") }
                        } else Text("Next price review $due", style = MaterialTheme.typography.bodySmall)
                        if (r.hourly < rate) Text("To reach target, add ${money((rate*r.time-r.contribution)/r.visits)} per visit on average.")
                    }
                    if (results.size > 5) TextButton(onClick = { all = !all }) { Text(if (all) "Show fewer" else "Show all") }
                    val paidHours = results.filter { it.client.billingMode == "hourly" }.sumOf { it.hours }
                    Text("An extra £3/h on hourly work would add ${money(3 * paidHours)} at the same 90-day workload.")
                } else Text("Check the travel time, cost and target.")
            }
            if (page == "Diary") {
                LaunchedEffect(owner) { RainForecast.refresh(context) }
                Text("Next two-hour openings", style = MaterialTheme.typography.titleMedium)
                val options = gaps.filter { it.minutes >= 120 }.take(4)
                if (options.isEmpty()) Text("No two-hour opening in the next fortnight.")
                options.forEach { Text(it.start.format(display) + " · " + fmt(it.minutes / 60.0) + "h available") }
                val alternatives = dryAlternatives(state.jobs, forecast, today)
                Text("Rain plan", style = MaterialTheme.typography.titleMedium)
                if (forecast.isEmpty()) Text("Forecast unavailable.")
                else if (alternatives.isEmpty()) Text("No scheduled jobs flagged on days with a forecast.")
                alternatives.forEach { (job, slot) ->
                    val name = state.clients.find { it.id == job.clientId }?.name ?: "Client"
                    Text("$name · ${parseTimestamp(job.startsAt)?.localDate()} → ${slot?.format(display) ?: "No known dry slot"}")
                }
                Text("Suggestions only. Check journey times before moving visits.", style = MaterialTheme.typography.bodySmall)
                Row {
                    TextButton(onClick = openRota) { Text("Open rota") }
                    TextButton(onClick = openTeam) { Text("Secretary") }
                }
            }
            if (page == "Records") GardenLog(state, prefs, today)
            }
        }
    }
}

@Composable
private fun GardenLog(state: CrmUiState, prefs: android.content.SharedPreferences, today: LocalDate) {
    var query by remember(prefs) { mutableStateOf("") }
    var selected by remember(prefs) { mutableStateOf("") }
    var note by remember(prefs, selected) { mutableStateOf("") }
    var due by remember(prefs, selected) { mutableStateOf("") }
    var log by remember(prefs) { mutableStateOf(GardenNotes.load(prefs)) }
    var synced by remember(prefs) { mutableStateOf<Boolean?>(null) }
    var canUndo by remember(prefs) { mutableStateOf(prefs.contains("undo")) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(prefs) {
        val merged = GardenNotes.sync(prefs)
        if (merged != null) log = merged
        synced = merged != null
    }
    fun save(entries: List<GardenNotes.Entry>) {
        log = entries
        canUndo = true
        scope.launch { GardenNotes.save(prefs, entries); log = GardenNotes.load(prefs) }
    }
    Text("Garden and equipment log", style = MaterialTheme.typography.titleMedium)
    Text(
        when (synced) {
            true -> "Backed up to your account, so a new phone gets it back. Dates flag upcoming work here."
            false -> "Saved on this phone; it backs up to your account when you're online."
            null -> "Checking your account for the latest log…"
        },
        style = MaterialTheme.typography.bodySmall,
    )
    val names = state.clients.associate { it.id to it.name }
    log.filter { !it.done && it.due.isNotEmpty() && it.due <= today.plusDays(14).toString() }
        .sortedBy { it.due }.forEach { row ->
            Text("${row.due} · ${names[row.client] ?: "Equipment"} · ${row.note}")
            TextButton(onClick = {
                save(log.map { if (it.id == row.id) GardenNotes.completed(it) else it })
            }) { Text("Complete") }
        }
    OutlinedTextField(query, { query = it }, singleLine = true, label = { Text("Find a garden") })
    if (query.isNotBlank()) {
        state.clients.filter { it.name.contains(query, ignoreCase = true) }.take(5).forEach { c ->
            TextButton(onClick = { selected = c.id; query = "" }) { Text(c.name) }
        }
    }
    if (selected.isNotBlank()) TextButton(onClick = { selected = "" }) { Text("Switch to equipment") }
    Text(names[selected] ?: "Equipment", style = MaterialTheme.typography.titleMedium)
    OutlinedTextField(note, { note = it.take(600) }, label = { Text(if (selected.isBlank()) "Machine and service details" else "Planting, treatment or pruning") })
    DateField(due, { due = it }, label = "Next due (optional)")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AssistChip(onClick = { due = today.plusWeeks(1).toString() }, label = { Text("Next week") })
        AssistChip(onClick = { due = today.plusMonths(1).toString() }, label = { Text("Next month") })
        AssistChip(onClick = { due = today.plusYears(1).toString() }, label = { Text("Next year") })
        if (due.isNotBlank()) AssistChip(onClick = { due = "" }, label = { Text("No date") })
    }
    Button(enabled = note.isNotBlank(), onClick = {
        save(log + GardenNotes.newEntry(selected, note, today.toString(), due))
        note = ""
        due = ""
    }) { Text("Save record") }
    if (canUndo) TextButton(onClick = {
        canUndo = false
        scope.launch { log = GardenNotes.undo(prefs) }
    }) { Text("Undo last log change") }
    log.asReversed().filter { it.client == selected }.forEach { row ->
        HorizontalDivider()
        Text("${row.date} · ${row.note}")
        if (row.due.isNotBlank()) Text(if (row.done) "Completed" else "Due ${row.due}")
    }
}

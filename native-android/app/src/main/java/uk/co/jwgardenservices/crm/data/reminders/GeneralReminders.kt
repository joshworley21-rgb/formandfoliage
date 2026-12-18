package uk.co.jwgardenservices.crm.data.reminders

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import uk.co.jwgardenservices.crm.MainActivity
import uk.co.jwgardenservices.crm.R
import uk.co.jwgardenservices.crm.domain.parseTimestamp
import uk.co.jwgardenservices.crm.voice.TeamStore
import uk.co.jwgardenservices.crm.voice.TeamStore.Reminder

/**
 * General reminders ("charge the batteries"): the list the Reminders screen,
 * the home screen widget and Telegram share. The last list fetched is kept on
 * the phone, so the widget shows it without signal and between refreshes.
 */
object ReminderStore {
    private const val PREFS = "general_reminders"
    private const val KEY = "list"
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(Reminder.serializer())

    private val _items = MutableStateFlow<List<Reminder>>(emptyList())
    val items: StateFlow<List<Reminder>> = _items.asStateFlow()

    /** The list as last fetched, for the widget and for a quick first paint. */
    fun cached(context: Context): List<Reminder> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) ?: return emptyList()
        return runCatching { json.decodeFromString(serializer, raw) }.getOrDefault(emptyList())
    }

    fun loadCached(context: Context) {
        if (_items.value.isEmpty()) _items.value = cached(context)
    }

    private fun keep(context: Context, list: List<Reminder>) {
        _items.value = list
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY, json.encodeToString(serializer, list))
            .apply()
        ReminderWidget.updateAll(context)
    }

    suspend fun refresh(context: Context): Result<List<Reminder>> =
        TeamStore.reminders().onSuccess { keep(context, it) }

    suspend fun save(
        context: Context,
        text: String,
        dueAt: String?,
        repeat: String,
        id: String? = null,
    ): Result<List<Reminder>> =
        TeamStore.reminders(op = "save", id = id, text = text, dueAt = dueAt, repeat = repeat)
            .onSuccess { keep(context, it) }

    /** Ticks one off. It leaves the list at once; a repeating one comes back at its next time. */
    suspend fun done(context: Context, id: String): Result<List<Reminder>> {
        keep(context, _items.value.ifEmpty { cached(context) }.filterNot { it.id == id })
        return TeamStore.reminders(op = "done", id = id).onSuccess { keep(context, it) }
    }

    suspend fun delete(context: Context, id: String): Result<List<Reminder>> =
        TeamStore.reminders(op = "delete", id = id).onSuccess { keep(context, it) }

    /** Off the list on this phone now (the widget's tick), before the server hears. */
    fun dropLocally(context: Context, id: String) {
        keep(context, cached(context).filterNot { it.id == id })
    }

    /** Signing out: nothing of the last person's left on the home screen. */
    fun clear(context: Context) {
        keep(context, emptyList())
    }
}

private val UK: ZoneId = ZoneId.of("Europe/London")
private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.UK)
private val DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK)

/** When it's due, in a few words: "Today 18:00", "Tomorrow", "Mon 21 Dec 09:00". */
fun reminderDue(reminder: Reminder, now: ZonedDateTime = ZonedDateTime.now(UK)): String? {
    val at = reminder.dueAt?.let { parseTimestamp(it) }?.atZone(UK) ?: return null
    val today = now.toLocalDate()
    val day = at.toLocalDate()
    val time = at.format(TIME)
    return when {
        at.isBefore(now) && day.isBefore(today) -> "Overdue"
        day == today -> "Today $time"
        day == today.plusDays(1) -> "Tomorrow $time"
        day.isBefore(today.plusDays(7)) -> at.format(DateTimeFormatter.ofPattern("EEE", Locale.UK)) + " $time"
        else -> at.format(DAY)
    }
}

fun reminderIsLate(reminder: Reminder, now: ZonedDateTime = ZonedDateTime.now(UK)): Boolean =
    reminder.dueAt?.let { parseTimestamp(it) }?.atZone(UK)?.isBefore(now) == true

fun repeatLabel(repeat: String): String? = when (repeat) {
    "daily" -> "Every day"
    "weekdays" -> "Every weekday"
    "weekly" -> "Every week"
    "monthly" -> "Every month"
    else -> null
}

/** Due today or earlier and not ticked off. */
fun remindersDueToday(list: List<Reminder>, today: LocalDate = LocalDate.now(UK)): Int =
    list.count { r -> r.dueAt?.let { parseTimestamp(it) }?.atZone(UK)?.toLocalDate()?.let { !it.isAfter(today) } == true }

/** The home screen widget: up to five reminders, soonest first. */
class ReminderWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        render(context, manager, ids)
        ReminderSyncWorker.refreshNow(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_TICK) {
            val id = intent.getStringExtra(EXTRA_ID) ?: return
            // Off the widget straight away; the server catches up when there's signal.
            ReminderStore.dropLocally(context, id)
            WorkManager.getInstance(context).enqueue(
                OneTimeWorkRequestBuilder<ReminderTickWorker>()
                    .setInputData(workDataOf(EXTRA_ID to id))
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .build(),
            )
        }
    }

    companion object {
        const val ACTION_TICK = "uk.co.jwgardenservices.crm.REMINDER_TICK"
        const val EXTRA_ID = "reminder_id"
        private const val ROWS = 5
        private val ROW = intArrayOf(R.id.reminder_row_0, R.id.reminder_row_1, R.id.reminder_row_2, R.id.reminder_row_3, R.id.reminder_row_4)
        private val TICK = intArrayOf(R.id.reminder_tick_0, R.id.reminder_tick_1, R.id.reminder_tick_2, R.id.reminder_tick_3, R.id.reminder_tick_4)
        private val TEXT = intArrayOf(R.id.reminder_text_0, R.id.reminder_text_1, R.id.reminder_text_2, R.id.reminder_text_3, R.id.reminder_text_4)
        private val DUE = intArrayOf(R.id.reminder_due_0, R.id.reminder_due_1, R.id.reminder_due_2, R.id.reminder_due_3, R.id.reminder_due_4)

        fun updateAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, ReminderWidget::class.java))
            if (ids.isNotEmpty()) render(context, manager, ids)
        }

        private fun render(context: Context, manager: AppWidgetManager, ids: IntArray) {
            val list = ReminderStore.cached(context)
            val now = ZonedDateTime.now(UK)
            val views = RemoteViews(context.packageName, R.layout.widget_reminders)
            views.setOnClickPendingIntent(R.id.widget_root, openApp(context, add = false))
            views.setOnClickPendingIntent(R.id.widget_add, openApp(context, add = true))
            views.setViewVisibility(R.id.widget_empty, if (list.isEmpty()) View.VISIBLE else View.GONE)
            for (i in 0 until ROWS) {
                val reminder = list.getOrNull(i)
                if (reminder == null) {
                    views.setViewVisibility(ROW[i], View.GONE)
                    continue
                }
                views.setViewVisibility(ROW[i], View.VISIBLE)
                views.setTextViewText(TEXT[i], reminder.text)
                val due = reminderDue(reminder, now)
                views.setTextViewText(DUE[i], due ?: "")
                views.setViewVisibility(DUE[i], if (due == null) View.GONE else View.VISIBLE)
                views.setTextColor(
                    DUE[i],
                    context.getColor(if (reminderIsLate(reminder, now)) R.color.widget_overdue else R.color.widget_muted),
                )
                views.setOnClickPendingIntent(TICK[i], tick(context, reminder.id, i))
                views.setOnClickPendingIntent(ROW[i], openApp(context, add = false))
            }
            val more = list.size - ROWS
            views.setViewVisibility(R.id.widget_more, if (more > 0) View.VISIBLE else View.GONE)
            if (more > 0) views.setTextViewText(R.id.widget_more, "+ $more more")
            manager.updateAppWidget(ids, views)
        }

        private fun tick(context: Context, id: String, row: Int): PendingIntent =
            PendingIntent.getBroadcast(
                context,
                100 + row,
                Intent(context, ReminderWidget::class.java).setAction(ACTION_TICK).putExtra(EXTRA_ID, id),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

        private fun openApp(context: Context, add: Boolean): PendingIntent =
            PendingIntent.getActivity(
                context,
                if (add) 201 else 200,
                Intent(context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    .putExtra(MainActivity.EXTRA_OPEN_REMINDERS, true)
                    .putExtra(MainActivity.EXTRA_ADD_REMINDER, add),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
    }
}

/** Ticks a reminder off from the widget once there's signal. */
class ReminderTickWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val id = inputData.getString(ReminderWidget.EXTRA_ID) ?: return Result.success()
        return ReminderStore.done(applicationContext, id).fold(
            onSuccess = { Result.success() },
            onFailure = { if (runAttemptCount < 5) Result.retry() else Result.failure() },
        )
    }
}

/** Keeps the widget's list fresh (changes from Telegram or another phone) every half hour. */
class ReminderSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        // Not signed in (or signed out): nothing to fetch; the widget keeps what it has.
        ReminderStore.refresh(applicationContext)
        return Result.success()
    }

    companion object {
        private const val UNIQUE = "general-reminders-sync"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<ReminderSyncWorker>(30, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(UNIQUE, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        fun refreshNow(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                "$UNIQUE-now",
                ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<ReminderSyncWorker>()
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .build(),
            )
        }
    }
}

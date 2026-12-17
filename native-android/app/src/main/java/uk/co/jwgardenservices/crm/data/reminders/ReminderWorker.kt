package uk.co.jwgardenservices.crm.data.reminders

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.time.Duration
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import uk.co.jwgardenservices.crm.MainActivity
import uk.co.jwgardenservices.crm.R
import uk.co.jwgardenservices.crm.data.local.DatabaseProvider
import uk.co.jwgardenservices.crm.domain.buildReminderSummary
import uk.co.jwgardenservices.crm.domain.formatTime
import uk.co.jwgardenservices.crm.domain.money
import uk.co.jwgardenservices.crm.domain.parseTimestamp
import uk.co.jwgardenservices.crm.domain.BillingSource
import uk.co.jwgardenservices.crm.domain.priceVisit
import uk.co.jwgardenservices.crm.domain.RainPlan
import uk.co.jwgardenservices.crm.data.weather.RainForecast
import uk.co.jwgardenservices.crm.ui.dashboard.jobsNeedingMarking
import uk.co.jwgardenservices.crm.data.model.NewInvoiceInput
import uk.co.jwgardenservices.crm.data.repository.ServiceLocator
import uk.co.jwgardenservices.crm.data.repository.createInvoice
import uk.co.jwgardenservices.crm.domain.MonthEnd
import uk.co.jwgardenservices.crm.core.CrashLog

/**
 * Evening nudge built entirely from the offline cache, so it works without
 * signal and never touches the server. Signing out clears the cache, which
 * silences it for the next person.
 */
class ReminderWorker(
    private val context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val notify = canNotify(context)

        val database = DatabaseProvider.get(context)
        val summary = buildReminderSummary(
            jobs = database.scheduledJobDao().observeAll().first().filter { it.status != uk.co.jwgardenservices.crm.data.repository.ON_HOLD },
            invoices = database.invoiceDao().observeAll().first(),
            visits = database.visitDao().observeAll().first(),
        )
        val allJobs = database.scheduledJobDao().observeAll().first().filter { it.status != uk.co.jwgardenservices.crm.data.repository.ON_HOLD }
        val marking = jobsNeedingMarking(allJobs)
        // Rain tomorrow only matters when there is work booked for it.
        val tomorrow = java.time.LocalDate.now().plusDays(1)
        val wetTomorrow = notify && summary.tomorrowJobs.isNotEmpty() &&
            RainPlan.isWet(runCatching { RainForecast.refresh(context) }.getOrDefault(emptyMap())[tomorrow])
        // Last working day of the month: draft every client's invoice, ready to
        // check and send; with no signal, a nudge to raise them by hand.
        if (MonthEnd.isLastWorkingDay(java.time.LocalDate.now())) {
            val complete = monthEnd(database.visitDao().observeAll().first(), marking)
            if (!complete && runAttemptCount < 5) return Result.retry()
        }
        if (!notify) return Result.success()
        if (summary.isEmpty && marking.isEmpty()) return Result.success()

        val clientRows = database.clientDao().observeAll().first()
        val clients = clientRows.associate { it.id to it.name }
        val lines = buildList {
            // First, because it is the one only the owner can fix: work done
            // but never logged cannot be billed.
            if (marking.isNotEmpty()) {
                val byId = clientRows.associateBy { it.id }
                val value = marking.sumOf { job ->
                    byId[job.clientId]?.let {
                        priceVisit(BillingSource(it.billingMode, it.hourlyRate, it.fixedPrice), job.durationMinutes / 60.0, 0.0)
                    } ?: 0.0
                }
                add(
                    "${marking.size} ${if (marking.size == 1) "job needs" else "jobs need"} marking" +
                        (if (value > 0) " (about ${money(value)} not logged)" else ""),
                )
            }
            val jobs = summary.tomorrowJobs
            if (jobs.isNotEmpty()) {
                add(
                    "${jobs.size} ${if (jobs.size == 1) "job" else "jobs"} tomorrow" +
                        if (wetTomorrow) " — rain forecast, check the Rota" else "",
                )
                jobs.take(4).forEach { job ->
                    val time = parseTimestamp(job.startsAt)?.formatTime().orEmpty()
                    add("$time  ${clients[job.clientId] ?: "Client"}")
                }
                if (jobs.size > 4) add("…and ${jobs.size - 4} more")
            }
            if (summary.overdue.isNotEmpty()) {
                val total = summary.overdue.sumOf { it.balance }
                add(
                    "${summary.overdue.size} overdue ${if (summary.overdue.size == 1) "invoice" else "invoices"} (${money(total)})",
                )
            }
            if (summary.unbilledVisits.isNotEmpty()) {
                // Grouped per client: four visits from one client is the nudge,
                // not four visits spread across four people.
                val byClient = summary.unbilledVisits.groupBy { it.clientId }
                byClient.entries.take(3).forEach { (clientId, rows) ->
                    add(
                        "${clients[clientId] ?: "Client"}: ${rows.size} visits to bill " +
                            "(${money(rows.sumOf { it.amount })})",
                    )
                }
                if (byClient.size > 3) add("…and ${byClient.size - 3} more to bill")
            }
        }

        ensureChannel(context)
        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                // Home holds the Needs marking card and tomorrow's jobs.
                .putExtra(MainActivity.EXTRA_OPEN_HOME, true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(lines.first())
            .setContentText(lines.drop(1).firstOrNull())
            .setStyle(NotificationCompat.InboxStyle().also { style -> lines.drop(1).forEach(style::addLine) })
            .setContentIntent(open)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        return Result.success()
    }

    /**
     * Drafts this month's invoices once, on the evening of the last working
     * day. Nothing is sent: the owner checks them and taps Check and send all.
     * Falls back to the plain nudge when the drafts cannot be made.
     */
    private suspend fun monthEnd(
        unbilled: List<uk.co.jwgardenservices.crm.data.model.Visit>,
        marking: List<uk.co.jwgardenservices.crm.data.model.ScheduledJob>,
    ): Boolean {
        if (!ServiceLocator.isInitialised()) return false
        if (ServiceLocator.workspaceRole != "owner") return true
        val owner = runCatching { ServiceLocator.crmRepository.userId() }.getOrNull() ?: return false
        val month = java.time.YearMonth.now().toString()
        val prefs = context.getSharedPreferences(MONTH_END_PREFS, Context.MODE_PRIVATE)
        if (prefs.getString("$DRAFTED_MONTH-$owner", null) == month) return true
        val drafted = runCatching { draftMonthEnd(marking) }
            .onFailure { CrashLog.note(context, "ReminderWorker", "month-end drafts failed: ${it.message}") }
            .getOrNull()
        if (drafted == null) {
            if (canNotify(context)) monthEndNudge(unbilled)
            return false
        }
        val (made, plan, failed) = drafted
        val complete = failed.isEmpty() && plan.heldBack.isEmpty()
        if (complete) prefs.edit().putString("$DRAFTED_MONTH-$owner", month).apply()
        if (!canNotify(context)) return complete
        val headline = MonthEnd.draftedHeadline(made.size, made.sumOf { it.total })
        if (headline == null && plan.heldBack.isEmpty() && failed.isEmpty()) return complete
        val names = DatabaseProvider.get(context).clientDao().observeAll().first().associate { it.id to it.name }
        val lines = buildList {
            if (plan.heldBack.isNotEmpty()) {
                add("Not drafted, jobs still to mark: ${plan.heldBack.joinToString { names[it] ?: "a client" }}")
            }
            if (failed.isNotEmpty()) {
                add("Couldn't draft: ${failed.joinToString { names[it] ?: "a client" }}. Use Bill all.")
            }
            if (made.isNotEmpty()) add("Check them, then tap Check and send all.")
        }
        ensureChannel(context)
        val open = PendingIntent.getActivity(
            context,
            1,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_OPEN_BILLING, true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(headline ?: "Month end: nothing drafted yet")
            .setContentText(lines.firstOrNull())
            .setStyle(NotificationCompat.InboxStyle().also { style -> lines.forEach(style::addLine) })
            .setContentIntent(open)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        NotificationManagerCompat.from(context).notify(MONTH_END_ID, notification)
        return complete
    }

    private data class Drafted(
        val made: List<MonthEnd.Draft>,
        val plan: MonthEnd.Plan,
        val failed: List<String>,
    )

    /** Null when the drafts can't be made now (signed out, no signal, not the owner). */
    private suspend fun draftMonthEnd(
        marking: List<uk.co.jwgardenservices.crm.data.model.ScheduledJob>,
    ): Drafted? {
        if (!ServiceLocator.isInitialised() || ServiceLocator.workspaceRole != "owner") return null
        // Send anything logged offline first, so today's visits are on the server.
        val sync = ServiceLocator.syncEngine.syncNow()
        if (!sync.refreshed || sync.error != null) return null
        val visits = DatabaseProvider.get(context).visitDao().observeAll().first()
        val plan = MonthEnd.plan(visits, marking)
        val made = mutableListOf<MonthEnd.Draft>()
        val failed = mutableListOf<String>()
        for (draft in plan.drafts) {
            try {
                ServiceLocator.crmRepository.createInvoice(
                    NewInvoiceInput(clientId = draft.clientId, visitIds = draft.visitIds),
                )
                made += draft
            } catch (error: Exception) {
                // Lost signal part-way: keep what was made, list the rest.
                CrashLog.note(context, "ReminderWorker", "month-end draft ${draft.clientId}: ${error.message}")
                failed += draft.clientId
            }
        }
        if (made.isEmpty() && failed.isNotEmpty()) return null
        return Drafted(made, plan, failed)
    }

    private fun monthEndNudge(unbilled: List<uk.co.jwgardenservices.crm.data.model.Visit>) {
        val billable = unbilled.filter { !it.missed && it.invoiceId == null && !it.billed }
        val headline = MonthEnd.headline(
            billable.map { it.clientId }.distinct().size,
            billable.sumOf { it.amount },
        ) ?: return
        ensureChannel(context)
        val open = PendingIntent.getActivity(
            context,
            1,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_OPEN_BILLING, true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(headline)
            .setContentText("Tap to raise the drafts. You check each one before anything is sent.")
            .setContentIntent(open)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        NotificationManagerCompat.from(context).notify(MONTH_END_ID, notification)
    }

    companion object {
        private const val MONTH_END_ID = 4112
        private const val MONTH_END_PREFS = "month-end"
        private const val DRAFTED_MONTH = "drafted-month"
        private const val CHANNEL = "daily-reminders"
        private const val NOTIFICATION_ID = 4101
        private const val UNIQUE = "crm-daily-reminder"
        private val SEND_AT = LocalTime.of(18, 0)

        fun canNotify(context: Context): Boolean =
            Build.VERSION.SDK_INT < 33 ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED

        private fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT < 26) return
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Daily reminders", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Jobs to mark, tomorrow's jobs and overdue invoices"
                },
            )
        }

        /** Runs once a day at 18:00 local time. KEEP means reopening the app never resets the clock. */
        fun schedule(context: Context) {
            val now = LocalDateTime.now()
            var next = now.toLocalDate().atTime(SEND_AT)
            if (!next.isAfter(now)) next = next.plusDays(1)
            val delay = Duration.between(now, next)

            val request = PeriodicWorkRequestBuilder<ReminderWorker>(24, TimeUnit.HOURS)
                .setInitialDelay(delay.toMinutes(), TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }
    }
}

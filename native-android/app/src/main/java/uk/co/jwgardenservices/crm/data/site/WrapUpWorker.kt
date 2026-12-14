package uk.co.jwgardenservices.crm.data.site

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import uk.co.jwgardenservices.crm.MainActivity
import uk.co.jwgardenservices.crm.R
import uk.co.jwgardenservices.crm.data.local.DatabaseProvider
import uk.co.jwgardenservices.crm.data.reminders.ReminderWorker
import uk.co.jwgardenservices.crm.domain.SiteTime
import uk.co.jwgardenservices.crm.domain.localDate
import uk.co.jwgardenservices.crm.domain.parseTimestamp
import uk.co.jwgardenservices.crm.ui.dashboard.jobsNeedingMarking

/**
 * 5pm: today's jobs that aren't logged yet, with the time on site where the
 * phone saw it. One tap opens Home with every one ready to confirm.
 */
class WrapUpWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val context = applicationContext
        if (!ReminderWorker.canNotify(context)) return Result.success()
        val database = DatabaseProvider.get(context)
        val today = LocalDate.now()
        val jobs = jobsNeedingMarking(database.scheduledJobDao().observeAll().first())
            .filter { parseTimestamp(it.startsAt)?.localDate() == today }
        if (jobs.isEmpty()) return Result.success()
        val names = database.clientDao().observeAll().first().associate { it.id to it.name }
        val lines = jobs.map { job ->
            val onSite = SiteWatch.times(context, job.id)?.let { (arrived, left) ->
                "on site ${SiteTime.label(arrived, left)}"
            }
            "${names[job.clientId] ?: "A client"} · ${onSite ?: "booked ${SiteTime.label(0, job.durationMinutes * 60_000L)}"}"
        }

        if (Build.VERSION.SDK_INT >= 26) {
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "End of day wrap-up", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Today's visits to confirm at 5pm"
                },
            )
        }
        val open = PendingIntent.getActivity(
            context,
            3,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_OPEN_WRAP_UP, true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val title = "Wrap up: ${jobs.size} ${if (jobs.size == 1) "visit" else "visits"} to confirm"
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(lines.first())
            .setStyle(NotificationCompat.InboxStyle().also { style -> lines.take(6).forEach(style::addLine) })
            .setContentIntent(open)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        return Result.success()
    }

    companion object {
        private const val CHANNEL = "wrap-up"
        private const val NOTIFICATION_ID = 4103
        private const val UNIQUE = "crm-wrap-up"
        private val SEND_AT: LocalTime = LocalTime.of(17, 0)

        /** Once a day at 5pm local time. KEEP means reopening the app never resets the clock. */
        fun schedule(context: Context) {
            val now = LocalDateTime.now()
            var next = now.toLocalDate().atTime(SEND_AT)
            if (!next.isAfter(now)) next = next.plusDays(1)
            val request = PeriodicWorkRequestBuilder<WrapUpWorker>(24, TimeUnit.HOURS)
                .setInitialDelay(Duration.between(now, next).toMinutes(), TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(UNIQUE, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}

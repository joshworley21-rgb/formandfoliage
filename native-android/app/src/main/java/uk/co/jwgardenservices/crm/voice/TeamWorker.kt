package uk.co.jwgardenservices.crm.voice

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
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.jan.supabase.auth.auth
import java.util.concurrent.TimeUnit
import uk.co.jwgardenservices.crm.MainActivity
import uk.co.jwgardenservices.crm.R
import uk.co.jwgardenservices.crm.core.CrashLog
import uk.co.jwgardenservices.crm.data.remote.SupabaseProvider
import uk.co.jwgardenservices.crm.data.repository.ServiceLocator

/**
 * The team's rounds while the app is closed, about every 30 minutes: Ivy
 * fetches and sorts email, the others look for quiet quotes, money overdue
 * and the next day's round. Anything they post becomes a notification; urgent
 * ones (an upset customer, a missed call from a client) at high priority.
 */
class TeamWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        if (!ServiceLocator.isInitialised()) return Result.retry()
        val context = applicationContext
        runCatching { SupabaseProvider.client.auth.awaitInitialization() }
        if (SupabaseProvider.client.auth.currentSessionOrNull() == null) return Result.success()
        val posted = TeamStore.check(context).getOrElse {
            CrashLog.note(context, TAG, "team check failed: ${it.message}")
            return if (runAttemptCount < 2) Result.retry() else Result.success()
        }
        posted.forEach { notify(context, it) }
        return Result.success()
    }

    private fun notify(context: Context, message: TeamMessage) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        ensureChannels(context)
        val helper = message.speakerHelper
        val open = PendingIntent.getActivity(
            context,
            helper.ordinal,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(EXTRA_HELPER, message.helper),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val cards = message.actions.size
        val notification = NotificationCompat.Builder(context, if (message.urgent) URGENT else UPDATES)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("${helper.title} · ${helper.role}")
            .setContentText(message.content.lineSequence().firstOrNull().orEmpty())
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    message.content + if (cards > 0) "\n\n$cards ready for you to check." else "",
                ),
            )
            .setContentIntent(open)
            .setAutoCancel(true)
            .setPriority(if (message.urgent) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
            .build()
        runCatching {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_BASE + helper.ordinal, notification)
        }
    }

    companion object {
        private const val TAG = "TeamWorker"
        private const val UNIQUE = "team-rounds"
        private const val UPDATES = "team-updates"
        private const val URGENT = "team-urgent"
        private const val NOTIFICATION_BASE = 4300

        /** Which thread a notification should open, read by the main screen. */
        const val EXTRA_HELPER = "team_helper"

        private fun ensureChannels(context: Context) {
            if (Build.VERSION.SDK_INT < 26) return
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            manager.createNotificationChannel(
                NotificationChannel(UPDATES, "Team updates", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "New email, enquiries, quotes to chase and tomorrow's round"
                },
            )
            manager.createNotificationChannel(
                NotificationChannel(URGENT, "Urgent from the team", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Things that need an answer today"
                },
            )
        }

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<TeamWorker>(30, TimeUnit.MINUTES)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build(),
                )
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }
    }
}

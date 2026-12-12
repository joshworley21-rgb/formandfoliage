package uk.co.jwgardenservices.crm.data.prices

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import uk.co.jwgardenservices.crm.MainActivity
import uk.co.jwgardenservices.crm.R
import uk.co.jwgardenservices.crm.core.CrashLog
import uk.co.jwgardenservices.crm.data.reminders.ReminderWorker
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Builds the supplier price list in slices on Wi-Fi. Each run reads pages for a
 * few minutes and, if the walk is not finished, queues the next slice behind
 * itself. When it finishes it saves the list and posts what changed.
 */
class PriceCrawlWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext
        val finished = runCatching { PriceCrawler.runSlice(app, SLICE_MS) }
            .onFailure { CrashLog.note(app, "PriceCrawl", "slice failed: ${it.message}") }
            .getOrElse { return Result.retry() }
        if (finished == null) {
            if (PriceCrawler.inProgress(app)) PriceListScheduler.continueCrawl(app)
            return Result.success()
        }
        if (finished.items.size < MIN_ITEMS) {
            // A broken site or a changed layout: keep last month's list rather than an empty one.
            CrashLog.note(app, "PriceCrawl", "only ${finished.items.size} prices found; keeping the old list")
            return Result.success()
        }
        val before = PriceList.load(app)
        PriceList.save(app, finished)
        notifyFinished(app, before, finished)
        return Result.success()
    }

    private fun notifyFinished(context: Context, before: PriceSnapshot, after: PriceSnapshot) {
        if (!ReminderWorker.canNotify(context)) return
        val changes = if (before.items.isEmpty()) emptyList() else PriceList.changes(before, after)
        val title = if (before.items.isEmpty()) {
            "Price list ready: ${after.items.size} prices from ${after.supplier}"
        } else {
            "Price list updated: ${changes.size} of ${after.items.size} prices changed"
        }
        val lines = changes.take(5).map { change ->
            val way = if (change.percent > 0) "up" else "down"
            "${change.item.label} $way ${"%.0f".format(abs(change.percent))}% to ${PriceList.money(change.item.priceIncVat)}"
        }
        if (Build.VERSION.SDK_INT >= 26) {
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "Price list", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "When the monthly supplier price check finishes"
                },
            )
        }
        val open = PendingIntent.getActivity(
            context,
            1,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(lines.firstOrNull() ?: "Ask the secretary \"how much are sleepers?\"")
            .setStyle(NotificationCompat.InboxStyle().also { style -> lines.forEach(style::addLine) })
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification) }
    }

    companion object {
        private const val CHANNEL = "price-list"
        private const val NOTIFICATION_ID = 4102
        /** Under the ten minutes a background job is allowed. */
        private const val SLICE_MS = 8 * 60 * 1000L
        private const val MIN_ITEMS = 200
    }
}

/** Once a month, start a fresh walk of the supplier's site. */
class PriceMonthlyWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        PriceListScheduler.checkNow(applicationContext)
        return Result.success()
    }
}

object PriceListScheduler {
    private const val MONTHLY = "price-list-monthly"
    private const val CRAWL = "price-list-crawl"

    private val wifi = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.UNMETERED)
        .setRequiresBatteryNotLow(true)
        .build()

    /**
     * Monthly, on Wi-Fi while charging (overnight, usually), so twenty minutes of
     * page reading never costs battery. Check now does not wait for the charger.
     */
    fun ensureMonthly(context: Context) {
        val request = PeriodicWorkRequestBuilder<PriceMonthlyWorker>(30, TimeUnit.DAYS)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.UNMETERED)
                    .setRequiresCharging(true)
                    .build(),
            )
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(MONTHLY, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    /** Start a walk now (it waits for Wi-Fi). A walk already under way carries on. */
    fun checkNow(context: Context) {
        val request = OneTimeWorkRequestBuilder<PriceCrawlWorker>().setConstraints(wifi).build()
        WorkManager.getInstance(context).enqueueUniqueWork(CRAWL, ExistingWorkPolicy.KEEP, request)
    }

    /** Queue the next slice behind the one running now. */
    internal fun continueCrawl(context: Context) {
        val request = OneTimeWorkRequestBuilder<PriceCrawlWorker>().setConstraints(wifi).build()
        WorkManager.getInstance(context).enqueueUniqueWork(CRAWL, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }
}

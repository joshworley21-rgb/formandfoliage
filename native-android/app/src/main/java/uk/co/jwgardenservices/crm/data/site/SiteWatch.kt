package uk.co.jwgardenservices.crm.data.site

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.LocationManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import uk.co.jwgardenservices.crm.core.CrashLog
import uk.co.jwgardenservices.crm.data.local.DatabaseProvider
import uk.co.jwgardenservices.crm.domain.SiteTime
import uk.co.jwgardenservices.crm.domain.localDate
import uk.co.jwgardenservices.crm.domain.parseTimestamp

/**
 * Time on site without typing it: the phone notices arriving at and leaving
 * each of today's jobs, and the hours are filled in when the day is wrapped up.
 *
 * Off until switched on in Settings. Uses Android's own proximity alerts (no
 * Google services), a fence of [RADIUS_M] around each address, armed only for
 * today's jobs and only until midnight. Times stay on the phone.
 */
object SiteWatch {
    private const val TAG = "SiteWatch"
    private const val PREFS = "site-watch"
    private const val ENABLED = "enabled"
    private const val ARMED = "armed"
    private const val RADIUS_M = 150f
    private const val ACTION = "uk.co.jwgardenservices.crm.SITE_PROXIMITY"
    const val EXTRA_JOB = "job_id"

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(ENABLED, enabled).apply()
        if (enabled) SiteWorker.schedule(context) else disarm(context)
    }

    fun hasForeground(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    /** Needed for alerts while the app is closed (Android 10 and later). */
    fun hasBackground(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    // ---- times -------------------------------------------------------------

    fun arrived(context: Context, jobId: String, at: Long) {
        val p = prefs(context)
        // The first arrival counts: popping to the van and back is still one visit.
        if (!p.contains("in:$jobId")) p.edit().putLong("in:$jobId", at).apply()
    }

    fun left(context: Context, jobId: String, at: Long) {
        val p = prefs(context)
        if (p.contains("in:$jobId")) p.edit().putLong("out:$jobId", at).apply()
    }

    /** Arrival and departure for a job, when both were seen. */
    fun times(context: Context, jobId: String): Pair<Long, Long>? {
        val p = prefs(context)
        val arrived = p.getLong("in:$jobId", 0).takeIf { it > 0 } ?: return null
        val left = p.getLong("out:$jobId", 0).takeIf { it > arrived } ?: return null
        return arrived to left
    }

    fun hours(context: Context, jobId: String): Double? =
        times(context, jobId)?.let { (arrived, left) -> SiteTime.hours(arrived, left) }

    /** Drops times older than three days so the file never grows. */
    private fun prune(context: Context) {
        val cutoff = System.currentTimeMillis() - 3 * 24 * 60 * 60 * 1000L
        val p = prefs(context)
        val stale = p.all.filter { (key, value) ->
            key.startsWith("in:") && (value as? Long ?: 0) < cutoff
        }.keys.map { it.removePrefix("in:") }
        if (stale.isEmpty()) return
        p.edit().apply {
            stale.forEach { id ->
                remove("in:$id")
                remove("out:$id")
            }
        }.apply()
    }

    // ---- fences ------------------------------------------------------------

    private fun pending(context: Context, jobId: String): PendingIntent {
        val intent = Intent(context, SiteReceiver::class.java)
            .setAction(ACTION)
            .putExtra(EXTRA_JOB, jobId)
        // Mutable: the system adds whether this is an arrival or a departure.
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
        return PendingIntent.getBroadcast(context, jobId.hashCode(), intent, flags)
    }

    @SuppressLint("MissingPermission")
    fun disarm(context: Context) {
        val manager = context.getSystemService(LocationManager::class.java) ?: return
        val p = prefs(context)
        p.getStringSet(ARMED, emptySet()).orEmpty().forEach { id ->
            runCatching { manager.removeProximityAlert(pending(context, id)) }
        }
        p.edit().remove(ARMED).apply()
    }

    /** Fences today's jobs that haven't finished yet. Safe to call as often as you like. */
    @SuppressLint("MissingPermission")
    suspend fun arm(context: Context) = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        prune(app)
        disarm(app)
        if (!isEnabled(app) || !hasForeground(app) || !Geocoder.isPresent()) return@withContext
        val manager = app.getSystemService(LocationManager::class.java) ?: return@withContext
        val database = DatabaseProvider.get(app)
        val today = LocalDate.now()
        val now = System.currentTimeMillis()
        val clients = database.clientDao().observeAll().first().associateBy { it.id }
        val jobs = database.scheduledJobDao().observeAll().first().filter { it.status != uk.co.jwgardenservices.crm.data.repository.ON_HOLD }.filter { job ->
            job.status != "cancelled" && parseTimestamp(job.startsAt)?.localDate() == today
        }
        val midnight = today.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val armed = mutableSetOf<String>()
        for (job in jobs) {
            val start = parseTimestamp(job.startsAt)?.toEpochMilli() ?: continue
            val end = start + job.durationMinutes.coerceAtLeast(0) * 60_000L
            // Finished more than two hours ago and never seen: not worth watching.
            if (end + 2 * 60 * 60 * 1000L < now) continue
            val address = clients[job.clientId]?.address?.takeIf { it.isNotBlank() } ?: continue
            val place = locate(app, address) ?: continue
            runCatching {
                manager.addProximityAlert(place.first, place.second, RADIUS_M, midnight - now, pending(app, job.id))
                armed += job.id
            }.onFailure { CrashLog.note(app, TAG, "couldn't fence a job: ${it.message}") }
        }
        prefs(app).edit().putStringSet(ARMED, armed).apply()
    }

    /** Latitude and longitude for an address, remembered so each is looked up once. */
    @Suppress("DEPRECATION")
    private fun locate(context: Context, address: String): Pair<Double, Double>? {
        val key = "geo:" + address.trim().lowercase(Locale.UK)
        val p = prefs(context)
        p.getString(key, null)?.split(",")?.let { parts ->
            val lat = parts.getOrNull(0)?.toDoubleOrNull()
            val lng = parts.getOrNull(1)?.toDoubleOrNull()
            if (lat != null && lng != null) return lat to lng
        }
        val found = runCatching { Geocoder(context, Locale.UK).getFromLocationName(address, 1)?.firstOrNull() }
            .getOrNull() ?: return null
        p.edit().putString(key, "${found.latitude},${found.longitude}").apply()
        return found.latitude to found.longitude
    }
}

/** Arrival and departure at a fenced job, from Android's proximity alerts. */
class SiteReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val jobId = intent.getStringExtra(SiteWatch.EXTRA_JOB) ?: return
        if (!intent.hasExtra(LocationManager.KEY_PROXIMITY_ENTERING)) return
        val now = System.currentTimeMillis()
        if (intent.getBooleanExtra(LocationManager.KEY_PROXIMITY_ENTERING, false)) {
            SiteWatch.arrived(context, jobId, now)
        } else {
            SiteWatch.left(context, jobId, now)
        }
    }
}

/** Re-fences today's jobs every few hours, so jobs added or moved during the day are covered. */
class SiteWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (!SiteWatch.isEnabled(applicationContext)) return Result.success()
        runCatching { SiteWatch.arm(applicationContext) }
            .onFailure { CrashLog.note(applicationContext, "SiteWatch", "arm failed: ${it.message}") }
        return Result.success()
    }

    companion object {
        private const val UNIQUE = "crm-site-watch"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<SiteWorker>(3, TimeUnit.HOURS).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }
    }
}

package uk.co.jwgardenservices.crm.voice

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.CallLog
import android.telephony.TelephonyManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import uk.co.jwgardenservices.crm.MainActivity
import uk.co.jwgardenservices.crm.R
import uk.co.jwgardenservices.crm.data.model.Client
import uk.co.jwgardenservices.crm.data.repository.ServiceLocator

/** One caller who rang and was not answered, newest call first. */
data class MissedCall(
    /** Stable id for "dealt with": the number and the time of the latest call. */
    val key: String,
    val number: String,
    val at: Long,
    val count: Int,
)

/**
 * Missed calls and the text-back that answers them.
 *
 * The phone's own call log is the source: no call is recorded by the app, and
 * nothing is read unless the owner grants call-log access. Texting back opens
 * the messaging app with the message ready; the owner taps send.
 */
object MissedCalls {

    private const val PREFS = "secretary_missed_calls"
    private const val KEY_TEMPLATE = "template"
    private const val KEY_NOTIFY = "notify"
    private const val KEY_RINGING = "ringing"
    private const val KEY_ANSWERED = "answered"
    private const val KEY_NUMBER = "number"

    const val CHANNEL = "missed-calls"
    private const val NOTIFICATION_BASE = 4200

    fun defaultTemplate(businessName: String?): String {
        val sign = businessName?.takeIf { it.isNotBlank() }?.let { " – $it" }.orEmpty()
        return "Hi, sorry I missed your call — I'm out on a job at the moment. " +
            "I'll ring you back as soon as I'm free.$sign"
    }

    fun canRead(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALL_LOG) ==
            PackageManager.PERMISSION_GRANTED

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun template(context: Context, businessName: String?): String =
        prefs(context).getString(KEY_TEMPLATE, null) ?: defaultTemplate(businessName)

    fun setTemplate(context: Context, text: String) =
        prefs(context).edit().putString(KEY_TEMPLATE, text).apply()

    fun notifyEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_NOTIFY, true)

    fun setNotifyEnabled(context: Context, enabled: Boolean) =
        prefs(context).edit().putBoolean(KEY_NOTIFY, enabled).apply()

    /** Digits only, UK numbers folded to the 0… form, so +44 7700 and 07700 match. */
    fun matchKey(number: String?): String? {
        val digits = number?.filter { it.isDigit() } ?: return null
        if (digits.length < 6) return null
        val local = when {
            digits.startsWith("44") && digits.length > 10 -> "0" + digits.drop(2)
            else -> digits
        }
        return local.takeLast(10)
    }

    fun clientFor(number: String?, clients: List<Client>): Client? {
        val key = matchKey(number) ?: return null
        return clients.firstOrNull { matchKey(it.phone) == key }
    }

    /** Missed calls in the last [hours], one row per caller. Empty without permission. */
    fun recent(context: Context, hours: Long = 48): List<MissedCall> {
        if (!canRead(context)) return emptyList()
        val since = System.currentTimeMillis() - hours * 3_600_000L
        val rows = mutableListOf<Pair<String, Long>>()
        runCatching {
            context.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.DATE),
                "${CallLog.Calls.TYPE} = ? AND ${CallLog.Calls.DATE} > ?",
                arrayOf(CallLog.Calls.MISSED_TYPE.toString(), since.toString()),
                "${CallLog.Calls.DATE} DESC",
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    val number = cursor.getString(0)?.trim().orEmpty()
                    if (matchKey(number) == null) continue // withheld or unknown
                    rows += number to cursor.getLong(1)
                }
            }
        }
        return rows
            .groupBy { matchKey(it.first)!! }
            .map { (match, calls) ->
                val latest = calls.maxBy { it.second }
                MissedCall(
                    key = "$match@${latest.second}",
                    number = latest.first,
                    at = latest.second,
                    count = calls.size,
                )
            }
            .sortedByDescending { it.at }
    }

    fun textBackIntent(number: String, message: String): Intent =
        Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${number.filter { it.isDigit() || it == '+' }}")).apply {
            putExtra("sms_body", message)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    // --- the live notification ------------------------------------------------

    /**
     * Fed by [MissedCallReceiver]. A call that rang and went back to idle
     * without being picked up is a missed call. State lives in preferences
     * because each broadcast gets a fresh receiver.
     */
    internal fun onPhoneState(context: Context, state: String?, number: String?) {
        val prefs = prefs(context)
        when (state) {
            TelephonyManager.EXTRA_STATE_RINGING -> {
                val editor = prefs.edit().putBoolean(KEY_RINGING, true).putBoolean(KEY_ANSWERED, false)
                // Android sends RINGING twice, once without the number.
                if (!number.isNullOrBlank()) editor.putString(KEY_NUMBER, number)
                editor.apply()
            }
            TelephonyManager.EXTRA_STATE_OFFHOOK -> prefs.edit().putBoolean(KEY_ANSWERED, true).apply()
            TelephonyManager.EXTRA_STATE_IDLE -> {
                val missed = prefs.getBoolean(KEY_RINGING, false) && !prefs.getBoolean(KEY_ANSWERED, false)
                val caller = prefs.getString(KEY_NUMBER, null)
                prefs.edit().remove(KEY_RINGING).remove(KEY_ANSWERED).remove(KEY_NUMBER).apply()
                if (missed && !caller.isNullOrBlank() && notifyEnabled(context)) {
                    notifyMissed(context, caller)
                }
            }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun notifyMissed(context: Context, number: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        scope.launch {
            val clients = withTimeoutOrNull(3_000) {
                runCatching { ServiceLocator.crmRepository.observeClients().first() }.getOrNull()
            }.orEmpty()
            val client = clientFor(number, clients)
            // The Chase screen stores the template with the business name the
            // first time it opens, so this is the owner's own wording.
            val message = template(context, null)
            ensureChannel(context)
            val id = NOTIFICATION_BASE + (matchKey(number)?.hashCode()?.and(0xFFF) ?: 0)
            val textBack = PendingIntent.getActivity(
                context,
                id,
                textBackIntent(number, message),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val open = PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val who = client?.name ?: number
            val notification = NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("Missed call from $who")
                .setContentText("Text back: “${message.take(60)}…”")
                .setContentIntent(open)
                .addAction(0, "Text back", textBack)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .build()
            runCatching { NotificationManagerCompat.from(context).notify(id, notification) }
        }
    }

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
            NotificationChannel(CHANNEL, "Missed calls", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "A quick text-back when you miss a call on a job"
            },
        )
    }
}

/** Listens for the phone ringing and going idle; see [MissedCalls.onPhoneState]. */
class MissedCallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return
        @Suppress("DEPRECATION")
        val number = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)
        MissedCalls.onPhoneState(
            context.applicationContext,
            intent.getStringExtra(TelephonyManager.EXTRA_STATE),
            number,
        )
    }
}

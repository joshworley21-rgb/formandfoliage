package uk.co.jwgardenservices.crm.voice

import android.app.ActivityManager
import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import uk.co.jwgardenservices.crm.R
import uk.co.jwgardenservices.crm.core.CrashLog
import uk.co.jwgardenservices.crm.data.reminders.ReminderWorker

/**
 * Opening another app (WhatsApp) from a call. Android blocks an app in the
 * background from starting another app's screen, and does it silently, so a
 * call on earbuds with the phone in a pocket used to say "Opened WhatsApp"
 * while nothing happened. When the app is not on screen, the same intent goes
 * into a notification instead: one tap opens WhatsApp with everything filled in.
 */
object OpenFromCall {
    enum class Result { Opened, Notified, Blocked }

    private const val CHANNEL = "call-actions"

    /** Set by the app's screen as it shows and hides: the reliable "on screen" signal. */
    @Volatile
    var appVisible = false

    /**
     * [markSentInvoiceId]: an invoice to mark sent when this actually opens —
     * at once on screen, or when the notification is tapped (it goes through
     * the app, which marks it and then opens WhatsApp).
     */
    fun open(
        context: Context,
        intent: Intent,
        title: String,
        text: String,
        id: Int,
        markSentInvoiceId: String? = null,
    ): Result {
        if (onScreen(context)) {
            val started = runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            if (started.isSuccess) return Result.Opened
            CrashLog.note(context, "OpenFromCall", "start failed: ${started.exceptionOrNull()?.message}")
        }
        if (!ReminderWorker.canNotify(context)) return Result.Blocked
        if (Build.VERSION.SDK_INT >= 26) {
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "Ready to send", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Messages the secretary has ready for you to send from a call"
                },
            )
        }
        val target = if (markSentInvoiceId != null) {
            Intent(context, uk.co.jwgardenservices.crm.MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(uk.co.jwgardenservices.crm.MainActivity.EXTRA_FORWARD, intent)
                .putExtra(uk.co.jwgardenservices.crm.MainActivity.EXTRA_MARK_SENT, markSentInvoiceId)
        } else {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val pending = PendingIntent.getActivity(
            context,
            id,
            target,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        return runCatching { NotificationManagerCompat.from(context).notify(id, notification) }
            .fold({ Result.Notified }, {
                CrashLog.note(context, "OpenFromCall", "notify failed: ${it.message}")
                Result.Blocked
            })
    }

    /** The app is in front and the phone is unlocked, so a screen can open. */
    private fun onScreen(context: Context): Boolean {
        // The process-importance check reads "foreground service" while a call
        // runs even with the app open, so the screen's own flag decides.
        val info = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(info)
        val front = appVisible || info.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
        val locked = context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
        return front && !locked
    }

    /** What to say after [open], for "WhatsApp for Simon". */
    fun spoken(result: Result, what: String): String = when (result) {
        Result.Opened -> "Opened WhatsApp $what — tap send."
        Result.Notified -> VoiceLines.pick(
            "It's ready — tap the WhatsApp notification on your phone to send it $what.",
            "Done — there's a notification on your phone; tap it and WhatsApp opens $what, ready to send.",
        )
        Result.Blocked -> "I can't open WhatsApp from a call while notifications are off for Secretary. " +
            "Turn them on in the phone's settings, or share it from the app."
    }
}

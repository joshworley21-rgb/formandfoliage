package uk.co.jwgardenservices.crm.data.offline

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.util.Base64
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.flow.first
import uk.co.jwgardenservices.crm.R
import uk.co.jwgardenservices.crm.core.CrashLog
import uk.co.jwgardenservices.crm.data.reminders.ReminderWorker
import uk.co.jwgardenservices.crm.data.repository.ServiceLocator
import uk.co.jwgardenservices.crm.data.repository.invoiceItems
import uk.co.jwgardenservices.crm.data.repository.sendInvoice
import uk.co.jwgardenservices.crm.ui.invoices.InvoicePdf
import java.util.concurrent.TimeUnit

/**
 * An invoice sent with no signal: queued here, and emailed by itself once the
 * phone is back online, with a notification saying so. The PDF is built at send
 * time, from the invoice as it is then.
 */
class InvoiceSendWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val id = inputData.getString(KEY_ID) ?: return Result.failure()
        val repository = ServiceLocator.crmRepository
        // Anything else waiting goes first, so the server has the draft as the phone does.
        runCatching { SyncScheduler.enqueue(applicationContext) }
        val invoice = repository.observeInvoices().first().firstOrNull { it.id == id }
            ?: return Result.failure()
        if (invoice.status != "draft" && invoice.sentAt != null) return Result.success()
        val client = repository.client(invoice.clientId) ?: return Result.failure()
        return try {
            val file = InvoicePdf.build(applicationContext, invoice, client, repository.invoiceItems(id), repository.getSettings())
            // The message as written when it was queued, else the usual one.
            val message = inputData.getString(KEY_MESSAGE) ?: run {
                val dates = repository.observeVisits().first().filter { it.invoiceId == id }
                    .mapNotNull { uk.co.jwgardenservices.crm.domain.parseDate(it.visitDate) }
                val owner = runCatching {
                    uk.co.jwgardenservices.crm.voice.AssistantPreferences.ownerNameFlow(applicationContext).first()
                }.getOrDefault("").ifBlank { uk.co.jwgardenservices.crm.voice.VoiceLines.OWNER_NAME }
                uk.co.jwgardenservices.crm.domain.InvoiceMessage.forClient(client, dates, owner)
            }
            val result = repository.sendInvoice(id, Base64.encodeToString(file.readBytes(), Base64.NO_WRAP), message = message)
            notify(
                if (result.sent) "Invoice ${invoice.number} sent" else "Invoice ${invoice.number} not sent",
                if (result.sent) "Emailed to ${result.to ?: client.name} now you're back online." else result.reason ?: "Email is not set up yet.",
            )
            Result.success()
        } catch (error: Exception) {
            CrashLog.note(applicationContext, "InvoiceSend", "queued send failed: ${error.message}")
            if (runAttemptCount < 5) Result.retry() else {
                notify("Invoice ${invoice.number} not sent", "It couldn't be sent. Open Billing and tap Send to try again.")
                Result.failure()
            }
        }
    }

    private fun notify(title: String, text: String) {
        val context = applicationContext
        if (!ReminderWorker.canNotify(context)) return
        if (Build.VERSION.SDK_INT >= 26) {
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "Invoices sent later", NotificationManager.IMPORTANCE_DEFAULT),
            )
        }
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(title.hashCode(), notification) }
    }

    companion object {
        private const val KEY_ID = "invoice_id"
        private const val KEY_MESSAGE = "message"
        private const val CHANNEL = "invoice-send-later"

        /** True when the phone has a working internet connection right now. */
        fun online(context: Context): Boolean {
            val manager = context.getSystemService(ConnectivityManager::class.java) ?: return true
            val caps = manager.getNetworkCapabilities(manager.activeNetwork) ?: return false
            return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }

        /** Send [invoiceId] as soon as there is signal. Queuing it twice sends it once. */
        fun queue(context: Context, invoiceId: String, message: String? = null) {
            val request = OneTimeWorkRequestBuilder<InvoiceSendWorker>()
                .setInputData(workDataOf(KEY_ID to invoiceId, KEY_MESSAGE to message))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("send-invoice-$invoiceId", ExistingWorkPolicy.KEEP, request)
        }
    }
}

package uk.co.jwgardenservices.crm

import android.content.Intent
import android.os.Bundle
import android.content.ClipData
import android.content.ClipboardManager
import android.widget.TextView
import android.widget.Toast
import uk.co.jwgardenservices.crm.core.AppLock
import uk.co.jwgardenservices.crm.core.CrashLog
import androidx.activity.compose.setContent
import androidx.fragment.app.FragmentActivity
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import uk.co.jwgardenservices.crm.data.repository.ServiceLocator
import uk.co.jwgardenservices.crm.data.repository.markInvoiceSent
import uk.co.jwgardenservices.crm.voice.AssistantService
import uk.co.jwgardenservices.crm.voice.KokoroEngine
import uk.co.jwgardenservices.crm.voice.SpeechEngine
import uk.co.jwgardenservices.crm.ui.AppRoot
import uk.co.jwgardenservices.crm.ui.theme.AppTheme

class MainActivity : FragmentActivity() {

    /** Delayed release of the assistant's models while the app is backgrounded. */
    private var releaseJob: Job? = null

    override fun onStart() {
        super.onStart()
        releaseJob?.cancel()
        AppLock.onForeground()
        uk.co.jwgardenservices.crm.voice.OpenFromCall.appVisible = true
        // Android won't start a listening service from the background (after a
        // reboot, or if it was cleared away), so opening the app brings it back.
        uk.co.jwgardenservices.crm.voice.WakeWord.startIfEnabled(this)
    }

    override fun onStop() {
        super.onStop()
        AppLock.onBackground()
        uk.co.jwgardenservices.crm.voice.OpenFromCall.appVisible = false
        // A long background stay with the 190-660 MB recogniser resident makes
        // this the first process Android reclaims, which cold-starts the app
        // and shows the splash again. After half a minute away, and only when
        // no call is connected, drop the models so the process stays small.
        if (AssistantService.callActiveNow) return
        releaseJob = lifecycleScope.launch {
            delay(30_000)
            if (AssistantService.callActiveNow) return@launch
            runCatching { SpeechEngine.get(this@MainActivity).releaseIdle() }
            runCatching { KokoroEngine.get(this@MainActivity).releaseIdle() }
            // The chat model is the biggest of all (a 1.2B model on the GPU):
            // the main cause of the low-memory kills in the logs.
            runCatching { uk.co.jwgardenservices.crm.voice.LocalLlm.release() }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleDeepLink(intent)
        handleOpenHome(intent)
        handleOpenTeam(intent)
        handleSendInvoice(intent)
        handleForward(intent)
        startApp()
    }

    private fun startApp() {
        setContent {
            AppTheme {
                AppRoot()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleDeepLink(intent)
        handleOpenHome(intent)
        handleOpenTeam(intent)
        handleSendInvoice(intent)
        handleForward(intent)
    }

    /**
     * Password-reset and confirmation links come back through the app's custom
     * scheme. Supabase exchanges the code for a session; the auth flow then
     * flips AppRoot over to the workspace on its own.
     */
    private fun handleDeepLink(intent: Intent?) {
        if (intent?.data == null) return
        lifecycleScope.launch {
            runCatching { ServiceLocator.authRepository.handleDeepLink(intent) }
        }
    }


    /** The evening reminder opens on Home, wherever the app was left. */
    /** A team notification opens that helper's thread. */
    private fun handleOpenTeam(intent: Intent?) {
        val helper = intent?.getStringExtra(uk.co.jwgardenservices.crm.voice.TeamWorker.EXTRA_HELPER) ?: return
        intent.removeExtra(uk.co.jwgardenservices.crm.voice.TeamWorker.EXTRA_HELPER)
        uk.co.jwgardenservices.crm.voice.TeamNav.requested.value =
            uk.co.jwgardenservices.crm.voice.TeamTarget(uk.co.jwgardenservices.crm.voice.Helper.of(helper))
    }

    private fun handleOpenHome(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_OPEN_HOME, false) == true) {
            uk.co.jwgardenservices.crm.ui.main.PendingNavigation.openHome.value = true
            intent.removeExtra(EXTRA_OPEN_HOME)
        }
        // The 5pm wrap-up opens Home with Mark all ready.
        if (intent?.getBooleanExtra(EXTRA_OPEN_WRAP_UP, false) == true) {
            uk.co.jwgardenservices.crm.ui.main.PendingNavigation.openHome.value = true
            uk.co.jwgardenservices.crm.ui.main.PendingNavigation.openWrapUp.value = true
            intent.removeExtra(EXTRA_OPEN_WRAP_UP)
        }
        // The reminders widget opens the Reminders screen (with + : the add box).
        if (intent?.getBooleanExtra(EXTRA_OPEN_REMINDERS, false) == true) {
            uk.co.jwgardenservices.crm.ui.main.PendingNavigation.openReminders.value =
                if (intent.getBooleanExtra(EXTRA_ADD_REMINDER, false)) "add" else "list"
            intent.removeExtra(EXTRA_OPEN_REMINDERS)
            intent.removeExtra(EXTRA_ADD_REMINDER)
        }
        // The month-end nudge opens on the invoices, where Bill all is.
        if (intent?.getBooleanExtra(EXTRA_OPEN_BILLING, false) == true) {
            uk.co.jwgardenservices.crm.ui.main.PendingNavigation.openBilling.value = true
            intent.removeExtra(EXTRA_OPEN_BILLING)
        }
    }

    /**
     * A notification from a call that opens WhatsApp through the app: mark the
     * invoice sent (it is going out now), then hand over to WhatsApp.
     */
    private fun handleForward(intent: Intent?) {
        val forward = intent?.let {
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                it.getParcelableExtra(EXTRA_FORWARD, Intent::class.java)
            } else {
                @Suppress("DEPRECATION")
                it.getParcelableExtra(EXTRA_FORWARD)
            }
        } ?: return
        val invoiceId = intent.getStringExtra(EXTRA_MARK_SENT)
        intent.removeExtra(EXTRA_FORWARD)
        intent.removeExtra(EXTRA_MARK_SENT)
        if (invoiceId != null) {
            lifecycleScope.launch {
                runCatching {
                    uk.co.jwgardenservices.crm.data.repository.ServiceLocator.crmRepository.markInvoiceSent(invoiceId)
                }
            }
        }
        runCatching { startActivity(forward) }
    }

    /** From the secretary: open an invoice's Send screen to check the message first. */
    private fun handleSendInvoice(intent: Intent?) {
        val id = intent?.getStringExtra(EXTRA_SEND_INVOICE) ?: return
        uk.co.jwgardenservices.crm.ui.main.PendingNavigation.sendInvoice.value =
            uk.co.jwgardenservices.crm.ui.main.PendingNavigation.SendInvoice(id, intent.getStringExtra(EXTRA_SEND_MESSAGE))
        intent.removeExtra(EXTRA_SEND_INVOICE)
        intent.removeExtra(EXTRA_SEND_MESSAGE)
    }

    companion object {
        const val EXTRA_OPEN_HOME = "open_home"
        const val EXTRA_OPEN_WRAP_UP = "open_wrap_up"
        const val EXTRA_OPEN_BILLING = "open_billing"
        const val EXTRA_OPEN_REMINDERS = "open_reminders"
        const val EXTRA_ADD_REMINDER = "add_reminder"
        const val EXTRA_SEND_INVOICE = "send_invoice_id"
        const val EXTRA_FORWARD = "forward_intent"
        const val EXTRA_MARK_SENT = "mark_sent_invoice_id"
        const val EXTRA_SEND_MESSAGE = "send_invoice_message"
    }
}

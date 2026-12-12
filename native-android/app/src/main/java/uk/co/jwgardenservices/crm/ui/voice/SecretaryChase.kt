package uk.co.jwgardenservices.crm.ui.voice

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.DateUtils
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import uk.co.jwgardenservices.crm.data.model.Client
import uk.co.jwgardenservices.crm.data.model.Quote
import uk.co.jwgardenservices.crm.data.model.Settings
import uk.co.jwgardenservices.crm.domain.money
import uk.co.jwgardenservices.crm.domain.quoteLink
import uk.co.jwgardenservices.crm.ui.CrmViewModel
import uk.co.jwgardenservices.crm.ui.common.DialogTitle
import uk.co.jwgardenservices.crm.ui.common.JwCard
import uk.co.jwgardenservices.crm.ui.common.JwDialog
import uk.co.jwgardenservices.crm.voice.MissedCall
import uk.co.jwgardenservices.crm.voice.MissedCallNote
import uk.co.jwgardenservices.crm.voice.MissedCalls
import uk.co.jwgardenservices.crm.voice.QuoteFollowup
import uk.co.jwgardenservices.crm.voice.SecretaryStore
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A quote with no answer this many days after sending is due a nudge. */
private const val QUOTE_QUIET_DAYS = 5L

/** After a nudge (or "not now"), leave it this long before asking again. */
private const val QUOTE_SNOOZE_DAYS = 5L

/** Quotes waiting on the customer that Secretary thinks are due a nudge. */
fun quotesToChase(
    quotes: List<Quote>,
    followups: Map<String, QuoteFollowup>,
    today: LocalDate = LocalDate.now(),
    now: Instant = Instant.now(),
): List<Quote> = quotes.filter { quote ->
    if (quote.status != "sent") return@filter false
    if (quote.validUntil != null && quote.validUntil < today.toString()) return@filter false
    val sent = quote.sentAt?.let { runCatching { Instant.parse(it) }.getOrNull() }
        ?: runCatching { LocalDate.parse(quote.issueDate).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant() }
            .getOrNull()
        ?: return@filter false
    if (Duration.between(sent, now).toDays() < QUOTE_QUIET_DAYS) return@filter false
    val last = followups[quote.id]?.lastAt?.let { runCatching { Instant.parse(it) }.getOrNull() }
    last == null || Duration.between(last, now).toDays() >= QUOTE_SNOOZE_DAYS
}.sortedBy { it.sentAt ?: it.issueDate }

/** Missed calls nobody has dealt with yet. */
fun callsToChase(calls: List<MissedCall>, handled: Map<String, MissedCallNote>): List<MissedCall> =
    calls.filter { it.key !in handled }

/**
 * Secretary's chase list: quotes the customer has gone quiet on, and calls
 * missed while out on a job. Each comes with the message ready; the owner
 * edits it if they like and sends it from their own email or messages app.
 */
@Composable
fun SecretaryChase(viewModel: CrmViewModel, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val followups by SecretaryStore.quoteFollowups.collectAsStateWithLifecycle()
    val handledCalls by SecretaryStore.missedCalls.collectAsStateWithLifecycle()
    var callLogAllowed by remember { mutableStateOf(MissedCalls.canRead(context)) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var nudging by remember { mutableStateOf<Quote?>(null) }
    var editingTemplate by remember { mutableStateOf(false) }
    var notifyCalls by remember { mutableStateOf(MissedCalls.notifyEnabled(context)) }
    val links = LocalSecretaryLinks.current

    val businessName = state.settings?.businessName
    LaunchedEffect(businessName) {
        // Fix the wording once, with the business name, so the notification
        // (which has no settings to hand) texts back in the owner's words.
        if (businessName != null) {
            MissedCalls.setTemplate(context, MissedCalls.template(context, businessName))
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        callLogAllowed = MissedCalls.canRead(context)
        refreshTick++
    }

    val permission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        callLogAllowed = result[Manifest.permission.READ_CALL_LOG] == true
        refreshTick++
    }

    val quotes = remember(state.quotes, followups) { quotesToChase(state.quotes, followups) }
    val calls = remember(callLogAllowed, refreshTick, handledCalls) {
        callsToChase(MissedCalls.recent(context), handledCalls)
    }
    val template = remember(editingTemplate, businessName) { MissedCalls.template(context, businessName) }

    LazyColumn(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        item { SectionHeading("Missed calls", if (callLogAllowed) "Last 48 hours" else null) }
        if (!callLogAllowed) {
            item {
                JwCard(modifier = Modifier.fillMaxWidth(), padding = PaddingValues(16.dp)) {
                    Text(
                        "Miss a call on the mower? Secretary can list missed calls and text " +
                            "the caller back for you to send. It needs access to your call log; " +
                            "nothing from it leaves the phone.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = {
                            permission.launch(
                                arrayOf(Manifest.permission.READ_CALL_LOG, Manifest.permission.READ_PHONE_STATE),
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Turn on missed-call text-backs") }
                }
            }
        } else {
            if (calls.isEmpty()) {
                item { Quiet("No missed calls waiting.") }
            }
            items(calls, key = { it.key }) { call ->
                MissedCallCard(
                    call = call,
                    client = MissedCalls.clientFor(call.number, state.clients),
                    onTextBack = {
                        val opened = launch(context, MissedCalls.textBackIntent(call.number, template), "No messaging app found")
                        if (opened) SecretaryStore.recordMissedCall(call.key, "texted")
                    },
                    onCall = {
                        launch(context, Intent(Intent.ACTION_DIAL, Uri.parse("tel:${call.number}")), "No phone app found")
                    },
                    onDismiss = { SecretaryStore.recordMissedCall(call.key, "dismissed") },
                )
            }
            item {
                JwCard(modifier = Modifier.fillMaxWidth(), padding = PaddingValues(16.dp)) {
                    Text("Text-back message", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(template, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = { editingTemplate = true }) { Text("Edit message") }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Notify me when I miss a call",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                        Switch(
                            checked = notifyCalls,
                            onCheckedChange = {
                                notifyCalls = it
                                MissedCalls.setNotifyEnabled(context, it)
                            },
                        )
                    }
                }
            }
        }

        item { SectionHeading("Quotes to chase", "No answer after $QUOTE_QUIET_DAYS days") }
        if (quotes.isEmpty()) {
            item { Quiet("Nothing to chase — every sent quote is recent or answered.") }
        }
        items(quotes, key = { it.id }) { quote ->
            QuoteCard(
                quote = quote,
                followup = followups[quote.id],
                onNudge = { nudging = quote },
                onOpenQuotes = { links.open("quotes") },
                onLater = { SecretaryStore.recordQuoteFollowup(quote.id, "snoozed") },
            )
        }
    }

    nudging?.let { quote ->
        NudgeDialog(
            quote = quote,
            settings = state.settings,
            onSent = {
                SecretaryStore.recordQuoteFollowup(quote.id, "nudged")
                nudging = null
            },
            onDismiss = { nudging = null },
        )
    }

    if (editingTemplate) {
        TemplateDialog(
            initial = template,
            onSave = {
                MissedCalls.setTemplate(context, it)
                editingTemplate = false
            },
            onReset = {
                MissedCalls.setTemplate(context, MissedCalls.defaultTemplate(businessName))
                editingTemplate = false
            },
            onDismiss = { editingTemplate = false },
        )
    }
}

@Composable
private fun SectionHeading(title: String, note: String?) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        if (note != null) {
            Text(note, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Quiet(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun MissedCallCard(
    call: MissedCall,
    client: Client?,
    onTextBack: () -> Unit,
    onCall: () -> Unit,
    onDismiss: () -> Unit,
) {
    JwCard(modifier = Modifier.fillMaxWidth(), padding = PaddingValues(16.dp)) {
        Text(client?.name ?: call.number, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(
            buildString {
                if (client != null) append("${call.number} · ")
                append(DateUtils.getRelativeTimeSpanString(call.at, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS))
                if (call.count > 1) append(" · rang ${call.count} times")
                if (client == null) append(" · not a client yet")
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = onTextBack) { Text("Text back") }
            OutlinedButton(onClick = onCall) { Text("Call") }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onDismiss) { Text("Done") }
        }
    }
}

@Composable
private fun QuoteCard(
    quote: Quote,
    followup: QuoteFollowup?,
    onNudge: () -> Unit,
    onOpenQuotes: () -> Unit,
    onLater: () -> Unit,
) {
    JwCard(modifier = Modifier.fillMaxWidth(), padding = PaddingValues(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(quote.contactName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    buildString {
                        append("Quote ${quote.number} · sent ${sentLabel(quote)}")
                        if (followup != null && followup.count > 0) {
                            append(" · nudged ${followup.count}×")
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(money(quote.total), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = onNudge) { Text("Nudge") }
            TextButton(onClick = onOpenQuotes) { Text("Open quotes") }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onLater) { Text("Not now") }
        }
    }
}

private val DAY_MONTH = DateTimeFormatter.ofPattern("d MMM", Locale.UK)

private fun sentLabel(quote: Quote): String {
    val date = quote.sentAt?.let { runCatching { Instant.parse(it).atZone(java.time.ZoneId.systemDefault()).toLocalDate() }.getOrNull() }
        ?: runCatching { LocalDate.parse(quote.issueDate) }.getOrNull()
    return date?.format(DAY_MONTH) ?: quote.issueDate
}

/** The nudge, in the owner's voice; edited here, sent from their own app. */
fun quoteNudgeText(quote: Quote, settings: Settings?): String {
    val first = quote.contactName.trim().split(" ").firstOrNull()?.takeIf { it.isNotBlank() } ?: "there"
    val origin = settings?.publicSiteUrl?.trim()?.trimEnd('/')?.takeIf { it.isNotBlank() }
    val link = origin?.let { "\n\nYou can look over it and accept it online here: ${quoteLink(quote.publicKey, it)}" }.orEmpty()
    val sign = settings?.businessName?.takeIf { it.isNotBlank() } ?: "Form & Foliage"
    return "Hi $first,\n\n" +
        "Just checking you received the quote I sent over on ${sentLabel(quote)} " +
        "(${quote.number}, ${money(quote.total)}). Happy to answer any questions or adjust anything " +
        "if it isn't quite right.$link\n\nThanks,\n$sign"
}

@Composable
private fun NudgeDialog(
    quote: Quote,
    settings: Settings?,
    onSent: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var body by remember(quote.id) { mutableStateOf(quoteNudgeText(quote, settings)) }
    val email = quote.contactEmail?.trim()?.takeIf { it.isNotEmpty() }
    val phone = quote.contactPhone?.trim()?.takeIf { it.isNotEmpty() }

    JwDialog(onDismissRequest = onDismiss) {
        DialogTitle(
            title = "Nudge ${quote.contactName}",
            description = listOfNotNull(email, phone).joinToString(" · ").ifEmpty { "No contact details on this quote" },
        )
        OutlinedTextField(
            value = body,
            onValueChange = { body = it },
            minLines = 8,
            modifier = Modifier.fillMaxWidth(),
        )
        if (email != null) {
            Button(
                onClick = {
                    val intent = Intent(Intent.ACTION_SENDTO).apply {
                        data = Uri.parse("mailto:$email")
                        putExtra(Intent.EXTRA_EMAIL, arrayOf(email))
                        putExtra(Intent.EXTRA_SUBJECT, "Your quote ${quote.number}")
                        putExtra(Intent.EXTRA_TEXT, body)
                    }
                    if (launch(context, Intent.createChooser(intent, "Send nudge"), "No email app found")) onSent()
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Open in email") }
        }
        if (phone != null) {
            OutlinedButton(
                onClick = {
                    if (launch(context, MissedCalls.textBackIntent(phone, body), "No messaging app found")) onSent()
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (email == null) "Send as text" else "Send as text instead") }
        }
        TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) { Text("Close") }
    }
}

@Composable
private fun TemplateDialog(
    initial: String,
    onSave: (String) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    JwDialog(onDismissRequest = onDismiss) {
        DialogTitle("Text-back message", "Sent from your messages app when you tap Text back.")
        OutlinedTextField(
            value = text,
            onValueChange = { text = it.take(480) },
            minLines = 4,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = onReset) { Text("Reset") }
            Row {
                TextButton(onClick = onDismiss) { Text("Cancel") }
                Button(onClick = { onSave(text.trim()) }, enabled = text.isNotBlank()) { Text("Save") }
            }
        }
    }
}

private fun launch(context: Context, intent: Intent, missing: String): Boolean = try {
    context.startActivity(intent)
    true
} catch (error: ActivityNotFoundException) {
    Toast.makeText(context, missing, Toast.LENGTH_SHORT).show()
    false
}

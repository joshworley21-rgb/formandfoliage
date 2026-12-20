package uk.co.jwgardenservices.crm.ui.settings

import androidx.compose.material.icons.outlined.CalendarMonth
import uk.co.jwgardenservices.crm.domain.WorkingWeek
import uk.co.jwgardenservices.crm.ui.common.friendly
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import uk.co.jwgardenservices.crm.ui.common.JwCard
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Business
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.RequestQuote
import androidx.compose.material.icons.outlined.Savings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import uk.co.jwgardenservices.crm.ui.common.JwAlertDialog
import uk.co.jwgardenservices.crm.core.Branding
import uk.co.jwgardenservices.crm.core.TaxReservePrefs
import java.time.LocalDate
import uk.co.jwgardenservices.crm.domain.formatDateTime
import uk.co.jwgardenservices.crm.domain.invoicesCsv
import uk.co.jwgardenservices.crm.domain.parseTimestamp
import uk.co.jwgardenservices.crm.domain.taxYearCsv
import uk.co.jwgardenservices.crm.domain.ukTaxYearContaining
import uk.co.jwgardenservices.crm.domain.ukTaxYearLabel
import uk.co.jwgardenservices.crm.domain.visitsCsv
import uk.co.jwgardenservices.crm.ui.common.shareCsv
import uk.co.jwgardenservices.crm.core.AppLock
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import uk.co.jwgardenservices.crm.data.model.Settings
import uk.co.jwgardenservices.crm.data.model.TeamMember
import uk.co.jwgardenservices.crm.data.model.SettingsDraft
import uk.co.jwgardenservices.crm.ui.CrmViewModel
import uk.co.jwgardenservices.crm.ui.common.LoadingState
import uk.co.jwgardenservices.crm.ui.common.SectionCard
import uk.co.jwgardenservices.crm.ui.common.SettingSwitchRow
import uk.co.jwgardenservices.crm.ui.common.ShareText
import uk.co.jwgardenservices.crm.ui.theme.JwTokens
import uk.co.jwgardenservices.crm.ui.theme.LocalSetThemeMode
import uk.co.jwgardenservices.crm.ui.theme.LocalThemeMode
import uk.co.jwgardenservices.crm.ui.theme.ThemeMode
import uk.co.jwgardenservices.crm.ui.common.CompactScreenHeader
import uk.co.jwgardenservices.crm.ui.common.PillButton
import uk.co.jwgardenservices.crm.ui.common.SegmentedPillTabs

internal data class SettingsForm(
    val businessName: String = "Form & Foliage",
    val address: String = "",
    val phone: String = "",
    val email: String = "",
    val replyToEmail: String = "",
    val publicSiteUrl: String = "",
    val labourRate: String = "0",
    val vatRegistered: Boolean = false,
    val vatNumber: String = "",
    val vatRate: String = "20",
    val invoicePrefix: String = "JW-",
    val paymentTerms: String = "Payment due within 14 days.",
    val bankDetails: String = "",
    val quoteValidityDays: String = "30",
    val quoteTerms: String = "",
    val emailSubjectTemplate: String = "Invoice {{invoice_number}} from {{business_name}}",
    val emailBodyTemplate: String =
        "Hi {{client_name}},\n\nPlease find attached invoice {{invoice_number}} for recent garden work.\n\nTotal due: {{total}}{{due_clause}}.\n\nMany thanks,\n{{business_name}}",
    val workingDays: Set<java.time.DayOfWeek> = WorkingWeek.DEFAULT_DAYS,
    val dayStart: String = WorkingWeek.DEFAULT_START,
)

internal fun SettingsForm.toDraft() = SettingsDraft(
    businessName = businessName,
    address = address,
    phone = phone,
    email = email,
    replyToEmail = replyToEmail,
    publicSiteUrl = publicSiteUrl,
    labourRate = labourRate.toDoubleOrNull() ?: 0.0,
    vatRegistered = vatRegistered,
    vatNumber = vatNumber,
    vatRate = vatRate.toDoubleOrNull() ?: 0.0,
    invoicePrefix = invoicePrefix,
    paymentTerms = paymentTerms,
    bankDetails = bankDetails,
    quoteValidityDays = quoteValidityDays.toIntOrNull() ?: 30,
    quoteTerms = quoteTerms,
    emailSubjectTemplate = emailSubjectTemplate,
    emailBodyTemplate = emailBodyTemplate,
    workingDays = WorkingWeek.encodeDays(workingDays),
    dayStart = dayStart,
)

internal fun formOf(settings: Settings?): SettingsForm = if (settings == null) {
    SettingsForm()
} else {
    SettingsForm(
        businessName = settings.businessName,
        address = settings.address.orEmpty(),
        phone = settings.phone.orEmpty(),
        email = settings.email.orEmpty(),
        replyToEmail = settings.replyToEmail.orEmpty(),
        publicSiteUrl = settings.publicSiteUrl.orEmpty(),
        labourRate = settings.labourRate.toString(),
        vatRegistered = settings.vatRegistered,
        vatNumber = settings.vatNumber.orEmpty(),
        vatRate = settings.vatRate.toString(),
        invoicePrefix = settings.invoicePrefix,
        paymentTerms = settings.paymentTerms.orEmpty(),
        bankDetails = settings.bankDetails.orEmpty(),
        quoteValidityDays = settings.quoteValidityDays.toString(),
        quoteTerms = settings.quoteTerms.orEmpty(),
        emailSubjectTemplate = settings.emailSubjectTemplate,
        emailBodyTemplate = settings.emailBodyTemplate,
        workingDays = WorkingWeek.days(settings),
        dayStart = WorkingWeek.start(settings),
    )
}

@Composable
fun SettingsScreen(
    viewModel: CrmViewModel,
    onOpenAssistantSettings: () -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // Null: the short menu of groups. Otherwise just that group's cards.
    var group by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<SettingsGroup?>(null) }
    androidx.activity.compose.BackHandler(enabled = group != null) { group = null }

    var form by remember { mutableStateOf(SettingsForm()) }
    var initialised by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    var inviteEmail by remember { mutableStateOf("") }
    var inviteName by remember { mutableStateOf("") }
    var inviteError by remember { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<TeamMember?>(null) }

    var knowledgeOpen by remember { mutableStateOf(false) }
    var knowledgeBusy by remember { mutableStateOf(false) }
    var knowledgeOnPhoneBusy by remember { mutableStateOf(false) }
    var knowledgeError by remember { mutableStateOf<String?>(null) }
    var knowledgeNote by remember { mutableStateOf<String?>(null) }

    var appLockOn by remember { mutableStateOf(AppLock.isEnabled(context)) }
    val taxRate by TaxReservePrefs.ratePercent.collectAsStateWithLifecycle()
    val taxFromProfit by TaxReservePrefs.fromProfit.collectAsStateWithLifecycle()
    val expectedProfit by TaxReservePrefs.expectedProfit.collectAsStateWithLifecycle()
    val taxOnFullInvoice by TaxReservePrefs.fullInvoice.collectAsStateWithLifecycle()
    val paymentsOnAccount by TaxReservePrefs.paymentsOnAccount.collectAsStateWithLifecycle()
    val themeMode = LocalThemeMode.current
    val setThemeMode = LocalSetThemeMode.current

    // Saved as you go: there is no Save button to forget before leaving.
    var lastSaved by remember { mutableStateOf<SettingsForm?>(null) }
    var saveNote by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(state.settings) {
        if (!initialised && state.settings != null) {
            form = formOf(state.settings)
            lastSaved = form
            initialised = true
        }
    }

    fun invite() {
        scope.launch {
            inviteError = null
            try {
                viewModel.inviteMember(inviteEmail, inviteName.ifBlank { null })
                inviteEmail = ""
                inviteName = ""
                Toast.makeText(context, "Employee invited", Toast.LENGTH_SHORT).show()
            } catch (failure: Exception) {
                inviteError = failure.friendly("Could not invite")
            }
        }
    }

    fun remove(member: TeamMember) {
        scope.launch {
            try {
                viewModel.removeMember(member.id)
                removing = null
                Toast.makeText(context, "Access removed", Toast.LENGTH_SHORT).show()
            } catch (failure: Exception) {
                Toast.makeText(
                    context,
                    failure.friendly("Could not remove access"),
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    fun learnFromWebsite() {
        val url = form.publicSiteUrl.trim()
        if (url.isBlank()) {
            knowledgeError = "Add the website address above first."
            return
        }
        scope.launch {
            knowledgeBusy = true
            knowledgeError = null
            knowledgeNote = null
            try {
                val result = viewModel.learnBusinessProfile(url)
                knowledgeNote = "Learned from ${result.pages.size} " +
                    (if (result.pages.size == 1) "page with AI." else "pages with AI.")
                Toast.makeText(context, "Secretary has read the website", Toast.LENGTH_SHORT).show()
            } catch (failure: Exception) {
                // No key, no signal for the AI route, or the model refused:
                // fall back to the free scan rather than leaving a dead end.
                try {
                    val local = viewModel.learnBusinessProfileLocally(url)
                    knowledgeNote = "AI was unavailable — used the free on-phone scan " +
                        "(${local.pages.size} ${if (local.pages.size == 1) "page" else "pages"})."
                } catch (localFailure: Exception) {
                    knowledgeError = localFailure.message
                        ?: failure.message
                        ?: "Could not read that website"
                }
            } finally {
                knowledgeBusy = false
            }
        }
    }

    fun learnOnPhone() {
        val url = form.publicSiteUrl.trim()
        if (url.isBlank()) {
            knowledgeError = "Add the website address above first."
            return
        }
        scope.launch {
            knowledgeOnPhoneBusy = true
            knowledgeError = null
            knowledgeNote = null
            try {
                val result = viewModel.learnBusinessProfileLocally(url)
                knowledgeNote = "Read ${result.pages.size} " +
                    (if (result.pages.size == 1) "page on this phone." else "pages on this phone.")
                Toast.makeText(context, "Website read on this phone", Toast.LENGTH_SHORT).show()
            } catch (failure: Exception) {
                knowledgeError = failure.friendly("Could not read that website")
            } finally {
                knowledgeOnPhoneBusy = false
            }
        }
    }

    fun draftOf(form: SettingsForm) = form.toDraft()

    // A short pause after the last keystroke, then save quietly.
    LaunchedEffect(form) {
        if (!initialised || form == lastSaved) return@LaunchedEffect
        saveNote = "Unsaved changes…"
        kotlinx.coroutines.delay(1_200)
        val saving = form
        try {
            viewModel.saveSettings(draftOf(saving))
            lastSaved = saving
            saveNote = "Saved"
            error = null
        } catch (failure: Exception) {
            saveNote = null
            error = failure.friendly("Could not save settings")
        }
    }
    // Leaving before the pause is up still saves what was typed.
    val latestForm by androidx.compose.runtime.rememberUpdatedState(form)
    val latestSaved by androidx.compose.runtime.rememberUpdatedState(lastSaved)
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose {
            val pending = latestForm
            if (initialised && pending != latestSaved) {
                viewModel.viewModelScope.launch { runCatching { viewModel.saveSettings(draftOf(pending)) } }
            }
        }
    }


    if (state.loading) {
        Column(Modifier.fillMaxSize()) {
            CompactScreenHeader(title = "Settings", subtitle = "Business details and preferences")
            LoadingState(modifier = Modifier.padding(horizontal = JwTokens.screenPadding))
        }
        return
    }

    Column(modifier = Modifier.fillMaxSize()) {
        CompactScreenHeader(
            title = group?.title ?: "Settings",
            subtitle = group?.summary ?: "Choose what to change",
            onBack = group?.let { { group = null } },
            actions = {
                saveNote?.let {
                    Text(
                        text = if (state.saving) "Saving…" else it,
                        style = MaterialTheme.typography.labelLarge,
                        color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.8f),
                        modifier = Modifier.padding(end = 8.dp),
                    )
                }
            },
        )
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(JwTokens.screenPadding),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
        if (group == null) {
            item {
                SettingsMenu(onOpen = { group = it })
            }
        }

        if (error != null) {
            item {
                Text(
                    text = error.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }

        if (group == SettingsGroup.APP) item {
            SectionCard(
                title = "Appearance",
                subtitle = "How the app looks on this phone.",
                leadingIcon = Icons.Outlined.Palette,
            ) {
                Column(
                    modifier = Modifier.padding(JwTokens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("Theme", style = MaterialTheme.typography.titleSmall)
                    SegmentedPillTabs(
                        options = ThemeMode.entries,
                        selected = themeMode,
                        onSelect = setThemeMode,
                        label = { it.label },
                    )
                    Text(
                        text = "Follow system uses the phone's light or dark setting.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (group == SettingsGroup.ASSISTANT) item {
            HeySecretaryCard()
        }

        if (group == SettingsGroup.ASSISTANT) item {
            SectionCard(
                title = "Secretary",
                subtitle = "Voice, personality and local models.",
                leadingIcon = Icons.Outlined.Mic,
            ) {
                Column(
                    modifier = Modifier.padding(JwTokens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "Choose the voice Secretary uses and check which local models are installed.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    OutlinedButton(onClick = onOpenAssistantSettings) {
                        Text("Voice & models")
                    }
                }
            }
        }

        if (group == SettingsGroup.BUSINESS) item {
            SectionCard(
                title = "Business details",
                subtitle = "The identity carried on every document.",
                leadingIcon = Icons.Outlined.Business,
            ) {
                Column(
                    modifier = Modifier.padding(JwTokens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // The app is Form & Foliage; the paperwork carries the
                    // business that is signed in.
                    var logoVersion by remember { mutableIntStateOf(0) }
                    val logoBitmap = remember(logoVersion) {
                        Branding.load(context)?.asImageBitmap()
                    }
                    val logoPicker = rememberLauncherForActivityResult(
                        ActivityResultContracts.GetContent(),
                    ) { uri ->
                        if (uri != null) {
                            scope.launch {
                                if (Branding.save(context, uri)) {
                                    logoVersion++
                                    Toast.makeText(context, "Logo saved", Toast.LENGTH_SHORT).show()
                                } else {
                                    Toast.makeText(context, "That image could not be read", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            shape = RoundedCornerShape(JwTokens.smallRadius),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier
                                .width(96.dp)
                                .height(64.dp),
                        ) {
                            if (logoBitmap != null) {
                                Image(
                                    bitmap = logoBitmap,
                                    contentDescription = "Business logo",
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(6.dp),
                                )
                            } else {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = "No logo",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.width(16.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            OutlinedButton(onClick = { logoPicker.launch("image/*") }) {
                                Text("Choose logo")
                            }
                            if (logoBitmap != null) {
                                TextButton(
                                    onClick = {
                                        scope.launch {
                                            Branding.clear(context)
                                            logoVersion++
                                        }
                                    },
                                ) { Text("Remove") }
                            }
                        }
                    }
                    Text(
                        text = "Shown on invoices and in the invoice PDF. Each business " +
                            "keeps its own logo on this phone.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = form.businessName,
                        onValueChange = { form = form.copy(businessName = it) },
                        label = { Text("Business name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = form.address,
                        onValueChange = { form = form.copy(address = it) },
                        label = { Text("Address") },
                        minLines = 3,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = form.phone,
                        onValueChange = { form = form.copy(phone = it) },
                        label = { Text("Phone") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = form.email,
                        onValueChange = { form = form.copy(email = it) },
                        label = { Text("Email (sending address)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = form.replyToEmail,
                        onValueChange = { form = form.copy(replyToEmail = it) },
                        label = { Text("Reply-to email (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = "Leave reply-to blank to send replies to the address above.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = form.labourRate,
                        onValueChange = { form = form.copy(labourRate = it) },
                        label = { Text("Labour cost (£ per hour)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = "What an hour of your time costs the business. Used in the " +
                            "weekly profit figure; leave it at 0 to exclude labour.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (group == SettingsGroup.WORK) item {
            SectionCard(
                title = "Working week",
                subtitle = "The days you work and when you start. The team, the rota and the Telegram assistant all use these.",
                leadingIcon = Icons.Outlined.CalendarMonth,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        java.time.DayOfWeek.entries.forEach { day ->
                            val on = day in form.workingDays
                            Surface(
                                onClick = {
                                    val next = if (on) form.workingDays - day else form.workingDays + day
                                    if (next.isNotEmpty()) form = form.copy(workingDays = next)
                                },
                                shape = androidx.compose.foundation.shape.CircleShape,
                                color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier.weight(1f).height(40.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        day.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.UK).take(2),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                    val startValid = WorkingWeek.cleanTime(form.dayStart) != null
                    OutlinedTextField(
                        value = form.dayStart,
                        onValueChange = { form = form.copy(dayStart = it) },
                        label = { Text("First job usually starts") },
                        isError = !startValid,
                        supportingText = {
                            Text(if (startValid) "New bookings start then unless the client prefers another time." else "Use a time like 08:30.")
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        if (group == SettingsGroup.BUSINESS) item {
            SectionCard(
                title = "Website and enquiries",
                subtitle = "Your website, and where the enquiry form lives.",
                leadingIcon = Icons.Outlined.Language,
            ) {
                Column(
                    modifier = Modifier.padding(JwTokens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedTextField(
                        value = form.publicSiteUrl,
                        onValueChange = { form = form.copy(publicSiteUrl = it) },
                        label = { Text("Website address") },
                        placeholder = { Text("https://jwgardenservices.co.uk") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    val site = form.publicSiteUrl.trim().trimEnd('/')
                    val key = state.settings?.enquiryKey
                    if (site.isNotBlank() && !key.isNullOrBlank()) {
                        val link = "$site/enquire/$key"
                        Text(
                            text = link,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedButton(
                            onClick = {
                                ShareText.share(context, link, "Share enquiry link")
                            },
                        ) {
                            Icon(Icons.Outlined.Share, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Share enquiry link")
                        }
                    } else {
                        Text(
                            text = "Save a website address and the ready-made enquiry link will appear here.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        if (group == SettingsGroup.ASSISTANT) item {
            SectionCard(
                title = "Business knowledge",
                subtitle = "What Secretary knows about what you do.",
                leadingIcon = Icons.Outlined.AutoAwesome,
            ) {
                Column(
                    modifier = Modifier.padding(JwTokens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "Secretary uses this profile to answer questions about what you do, " +
                            "where you cover and how you talk. Learn it from your website, then " +
                            "correct anything that is wrong.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    val profile = state.settings?.businessProfile
                    if (profile.isNullOrBlank()) {
                        Text(
                            text = "Not learned yet — Secretary is using the built-in profile.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    } else {
                        Text(
                            text = profile.take(420) + if (profile.length > 420) "…" else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        val source = state.settings?.businessProfileSource
                        val updated = parseTimestamp(
                            state.settings?.businessProfileUpdatedAt,
                        )?.formatDateTime()
                        if (!source.isNullOrBlank() || updated != null) {
                            Text(
                                text = listOfNotNull(
                                    source?.takeIf { it.isNotBlank() }?.let { "From $it" },
                                    updated,
                                ).joinToString(" · "),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    if (knowledgeError != null || knowledgeNote != null) {
                        val failed = knowledgeError != null
                        Surface(
                            shape = RoundedCornerShape(JwTokens.controlRadius),
                            color = if (failed) {
                                MaterialTheme.colorScheme.errorContainer
                            } else {
                                MaterialTheme.colorScheme.primaryContainer
                            },
                            contentColor = if (failed) {
                                MaterialTheme.colorScheme.onErrorContainer
                            } else {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                Icon(
                                    imageVector = if (failed) {
                                        Icons.Outlined.ErrorOutline
                                    } else {
                                        Icons.Outlined.CheckCircle
                                    },
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = if (failed) "Scan failed" else "Business knowledge updated",
                                        style = MaterialTheme.typography.labelLarge,
                                    )
                                    Text(
                                        text = knowledgeError ?: knowledgeNote.orEmpty(),
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                    if (!failed) {
                                        Text(
                                            text = "Secretary will use this from the next answer.",
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = ::learnOnPhone,
                            enabled = !knowledgeBusy && !knowledgeOnPhoneBusy &&
                                form.publicSiteUrl.isNotBlank(),
                            modifier = Modifier.weight(1f),
                        ) {
                            if (knowledgeOnPhoneBusy) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                            } else {
                                Icon(Icons.Outlined.PhoneAndroid, contentDescription = null)
                            }
                            Spacer(Modifier.width(6.dp))
                            Text(if (knowledgeOnPhoneBusy) "Reading…" else "Scan on phone")
                        }
                        OutlinedButton(
                            onClick = ::learnFromWebsite,
                            enabled = !knowledgeBusy && !knowledgeOnPhoneBusy &&
                                form.publicSiteUrl.isNotBlank(),
                            modifier = Modifier.weight(1f),
                        ) {
                            if (knowledgeBusy) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            } else {
                                Icon(Icons.Outlined.AutoAwesome, contentDescription = null)
                            }
                            Spacer(Modifier.width(6.dp))
                            Text(if (knowledgeBusy) "Thinking…" else "Use AI")
                        }
                    }

                    TextButton(
                        onClick = { knowledgeOpen = true },
                        enabled = !knowledgeBusy && !knowledgeOnPhoneBusy,
                        contentPadding = PaddingValues(horizontal = 0.dp, vertical = 2.dp),
                    ) {
                        Icon(Icons.Outlined.Edit, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Edit knowledge")
                    }

                    Text(
                        text = "On-phone is free and needs no account or key; it keeps the services, " +
                            "areas, credentials and contact details it can read. Use AI for a " +
                            "better written profile — that one uses the free Gemini AI. Both read " +
                            "the home page plus about, services, areas and contact pages.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (group == SettingsGroup.ASSISTANT) item {
            SectionCard(
                title = "Team access",
                subtitle = "The people who can see the round.",
                leadingIcon = Icons.Outlined.Group,
            ) {
                Column(
                    modifier = Modifier.padding(JwTokens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "Invite an employee by email. When they sign up with that address they can see the schedule, client names, addresses and notes, and mark jobs complete. They cannot see rates, visits, invoices or these settings.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = inviteEmail,
                        onValueChange = { inviteEmail = it },
                        label = { Text("Work email") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = inviteName,
                        onValueChange = { inviteName = it },
                        label = { Text("Name (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = ::invite,
                        enabled = inviteEmail.isNotBlank() && !state.saving,
                    ) {
                        Text("Invite")
                    }
                    if (inviteError != null) {
                        Text(
                            text = inviteError.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }

                    HorizontalDivider()

                    if (state.team.isEmpty()) {
                        Text(
                            text = "No employees yet.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        state.team.forEach { member ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = member.name ?: member.email,
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    Text(
                                        text = "${member.email} · " +
                                            if (member.userId != null) "Active" else "Invite pending",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                TextButton(
                                    onClick = { removing = member },
                                    enabled = !state.saving,
                                ) {
                                    Text("Remove", color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            }
        }

        if (group == SettingsGroup.MONEY) item {
            SectionCard(
                title = "Invoicing",
                subtitle = "Numbering, VAT and payment terms.",
                leadingIcon = Icons.AutoMirrored.Outlined.ReceiptLong,
            ) {
                Column(
                    modifier = Modifier.padding(JwTokens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedTextField(
                        value = form.invoicePrefix,
                        onValueChange = { form = form.copy(invoicePrefix = it) },
                        label = { Text("Invoice number prefix") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    SettingSwitchRow(
                        title = "VAT registered",
                        checked = form.vatRegistered,
                        onCheckedChange = { form = form.copy(vatRegistered = it) },
                    )
                    if (form.vatRegistered) {
                        OutlinedTextField(
                            value = form.vatNumber,
                            onValueChange = { form = form.copy(vatNumber = it) },
                            label = { Text("VAT number") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = form.vatRate,
                            onValueChange = { form = form.copy(vatRate = it) },
                            label = { Text("VAT rate (%)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    OutlinedTextField(
                        value = form.paymentTerms,
                        onValueChange = { form = form.copy(paymentTerms = it) },
                        label = { Text("Payment terms") },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = form.bankDetails,
                        onValueChange = { form = form.copy(bankDetails = it) },
                        label = { Text("Bank details") },
                        placeholder = { Text("Sort code 00-00-00\nAccount 12345678") },
                        minLines = 3,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        if (group == SettingsGroup.MONEY) item {
            SectionCard(
                title = "Tax",
                subtitle = "What to put aside from each invoice.",
                leadingIcon = Icons.Outlined.Savings,
            ) {
                Column(
                    modifier = Modifier.padding(JwTokens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Work it out from my profit", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                text = "Off: a set % of every invoice (below). On: an estimate from this year's " +
                                    "profit and the tax bands instead.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        androidx.compose.material3.Switch(
                            checked = taxFromProfit,
                            onCheckedChange = { TaxReservePrefs.setFromProfit(context, it) },
                        )
                    }
                    if (taxFromProfit) {
                        var expectedText by remember(expectedProfit) {
                            mutableStateOf(if (expectedProfit > 0) expectedProfit.toLong().toString() else "")
                        }
                        OutlinedTextField(
                            value = expectedText,
                            onValueChange = { text ->
                                expectedText = text.filter { it.isDigit() }
                                TaxReservePrefs.setExpectedProfit(context, expectedText.toDoubleOrNull() ?: 0.0)
                            },
                            label = { Text("Expected profit this tax year (£)") },
                            placeholder = { Text("e.g. 26000") },
                            singleLine = true,
                            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                                keyboardType = androidx.compose.ui.text.input.KeyboardType.Number,
                            ),
                            supportingText = {
                                val e = expectedProfit
                                Text(
                                    if (e > 0) {
                                        val tax = uk.co.jwgardenservices.crm.domain.estimateSelfAssessmentTax(e)
                                        "About £${String.format(java.util.Locale.UK, "%,.0f", tax.total)} tax on that — " +
                                            "${(tax.total / e * 100).toInt()}% of each invoice's profit."
                                    } else {
                                        "6 April to 5 April, after costs. Leave blank and it's worked out from the invoices in the app."
                                    },
                                )
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (!taxFromProfit) Text(
                        text = "A set share of each invoice, kept aside as a buffer for your tax bill " +
                            "and payments on account. It goes into the Home tax pot when the invoice is paid.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    var rateText by remember(taxRate) { mutableStateOf(taxRate.toString()) }
                    if (!taxFromProfit) 
                    OutlinedTextField(
                        value = rateText,
                        onValueChange = { text ->
                            rateText = text
                            text.toDoubleOrNull()?.let { TaxReservePrefs.set(context, it) }
                        },
                        label = { Text("Set aside %") },
                        singleLine = true,
                        supportingText = {
                            Text("26% is the default. Raise it if you'd rather have more put by.")
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (!taxFromProfit) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(20.0, 26.0, 30.0).forEach { preset ->
                            androidx.compose.material3.FilterChip(
                                selected = taxRate == preset,
                                onClick = {
                                    TaxReservePrefs.set(context, preset)
                                    rateText = preset.toInt().toString()
                                },
                                label = { Text("${preset.toInt()}%") },
                            )
                        }
                    }
                    if (!taxFromProfit) {
                        Text("Take it from", style = MaterialTheme.typography.labelLarge)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            androidx.compose.material3.FilterChip(
                                selected = !taxOnFullInvoice,
                                onClick = { TaxReservePrefs.setFullInvoice(context, false) },
                                label = { Text("After job expenses") },
                            )
                            androidx.compose.material3.FilterChip(
                                selected = taxOnFullInvoice,
                                onClick = { TaxReservePrefs.setFullInvoice(context, true) },
                                label = { Text("Full invoice amount") },
                            )
                        }
                        Text(
                            text = if (taxOnFullInvoice) {
                                "The % of the whole invoice, materials and all: puts more by."
                            } else {
                                "The % of each invoice less its job expenses (materials, plants, skip hire — " +
                                    "whatever is logged on the visits). With none logged, it's the whole invoice."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        var poaText by remember(paymentsOnAccount) {
                            mutableStateOf(if (paymentsOnAccount > 0) paymentsOnAccount.toString().removeSuffix(".0") else "")
                        }
                        OutlinedTextField(
                            value = poaText,
                            onValueChange = { text ->
                                poaText = text.filter { it.isDigit() || it == '.' }
                                TaxReservePrefs.setPaymentsOnAccount(context, poaText.toDoubleOrNull() ?: 0.0)
                            },
                            label = { Text("Payments on account already paid (£)") },
                            placeholder = { Text("0") },
                            singleLine = true,
                            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                                keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal,
                            ),
                            supportingText = {
                                Text(
                                    "For this tax year (" + uk.co.jwgardenservices.crm.domain.ukTaxYearLabel(
                                        uk.co.jwgardenservices.crm.domain.ukTaxYearContaining(java.time.LocalDate.now()),
                                    ) + "). Taken off what the pot should hold. Starts at nothing each new tax year.",
                                )
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }

        if (group == SettingsGroup.WORK) item {
            SiteTrackingCard()
        }

        if (group == SettingsGroup.WORK) item {
            CalendarSyncSection()
        }

        if (group == SettingsGroup.APP) item {
            SectionCard(
                title = "Security",
                subtitle = "Lock the workspace when the app reopens.",
                leadingIcon = Icons.Outlined.Lock,
            ) {
                Column(modifier = Modifier.padding(JwTokens.cardPadding)) {
                    SettingSwitchRow(
                        title = "Require app lock",
                        description = "Ask for your fingerprint or phone PIN when the app reopens.",
                        checked = appLockOn,
                        onCheckedChange = { checked ->
                            AppLock.setEnabled(context, checked)
                            appLockOn = checked
                        },
                    )
                }
            }
        }

        if (group == SettingsGroup.APP) item {
            AboutCard()
        }

        if (group == SettingsGroup.MONEY) item {
            SectionCard(
                title = "Export for your accountant",
                subtitle = "Spreadsheets for the books.",
                leadingIcon = Icons.Outlined.FileDownload,
            ) {
                Column(
                    modifier = Modifier.padding(JwTokens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "Creates a spreadsheet (CSV) you can send by email, save to Drive or open in Excel.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val names = state.clients.associate { it.id to it.name }
                    OutlinedButton(
                        onClick = {
                            shareCsv(context, "invoices", invoicesCsv(state.invoices) { names[it] ?: "Client" })
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Export invoices") }
                    OutlinedButton(
                        onClick = {
                            shareCsv(context, "visits", visitsCsv(state.visits) { names[it] ?: "Client" })
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Export visits") }
                    OutlinedButton(
                        onClick = {
                            shareCsv(
                                context,
                                "tax-year",
                                taxYearCsv(state.invoices, { names[it] ?: "Client" }, taxRate),
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Export tax year (${ukTaxYearLabel(ukTaxYearContaining(LocalDate.now()))})")
                    }
                    Text(
                        text = "The tax year CSV adds what to set aside for tax at your rate in Settings → Tax, alongside what remains after it.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (group == SettingsGroup.MONEY) item {
            SectionCard(
                title = "Invoice email",
                subtitle = "The subject and body customers receive.",
                leadingIcon = Icons.Outlined.Email,
            ) {
                Column(
                    modifier = Modifier.padding(JwTokens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedTextField(
                        value = form.emailSubjectTemplate,
                        onValueChange = { form = form.copy(emailSubjectTemplate = it) },
                        label = { Text("Subject") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = form.emailBodyTemplate,
                        onValueChange = { form = form.copy(emailBodyTemplate = it) },
                        label = { Text("Body") },
                        minLines = 6,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = "Placeholders: {{client_name}}, {{business_name}}, {{invoice_number}}, {{total}}, {{due_clause}}.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (group == SettingsGroup.MONEY) item {
            SectionCard(
                title = "Quotes",
                subtitle = "Validity and the default terms.",
                leadingIcon = Icons.Outlined.RequestQuote,
            ) {
                Column(
                    modifier = Modifier.padding(JwTokens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedTextField(
                        value = form.quoteValidityDays,
                        onValueChange = { form = form.copy(quoteValidityDays = it) },
                        label = { Text("Quote validity (days)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = form.quoteTerms,
                        onValueChange = { form = form.copy(quoteTerms = it) },
                        label = { Text("Default quote terms") },
                        minLines = 3,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        if (group != null) {
            item {
                Text(
                    text = "Changes save on their own a moment after you stop typing, and sync when you have signal.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    }

    removing?.let { member ->
        JwAlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove access for ${member.email}?") },
            text = { Text("They will no longer be able to sign in to this workspace on this account.") },
            confirmButton = {
                TextButton(onClick = { remove(member) }) {
                    Text("Remove", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { removing = null }) { Text("Cancel") }
            },
        )
    }

    if (knowledgeOpen) {
        BusinessKnowledgeDialog(
            initial = state.settings?.businessProfile.orEmpty(),
            onDismiss = { knowledgeOpen = false },
            onSave = { profile ->
                knowledgeOpen = false
                scope.launch {
                    knowledgeError = null
                    try {
                        viewModel.saveBusinessKnowledge(
                            profile,
                            state.settings?.businessProfileSource,
                        )
                        knowledgeNote = if (profile.isBlank()) {
                            "Reset to the built-in profile."
                        } else {
                            "Business knowledge saved."
                        }
                        Toast.makeText(context, "Business knowledge saved", Toast.LENGTH_SHORT).show()
                    } catch (failure: Exception) {
                        knowledgeError = failure.friendly("Could not save the profile")
                    }
                }
            },
        )
    }
}

/** The five groups the Settings menu opens, in the order they're listed. */
enum class SettingsGroup(
    val title: String,
    val summary: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
) {
    BUSINESS("Your business", "Name, logo, website and enquiries", Icons.Outlined.Business),
    MONEY("Invoices and money", "Invoicing, emails, quotes, tax and exports", Icons.AutoMirrored.Outlined.ReceiptLong),
    WORK("Your working day", "Working week, time on site and calendar", Icons.Outlined.Place),
    ASSISTANT("Assistant and team", "What it knows, its voice, and who can sign in", Icons.Outlined.Mic),
    APP("This phone", "Appearance, app lock and updates", Icons.Outlined.PhoneAndroid),
}

/** The Settings front page: one row per group instead of every card at once. */
@Composable
private fun SettingsMenu(onOpen: (SettingsGroup) -> Unit) {
    JwCard(modifier = Modifier.fillMaxWidth(), padding = PaddingValues(0.dp)) {
        SettingsGroup.entries.forEachIndexed { index, entry ->
            if (index > 0) HorizontalDivider(Modifier.padding(start = 56.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpen(entry) }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
            ) {
                Icon(entry.icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(entry.title, style = MaterialTheme.typography.titleMedium)
                    Text(
                        entry.summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Icon(
                    Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun BusinessKnowledgeDialog(
    initial: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var text by remember(initial) { mutableStateOf(initial) }
    JwAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Business knowledge") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "This is what Secretary reads about the business. Keep it factual " +
                        "and short. Leave it empty to go back to the built-in profile.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("Profile") },
                    minLines = 10,
                    maxLines = 16,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(text) }) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}


/**
 * The "Hey Secretary" switch: asks for the microphone if needed, then starts
 * or stops the offline wake-word listener.
 */
@Composable
private fun HeySecretaryCard() {
    val context = LocalContext.current
    var on by remember { mutableStateOf(uk.co.jwgardenservices.crm.voice.WakeWord.isEnabled(context)) }
    fun apply(enabled: Boolean) {
        uk.co.jwgardenservices.crm.voice.WakeWord.setEnabled(context, enabled)
        on = enabled
        if (enabled) {
            uk.co.jwgardenservices.crm.voice.WakeWord.startIfEnabled(context)
        } else {
            uk.co.jwgardenservices.crm.voice.WakeWord.stop(context)
        }
    }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            apply(true)
        } else {
            Toast.makeText(context, "\"Hey Secretary\" needs the microphone.", Toast.LENGTH_LONG).show()
        }
    }
    SectionCard(
        title = "Hey Secretary",
        subtitle = "Start a call hands-free, even from the lock screen.",
        leadingIcon = Icons.Outlined.Mic,
    ) {
        Column(
            modifier = Modifier.padding(JwTokens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SettingSwitchRow(
                title = "Listen for \"Hey Secretary\"",
                description = "Say it, wait for the buzz and the pickup, then speak. Runs offline: " +
                    "no sound leaves the phone until you're in a call. Works best when it's quiet; " +
                    "next to a running engine it may need saying twice.",
                checked = on,
                onCheckedChange = { checked ->
                    if (!checked) {
                        apply(false)
                    } else if (androidx.core.content.ContextCompat.checkSelfPermission(
                            context,
                            android.Manifest.permission.RECORD_AUDIO,
                        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                    ) {
                        apply(true)
                    } else {
                        askMic.launch(android.Manifest.permission.RECORD_AUDIO)
                    }
                },
            )
            if (on) {
                Text(
                    text = "Samsung and some other phones stop background listening to save battery. " +
                        "If it stops hearing you, set this app's battery use to Unrestricted.",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedButton(onClick = {
                    runCatching {
                        context.startActivity(
                            android.content.Intent(
                                android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                android.net.Uri.fromParts("package", context.packageName, null),
                            ),
                        )
                    }
                }) {
                    Text("Battery settings")
                }
            }
        }
    }
}

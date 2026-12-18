package uk.co.jwgardenservices.crm.ui.main

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import uk.co.jwgardenservices.crm.ui.common.JwAlertDialog
import uk.co.jwgardenservices.crm.data.reminders.ReminderWorker
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.TextButton
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.luminance
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import uk.co.jwgardenservices.crm.ui.CrmViewModel
import uk.co.jwgardenservices.crm.ui.business.BusinessRunningScreen
import uk.co.jwgardenservices.crm.ui.clients.ClientsScreen
import uk.co.jwgardenservices.crm.ui.common.ActionRow
import uk.co.jwgardenservices.crm.ui.common.SystemBarAppearance
import uk.co.jwgardenservices.crm.ui.dashboard.DashboardScreen
import uk.co.jwgardenservices.crm.ui.enquiries.EnquiriesScreen
import uk.co.jwgardenservices.crm.ui.invoices.InvoicesScreen
import uk.co.jwgardenservices.crm.ui.navigation.AppDestination
import uk.co.jwgardenservices.crm.ui.quotes.QuotesScreen
import uk.co.jwgardenservices.crm.ui.schedule.ScheduleScreen
import uk.co.jwgardenservices.crm.ui.settings.SettingsScreen
import uk.co.jwgardenservices.crm.ui.theme.JwTheme
import uk.co.jwgardenservices.crm.ui.theme.JwTokens
import uk.co.jwgardenservices.crm.ui.visits.VisitsScreen
import uk.co.jwgardenservices.crm.ui.voice.LocalSecretaryLinks
import uk.co.jwgardenservices.crm.ui.voice.SecretaryLinks
import uk.co.jwgardenservices.crm.ui.voice.TeamScreen
import uk.co.jwgardenservices.crm.ui.voice.AssistantBubble
import uk.co.jwgardenservices.crm.ui.voice.AssistantSheet
import uk.co.jwgardenservices.crm.voice.TeamNav
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import uk.co.jwgardenservices.crm.ui.voice.AssistantSettingsScreen
import uk.co.jwgardenservices.crm.ui.common.AppBottomBar
import uk.co.jwgardenservices.crm.ui.common.glassBackdrop
import uk.co.jwgardenservices.crm.ui.common.BottomBarEntry
import uk.co.jwgardenservices.crm.ui.common.glassBackdropFoot
import uk.co.jwgardenservices.crm.ui.common.SectionLabel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScaffold(onSignOut: () -> Unit, isStaff: Boolean) {
    val navController = rememberNavController()
    val crmViewModel: CrmViewModel = viewModel { CrmViewModel() }
    val crmState by crmViewModel.state.collectAsStateWithLifecycle()
    val failedWrites by crmViewModel.failedWrites.collectAsStateWithLifecycle()
    var failedOpen by remember { mutableStateOf(false) }
    var pendingOpen by remember { mutableStateOf(false) }
    val pendingList by crmViewModel.pendingWriteList.collectAsStateWithLifecycle()
    val pendingErrors by uk.co.jwgardenservices.crm.data.offline.SyncEngine.lastErrors.collectAsStateWithLifecycle()
    var discardId by remember { mutableStateOf<String?>(null) }
    var signOutWarning by remember { mutableStateOf(false) }
    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { }
    val appContext = LocalContext.current
    LaunchedEffect(Unit) {
        if (!ReminderWorker.canNotify(appContext)) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    val unsynced = crmState.pendingWrites + failedWrites.size +
        crmState.invoices.count { it.id.startsWith("local-") } +
        crmState.quotes.count { it.id.startsWith("local-") }
    val openHome by PendingNavigation.openHome.collectAsStateWithLifecycle()
    LaunchedEffect(openHome) {
        if (openHome && !isStaff) {
            navController.navigate(AppDestination.Dashboard.route) {
                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                launchSingleTop = true
            }
            PendingNavigation.openHome.value = false
        }
    }
    val openBilling by PendingNavigation.openBilling.collectAsStateWithLifecycle()
    LaunchedEffect(openBilling) {
        if (openBilling && !isStaff) {
            navController.navigate(AppDestination.Invoices.route) {
                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                launchSingleTop = true
            }
            PendingNavigation.openBilling.value = false
        }
    }
    val openReminders by PendingNavigation.openReminders.collectAsStateWithLifecycle()
    var addReminderOnOpen by remember { mutableStateOf(false) }
    LaunchedEffect(openReminders) {
        val request = openReminders
        if (request != null && !isStaff) {
            addReminderOnOpen = request == "add"
            navController.navigate(AppDestination.Reminders.route) {
                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                launchSingleTop = true
            }
            PendingNavigation.openReminders.value = null
        }
    }
    val pendingSend by PendingNavigation.sendInvoice.collectAsStateWithLifecycle()
    LaunchedEffect(pendingSend) {
        if (pendingSend != null && !isStaff) {
            navController.navigate(AppDestination.Invoices.route) {
                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                launchSingleTop = true
            }
        }
    }
    val markingCount = remember(crmState.jobs) {
        uk.co.jwgardenservices.crm.ui.dashboard.jobsNeedingMarking(crmState.jobs).size
    }
    val requestSignOut: () -> Unit = {
        if (unsynced > 0) signOutWarning = true else onSignOut()
    }
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    var moreOpen by remember { mutableStateOf(false) }
    // The floating Assistant: general questions from any screen but Team.
    var assistantOpen by remember { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState()
    val barItems = if (isStaff) {
        listOf(AppDestination.Schedule, AppDestination.Clients)
    } else {
        AppDestination.primaryItems
    }
    val moreItems = if (isStaff) emptyList() else AppDestination.moreItems

    SystemBarAppearance(darkStatusBar = MaterialTheme.colorScheme.background.luminance() < 0.5f)

    fun navigate(destination: AppDestination) {
        navController.navigate(destination.route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    // One way to get anywhere the team mentions: their cards, the Home and
    // Business microphones, and the links between the team's desks.
    val secretaryLinks = SecretaryLinks { screen ->
        assistantOpen = false
        val target = TeamNav.targetFor(screen)
        if (target != null) {
            TeamNav.requested.value = target
            navigate(AppDestination.Secretary)
        } else {
            when (screen) {
                "quotes" -> navigate(AppDestination.Quotes)
                "invoices" -> navigate(AppDestination.Invoices)
                "schedule" -> navigate(AppDestination.Schedule)
                "clients" -> navigate(AppDestination.Clients)
                "enquiries" -> navigate(AppDestination.Enquiries)
                "visits" -> navigate(AppDestination.Visits)
            }
        }
    }

    // A team notification (or anything else) asking for a thread opens the Team tab.
    val teamRequest by TeamNav.requested.collectAsStateWithLifecycle()
    LaunchedEffect(teamRequest) {
        if (teamRequest != null && !isStaff && currentRoute != AppDestination.Secretary.route) {
            navigate(AppDestination.Secretary)
        }
    }

    // A brand-new workspace: the essentials once, before the app itself.
    var setupDone by remember { mutableStateOf(uk.co.jwgardenservices.crm.ui.settings.FirstRunSetup.isDone(appContext)) }
    val setupSettings = crmState.settings
    if (!isStaff && !setupDone && setupSettings != null &&
        uk.co.jwgardenservices.crm.ui.settings.FirstRunSetup.needed(setupSettings)
    ) {
        uk.co.jwgardenservices.crm.ui.settings.FirstRunSetupScreen(
            viewModel = crmViewModel,
            settings = setupSettings,
            onDone = {
                uk.co.jwgardenservices.crm.ui.settings.FirstRunSetup.markDone(appContext)
                setupDone = true
            },
        )
        return
    }

    CompositionLocalProvider(LocalSecretaryLinks provides secretaryLinks) {
    Scaffold(
        containerColor = glassBackdropFoot(),
        // The forest header draws behind the status bar; the content itself
        // still clears the navigation bar and the bottom bar.
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        // No global app bar: each screen leads with its own hero or title, like
        // the reference. Settings and sign-out live in More.

        bottomBar = {
            val entries = barItems.map { destination ->
                BottomBarEntry(
                    label = destination.label,
                    icon = destination.icon,
                    selected = currentRoute == destination.route ||
                        (destination == AppDestination.Invoices && currentRoute == AppDestination.Visits.route),
                    onClick = { navigate(destination) },
                    badge = if (destination == AppDestination.Schedule && !isStaff) markingCount else 0,
                )
            } + if (moreItems.isNotEmpty()) {
                listOf(
                    BottomBarEntry(
                        label = "More",
                        icon = Icons.Outlined.MoreHoriz,
                        selected = moreItems.any { it.route == currentRoute } ||
                            currentRoute == AppDestination.Quotes.route ||
                            currentRoute == "assistant-settings",
                        onClick = { moreOpen = true },
                    ),
                )
            } else {
                emptyList()
            }
            AppBottomBar(entries)
        },
    ) { padding ->
        // The one status-bar layer in the app: the page ground runs up behind
        // it. Screens and headers add no inset of their own.
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                // The bottom bar's space is already given: a screen's imePadding
                // must only add what the keyboard covers beyond it, not the whole
                // keyboard on top (that left a bar-high gap above the keyboard).
                .consumeWindowInsets(padding)
                .background(MaterialTheme.colorScheme.background)
                .statusBarsPadding()
                // One brand-colour wash behind every page, for the glass cards to sit on.
                .glassBackdrop(),
        ) {
            if (failedWrites.isNotEmpty()) {
                FailedWritesBanner(
                    count = failedWrites.size,
                    onClick = { failedOpen = true },
                )
            }
            if (crmState.pendingWrites > 0) {
                PendingWritesBanner(
                    count = crmState.pendingWrites,
                    offline = crmState.offline,
                    onClick = { pendingOpen = true },
                )
            }
            Box(modifier = Modifier.weight(1f)) {
            NavHost(
                navController = navController,
                startDestination = if (isStaff) {
                    AppDestination.Schedule.route
                } else {
                    AppDestination.Dashboard.route
                },
                modifier = Modifier.fillMaxSize(),
            ) {
                composable(AppDestination.Schedule.route) {
                    ScheduleScreen(viewModel = crmViewModel, isStaff = isStaff)
                }
                composable(AppDestination.Clients.route) {
                    ClientsScreen(viewModel = crmViewModel, isStaff = isStaff)
                }

                if (!isStaff) {
                    composable(AppDestination.Dashboard.route) {
                        DashboardScreen(
                            viewModel = crmViewModel,
                            onOpenSchedule = { navigate(AppDestination.Schedule) },
                            onOpenInvoices = { navigate(AppDestination.Invoices) },
                            onOpenSecretary = { secretaryLinks.open("talk") },
                            onOpenBusiness = { navigate(AppDestination.Business) },
                            onOpenReminders = { navigate(AppDestination.Reminders) },
                        )
                    }
                    composable(AppDestination.Business.route) {
                        BusinessRunningScreen(
                            viewModel = crmViewModel,
                            onOpenInvoices = { navigate(AppDestination.Invoices) },
                            onOpenSchedule = { navigate(AppDestination.Schedule) },
                            onOpenClients = { navigate(AppDestination.Clients) },
                        )
                    }
                    composable(AppDestination.Invoices.route) {
                        BillingPages(viewModel = crmViewModel)
                    }
                    composable(AppDestination.Visits.route) {
                        BillingPages(viewModel = crmViewModel, startOnVisits = true)
                    }
                    composable(AppDestination.Enquiries.route) {
                        WorkInPages(
                            viewModel = crmViewModel,
                            onStartQuote = { enquiry -> crmViewModel.startQuoteFromEnquiry(enquiry) },
                        )
                    }
                    composable(AppDestination.Quotes.route) {
                        WorkInPages(
                            viewModel = crmViewModel,
                            startOnQuotes = true,
                            onStartQuote = { enquiry -> crmViewModel.startQuoteFromEnquiry(enquiry) },
                        )
                    }
                    composable(AppDestination.Secretary.route) {
                        TeamScreen(
                            viewModel = crmViewModel,
                            onOpenSettings = { navController.navigate("assistant-settings") },
                        )
                    }
                    composable(AppDestination.Reminders.route) {
                        uk.co.jwgardenservices.crm.ui.reminders.RemindersScreen(
                            startAdding = addReminderOnOpen,
                            onStartedAdding = { addReminderOnOpen = false },
                        )
                    }
                    composable(AppDestination.Settings.route) {
                        SettingsScreen(
                            viewModel = crmViewModel,
                            onOpenAssistantSettings = { navController.navigate("assistant-settings") },
                        )
                    }
                    composable("assistant-settings") {
                        AssistantSettingsScreen(onBack = { navController.popBackStack() })
                    }
                }
            }
            // Only on Home: elsewhere it covered the bottom of lists, and the Team tab is one tap away.
            if (!isStaff && !assistantOpen && currentRoute == AppDestination.Dashboard.route) {
                AssistantBubble(
                    // One chat for everything: the button opens the Team chat.
                    onClick = { secretaryLinks.open("team") },
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = JwTokens.screenPadding, bottom = JwTokens.screenPadding),
                )
            }
            }
        }
    }
    }

    if (assistantOpen) {
        AssistantSheet(viewModel = crmViewModel, onDismiss = { assistantOpen = false })
    }

    if (moreOpen) {
        ModalBottomSheet(
            onDismissRequest = { moreOpen = false },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(topStart = JwTokens.sheetRadius, topEnd = JwTokens.sheetRadius),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = JwTokens.screenPadding)
                    .padding(bottom = 24.dp),
            ) {
                SectionLabel("More")
                Spacer(Modifier.height(4.dp))
                Text("Everything else", style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(12.dp))
                moreItems.forEach { destination ->
                    ActionRow(
                        title = destination.label,
                        icon = destination.icon,
                        active = destination.route == currentRoute,
                        onClick = {
                            moreOpen = false
                            navigate(destination)
                        },
                    )
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                ActionRow(
                    title = "Sign out",
                    icon = Icons.AutoMirrored.Outlined.Logout,
                    onClick = {
                        moreOpen = false
                        requestSignOut()
                    },
                )
            }
        }
    }

    if (signOutWarning) {
        JwAlertDialog(
            onDismissRequest = { signOutWarning = false },
            title = { Text("Sign out with unsynced changes?") },
            text = {
                Text(
                    "$unsynced ${if (unsynced == 1) "change has" else "changes have"} not reached the server yet. " +
                        "Signing out now will lose them. Go back and wait for them to sync, or sign out anyway.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        signOutWarning = false
                        onSignOut()
                    },
                ) { Text("Sign out anyway", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { signOutWarning = false }) { Text("Stay signed in") }
            },
        )
    }

    if (pendingOpen) {
        if (pendingList.isEmpty()) pendingOpen = false
        val format = remember { java.text.SimpleDateFormat("d MMM HH:mm", java.util.Locale.UK) }
        JwAlertDialog(
            onDismissRequest = { pendingOpen = false },
            title = { Text("Waiting to sync") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = if (crmState.offline) {
                            "No connection: these go up by themselves when you're back online."
                        } else {
                            "These go up in order. One that keeps failing is set aside after " +
                                "${uk.co.jwgardenservices.crm.data.offline.SyncEngine.MAX_TRIES} tries so the rest can carry on."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    pendingList.forEach { entry ->
                        Column {
                            Text(entry.label, style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "Saved ${format.format(java.util.Date(entry.createdAt))}" +
                                    if (entry.attempts > 0) " · ${entry.attempts} ${if (entry.attempts == 1) "try" else "tries"}" else "",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            pendingErrors[entry.id]?.let { error ->
                                Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                            }
                            TextButton(onClick = { discardId = entry.id }) {
                                Text("Discard", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { crmViewModel.syncNowFromUser() }) { Text("Sync now") }
            },
            dismissButton = {
                TextButton(onClick = { pendingOpen = false }) { Text("Close") }
            },
        )
    }

    if (failedOpen) {
        if (failedWrites.isEmpty()) failedOpen = false
        JwAlertDialog(
            onDismissRequest = { failedOpen = false },
            title = { Text("Changes that could not sync") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    failedWrites.forEach { entry ->
                        Column {
                            Text(entry.label, style = MaterialTheme.typography.titleSmall)
                            Text(
                                entry.failedReason ?: "Could not be saved",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                            Row {
                                TextButton(onClick = { crmViewModel.retryFailedWrite(entry.id) }) {
                                    Text("Retry")
                                }
                                TextButton(onClick = { discardId = entry.id }) {
                                    Text("Discard", color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { crmViewModel.retryFailedWrite() }) { Text("Retry all") }
            },
            dismissButton = {
                TextButton(onClick = { failedOpen = false }) { Text("Close") }
            },
        )
    }
    discardId?.let { id ->
        JwAlertDialog(
            onDismissRequest = { discardId = null },
            title = { Text("Discard this change?") },
            text = { Text("The unsynced edit will be lost. Keep it if you want to retry later.") },
            confirmButton = { TextButton(onClick = {
                discardId = null
                crmViewModel.discardFailedWrite(id)
            }) { Text("Discard") } },
            dismissButton = { TextButton(onClick = { discardId = null }) { Text("Keep edit") } },
        )
    }
}

@Composable
private fun FailedWritesBanner(count: Int, onClick: () -> Unit) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
    ) {
        Text(
            text = "$count ${if (count == 1) "change" else "changes"} could not sync — tap to review",
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = JwTokens.screenPadding, vertical = 8.dp),
        )
    }
}

@Composable
private fun PendingWritesBanner(count: Int, offline: Boolean, onClick: () -> Unit = {}) {
    Surface(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        color = JwTheme.colors.forestRecessed,
        contentColor = JwTheme.colors.onForestMuted,
    ) {
        Text(
            text = if (offline) {
                "$count ${if (count == 1) "change" else "changes"} saved — will sync when you are back online"
            } else {
                "$count ${if (count == 1) "change" else "changes"} waiting to sync — tap to see"
            },
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = JwTokens.screenPadding, vertical = 8.dp),
        )
    }
}

/** A request from outside the screens (a notification) to show a page. */
object PendingNavigation {
    val openHome = kotlinx.coroutines.flow.MutableStateFlow(false)
    val openBilling = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** The reminders widget: "list" opens Reminders, "add" opens it with the add box. */
    val openReminders = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    /** The 5pm wrap-up: Home, with today's visits ready to confirm. */
    val openWrapUp = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** An invoice the secretary has ready: open its Send screen with this message. */
    data class SendInvoice(val invoiceId: String, val message: String?)

    val sendInvoice = kotlinx.coroutines.flow.MutableStateFlow<SendInvoice?>(null)

    /** A job whose sheet the Rota should open, e.g. from Home's Next visit card. */
    val openJobSheet = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
}

package uk.co.jwgardenservices.crm.ui.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.RequestQuote
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * The app opens on Home, the first tab. Secretary is the next one along.
 * The bar then keeps the owner's working day: the round, the calendar, clients
 * and billing (invoices and visits, as tabs). Business (running costs,
 * profit, the coach) sits behind More with Work in (enquiries and quotes). The Team tab
 * (route "assistant") holds a chat thread per helper, with their desks and
 * the voice call. Staff keep their shorter bar (Schedule +
 * Clients).
 */
enum class AppDestination(
    val route: String,
    val label: String,
    val icon: ImageVector,
    val primary: Boolean,
) {
    Dashboard("dashboard", "Home", Icons.Outlined.Dashboard, true),
    Secretary("assistant", "Team", Icons.Outlined.Forum, true),
    Schedule("schedule", "Rota", Icons.Outlined.CalendarMonth, true),
    Clients("clients", "Clients", Icons.Outlined.People, true),
    Invoices("invoices", "Billing", Icons.AutoMirrored.Outlined.ReceiptLong, true),
    Business("business", "Business", Icons.Outlined.Insights, false),
    Reminders("reminders", "Reminders", Icons.Outlined.Alarm, false),
    Enquiries("enquiries", "Work in", Icons.Outlined.Inbox, false),
    Quotes("quotes", "Quotes", Icons.Outlined.RequestQuote, false),
    Visits("visits", "Visits", Icons.Outlined.Checklist, false),
    Settings("settings", "Settings", Icons.Outlined.Settings, false),
    ;

    companion object {
        val primaryItems: List<AppDestination> = entries.filter { it.primary }
        /** Visits sit inside Billing and Quotes inside Work in, so neither is listed on its own. */
        val moreItems: List<AppDestination> = entries.filter { !it.primary && it != Visits && it != Quotes }
    }
}

package uk.co.jwgardenservices.crm.ui.main

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import uk.co.jwgardenservices.crm.data.model.Enquiry
import uk.co.jwgardenservices.crm.ui.CrmViewModel
import uk.co.jwgardenservices.crm.ui.common.SegmentedPillTabs
import uk.co.jwgardenservices.crm.ui.enquiries.EnquiriesScreen
import uk.co.jwgardenservices.crm.ui.invoices.InvoicesScreen
import uk.co.jwgardenservices.crm.ui.quotes.QuotesScreen
import uk.co.jwgardenservices.crm.ui.theme.JwTokens
import uk.co.jwgardenservices.crm.ui.visits.VisitsScreen

@Composable
private fun PageTabs(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    SegmentedPillTabs(
        options = options.indices.toList(),
        selected = selected,
        onSelect = onSelect,
        label = { options[it] },
        modifier = Modifier.padding(
            start = JwTokens.screenPadding,
            end = JwTokens.screenPadding,
            top = JwTokens.sectionGap,
        ),
    )
}

/**
 * Billing: the money asked for (Invoices), the work waiting to be billed
 * (Ready to bill) and the work done (Visits), side by side.
 */
@Composable
fun BillingPages(viewModel: CrmViewModel, startOnVisits: Boolean = false) {
    var tab by rememberSaveable { mutableIntStateOf(if (startOnVisits) 2 else 0) }
    // An invoice to check and send always shows the Invoices page.
    val pendingSend by PendingNavigation.sendInvoice.collectAsStateWithLifecycle()
    LaunchedEffect(pendingSend) { if (pendingSend != null) tab = 0 }
    val strip: @Composable () -> Unit = { PageTabs(listOf("Invoices", "Ready to bill", "Visits"), tab) { tab = it } }
    when (tab) {
        0 -> InvoicesScreen(viewModel, tabs = strip)
        1 -> InvoicesScreen(viewModel, tabs = strip, readyOnly = true)
        else -> VisitsScreen(viewModel, tabs = strip)
    }
}

/** Work in: new enquiries and the quotes that follow them. */
@Composable
fun WorkInPages(viewModel: CrmViewModel, startOnQuotes: Boolean = false, onStartQuote: (Enquiry) -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(if (startOnQuotes) 1 else 0) }
    val strip: @Composable () -> Unit = { PageTabs(listOf("Enquiries", "Quotes"), tab) { tab = it } }
    if (tab == 0) {
        EnquiriesScreen(viewModel, onStartQuote = { enquiry ->
            onStartQuote(enquiry)
            tab = 1
        }, tabs = strip)
    } else {
        QuotesScreen(viewModel, tabs = strip)
    }
}

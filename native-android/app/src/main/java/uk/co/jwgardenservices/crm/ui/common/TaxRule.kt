package uk.co.jwgardenservices.crm.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.LocalDate
import uk.co.jwgardenservices.crm.core.TaxReservePrefs
import uk.co.jwgardenservices.crm.data.model.Invoice
import uk.co.jwgardenservices.crm.data.model.RunningCost
import uk.co.jwgardenservices.crm.data.model.Visit
import uk.co.jwgardenservices.crm.domain.AfterTax
import uk.co.jwgardenservices.crm.domain.TaxPot
import uk.co.jwgardenservices.crm.domain.annualRunningCosts

/** The owner's tax rule from Settings → Tax, kept up to date; null when it is set to 0%. */
@Composable
fun rememberTaxRule(
    invoices: List<Invoice>,
    visits: List<Visit>,
    costs: List<RunningCost>,
    today: LocalDate,
): AfterTax.Rule? {
    val rate by TaxReservePrefs.ratePercent.collectAsStateWithLifecycle()
    val fromProfit by TaxReservePrefs.fromProfit.collectAsStateWithLifecycle()
    val fullInvoice by TaxReservePrefs.fullInvoice.collectAsStateWithLifecycle()
    val expected by TaxReservePrefs.expectedProfit.collectAsStateWithLifecycle()
    return remember(invoices, visits, costs, today, rate, fromProfit, fullInvoice, expected) {
        AfterTax.rule(fromProfit, rate, fullInvoice) {
            TaxPot.work(invoices, visits, costs.annualRunningCosts(), today, expected.takeIf { it > 0 }, costs)
        }
    }
}

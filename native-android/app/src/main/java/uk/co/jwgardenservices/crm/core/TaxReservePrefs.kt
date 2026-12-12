package uk.co.jwgardenservices.crm.core

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The percentage of each net invoice to set aside for tax. Stored on this
 * device only — it is a personal rule of thumb, not business data, and tax is
 * charged on profit, so the knob absorbs the user's own running costs.
 */
object TaxReservePrefs {
    private const val PREFS = "app-tax"
    private const val KEY_RATE = "tax_reserve_percent"
    private const val KEY_FROM_PROFIT = "tax_from_profit"
    private const val KEY_EXPECTED = "tax_expected_profit"
    private const val KEY_FULL_INVOICE = "tax_on_full_invoice"
    private const val KEY_POA_PREFIX = "tax_poa_paid_"
    /** 20% income tax + 6% Class 4 on each basic-rate £1: always enough, a little over. */
    const val DEFAULT_RATE = 26.0

    private val rateState = MutableStateFlow(DEFAULT_RATE)

    val ratePercent: StateFlow<Double> = rateState.asStateFlow()

    /**
     * Work the pot out from the year's profit and the real bands (default),
     * rather than a flat percentage of every invoice.
     */
    private val fromProfitState = MutableStateFlow(false)
    val fromProfit: StateFlow<Boolean> = fromProfitState.asStateFlow()

    /** The owner's own figure for this tax year's profit; 0 = work it out. */
    private val expectedState = MutableStateFlow(0.0)
    val expectedProfit: StateFlow<Double> = expectedState.asStateFlow()

    fun setExpectedProfit(context: Context, value: Double) {
        val clean = value.coerceIn(0.0, 10_000_000.0)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putFloat(KEY_EXPECTED, clean.toFloat()).apply()
        expectedState.value = clean
    }

    /** Take the % of the whole invoice rather than its profit after job expenses. */
    private val fullInvoiceState = MutableStateFlow(false)
    val fullInvoice: StateFlow<Boolean> = fullInvoiceState.asStateFlow()

    fun setFullInvoice(context: Context, value: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_FULL_INVOICE, value).apply()
        fullInvoiceState.value = value
    }

    /**
     * Payments on account already made to HMRC for the current tax year,
     * kept per tax year so last year's figure never carries over.
     */
    private val poaState = MutableStateFlow(0.0)
    val paymentsOnAccount: StateFlow<Double> = poaState.asStateFlow()

    private fun poaKey(): String = KEY_POA_PREFIX + uk.co.jwgardenservices.crm.domain.ukTaxYearLabel(
        uk.co.jwgardenservices.crm.domain.ukTaxYearContaining(java.time.LocalDate.now()),
    )

    fun setPaymentsOnAccount(context: Context, value: Double) {
        val clean = value.coerceIn(0.0, 1_000_000.0)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putFloat(poaKey(), clean.toFloat()).apply()
        poaState.value = clean
    }

    fun setFromProfit(context: Context, value: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_FROM_PROFIT, value).apply()
        fromProfitState.value = value
    }

    fun load(context: Context) {
        rateState.value = read(context)
        fromProfitState.value = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_FROM_PROFIT, false)
        expectedState.value = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getFloat(KEY_EXPECTED, 0f).toDouble()
        fullInvoiceState.value = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_FULL_INVOICE, false)
        poaState.value = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getFloat(poaKey(), 0f).toDouble()
    }

    fun read(context: Context): Double =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getFloat(KEY_RATE, DEFAULT_RATE.toFloat()).toDouble()

    fun set(context: Context, value: Double) {
        val clamped = value.coerceIn(0.0, 90.0)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putFloat(KEY_RATE, clamped.toFloat()).apply()
        rateState.value = clamped
    }
}

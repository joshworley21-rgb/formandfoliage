package uk.co.jwgardenservices.crm.domain

import uk.co.jwgardenservices.crm.data.model.RunningCost

/**
 * How often a cost is paid. The monthly equivalent is the only figure the
 * rest of the app uses, so a weekly insurance premium and an annual one can
 * sit in the same breakdown without anyone doing sums in their head.
 */
enum class CostFrequency(
    val key: String,
    val label: String,
    /** How many times this is paid in a year. */
    val perYear: Double,
) {
    Weekly("weekly", "Weekly", 52.0),
    Fortnightly("fortnightly", "Fortnightly", 26.0),
    Monthly("monthly", "Monthly", 12.0),
    Quarterly("quarterly", "Quarterly", 4.0),
    Annual("annual", "Annual", 1.0),
    /** Paid once (a new mower): not in the monthly figure; counted on its day. */
    OneOff("one_off", "One-off", 0.0),
    ;

    companion object {
        fun from(key: String?): CostFrequency =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: Monthly
    }
}

enum class CostCategory(val key: String, val label: String) {
    Vehicle("vehicle", "Vehicle"),
    Fuel("fuel", "Fuel"),
    Insurance("insurance", "Insurance"),
    Tools("tools", "Tools"),
    Software("software", "Software"),
    Premises("premises", "Premises"),
    Other("other", "Other"),
    ;

    companion object {
        fun from(key: String?): CostCategory =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: Other
    }
}

fun RunningCost.monthlyAmount(): Double {
    val frequency = CostFrequency.from(frequency)
    return round2(amount * frequency.perYear / 12.0)
}

fun List<RunningCost>.monthlyRunningCosts(): Double = round2(sumOf { it.monthlyAmount() })

fun List<RunningCost>.annualRunningCosts(): Double = round2(monthlyRunningCosts() * 12.0)

fun List<RunningCost>.dailyRunningCosts(): Double = round2(annualRunningCosts() / 365.0)

/** One-off expenses paid between [from] and [to], inclusive. */
fun List<RunningCost>.oneOffsBetween(from: java.time.LocalDate, to: java.time.LocalDate): Double = round2(
    filter { CostFrequency.from(it.frequency) == CostFrequency.OneOff }
        .filter { c -> parseDate(c.spentOn)?.let { !it.isBefore(from) && !it.isAfter(to) } == true }
        .sumOf { it.amount },
)

data class CostBreakdown(
    val category: CostCategory,
    val monthly: Double,
    /** 0..1 of the monthly total. */
    val share: Double,
)

/** Categories ranked by what they cost each month. Empty categories are dropped. */
fun costBreakdown(costs: List<RunningCost>): List<CostBreakdown> {
    val byCategory = costs.groupBy { CostCategory.from(it.category) }
    val total = costs.monthlyRunningCosts()
    return byCategory
        .map { (category, rows) ->
            val monthly = round2(rows.sumOf { it.monthlyAmount() })
            CostBreakdown(
                category = category,
                monthly = monthly,
                share = if (total > 0.0) monthly / total else 0.0,
            )
        }
        .filter { it.monthly > 0.0 }
        .sortedWith(compareByDescending<CostBreakdown> { it.monthly }.thenBy { it.category.label })
}

/**
 * The money on a card: exact pounds, with pence only when there are some
 * ("£1,080", "£1,080.50"), because "£1.1k" hides what is actually owed or
 * earned. Only six-figure sums shorten ("£125k"), as they would not fit a card.
 */
fun moneyCompact(value: Double?): String {
    val amount = value ?: 0.0
    val abs = kotlin.math.abs(amount)
    val pence = Math.round(abs * 100) % 100 != 0L
    return when {
        abs >= 1_000_000 -> String.format(java.util.Locale.UK, "£%.1fm", amount / 1_000_000)
        abs >= 100_000 -> String.format(java.util.Locale.UK, "£%.0fk", amount / 1_000)
        abs >= 10_000 || !pence -> String.format(java.util.Locale.UK, "£%,.0f", amount)
        else -> String.format(java.util.Locale.UK, "£%,.2f", amount)
    }
}

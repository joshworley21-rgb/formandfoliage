package uk.co.jwgardenservices.crm.ui.business

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import uk.co.jwgardenservices.crm.domain.MtdQuarters
import uk.co.jwgardenservices.crm.domain.money
import uk.co.jwgardenservices.crm.ui.common.JwCard
import uk.co.jwgardenservices.crm.ui.theme.JwTokens

private val SHORT = DateTimeFormatter.ofPattern("d MMM", Locale.UK)

/**
 * The tax year in Making Tax Digital quarters, cash basis: what each
 * quarterly update through Monzo Business should roughly come to.
 */
@Composable
internal fun MtdQuartersCard(quarters: List<MtdQuarters.Quarter>, today: LocalDate = LocalDate.now()) {
    if (quarters.isEmpty()) return
    val current = MtdQuarters.current(quarters, today)
    val label = "${quarters.first().start.year}/${(quarters.first().start.year + 1) % 100}"
    JwCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Quarterly figures $label", style = MaterialTheme.typography.titleMedium)
            Text(
                "Cash basis: income when paid, costs when spent. Check them against your bank before each " +
                    "quarterly update.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            quarters.forEachIndexed { index, q ->
                if (index > 0) HorizontalDivider()
                val isNow = q == current
                val future = q.start.isAfter(today)
                Surface(
                    shape = RoundedCornerShape(JwTokens.smallRadius),
                    color = if (isNow) MaterialTheme.colorScheme.secondary else Color.Transparent,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(horizontal = if (isNow) 10.dp else 0.dp, vertical = 6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "Q${q.number}  ${q.start.format(SHORT)} – ${q.end.format(SHORT)}",
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                when {
                                    isNow -> "Now · due ${q.due.format(SHORT)}"
                                    future -> "Due ${q.due.format(SHORT)}"
                                    else -> "Due ${q.due.format(SHORT)}"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (future) {
                            Text(
                                "Not started yet",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            Figure("Income (paid)", q.income)
                            Figure("Expenses", q.expenses, detail = "materials ${money(q.materials)} · running ${money(q.runningCosts)}" +
                                if (q.oneOffs > 0) " · one-offs ${money(q.oneOffs)}" else "")
                            Figure(if (isNow) "Profit so far" else "Profit", q.profit, bold = true)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Figure(label: String, value: Double, detail: String? = null, bold: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(top = 2.dp), verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            detail?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Text(
            money(value),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

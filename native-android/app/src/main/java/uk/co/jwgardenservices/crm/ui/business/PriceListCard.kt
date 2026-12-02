package uk.co.jwgardenservices.crm.ui.business

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Sell
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import uk.co.jwgardenservices.crm.data.prices.PriceChange
import uk.co.jwgardenservices.crm.data.prices.PriceCrawler
import uk.co.jwgardenservices.crm.data.prices.PriceList
import uk.co.jwgardenservices.crm.data.prices.PriceListScheduler
import uk.co.jwgardenservices.crm.data.prices.PriceSnapshot
import uk.co.jwgardenservices.crm.data.prices.SupplierPrice
import uk.co.jwgardenservices.crm.ui.common.SectionCard
import uk.co.jwgardenservices.crm.ui.theme.JwTokens
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

private val CHECKED: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.UK)

/**
 * The supplier price list: search it, see what moved since last month, and
 * start a fresh check. Prices include VAT, as the website shows them.
 */
@Composable
fun PriceListCard() {
    val context = LocalContext.current
    val snapshot by PriceList.current.collectAsStateWithLifecycle()
    val progress by PriceCrawler.progress.collectAsStateWithLifecycle()
    var previous by remember { mutableStateOf(PriceSnapshot()) }
    var query by remember { mutableStateOf("") }
    var requested by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        PriceList.load(context)
        previous = PriceList.previous(context)
    }
    val list = snapshot ?: PriceSnapshot()

    SectionCard(
        title = "Price list",
        subtitle = "Country Supplies, checked monthly on Wi-Fi",
        leadingIcon = Icons.Outlined.Sell,
        actionLabel = "Check now",
        onAction = {
            PriceListScheduler.checkNow(context)
            requested = true
        },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(JwTokens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val running = progress as? PriceCrawler.Progress.Running
            when {
                running != null -> Hint(
                    "Checking prices: ${running.pagesRead} pages read, ${running.pricesFound} prices so far, " +
                        "about ${running.pagesLeft} pages to go. It carries on in the background.",
                )
                requested -> Hint("Check queued. It starts on Wi-Fi and takes about 20 minutes in the background.")
            }
            MarkupRow()
            if (list.items.isEmpty()) {
                Hint(
                    if (running != null || requested) {
                        "The prices are ready to use when this check finishes. Then ask the secretary \"how much are sleepers?\"."
                    } else {
                        "No prices yet. The first check runs by itself the next time the phone is on Wi-Fi " +
                            "and takes about 20 minutes. Then ask the secretary \"how much are sleepers?\"."
                    },
                )
                return@Column
            }
            Hint(
                "${list.items.size} prices, checked " +
                    CHECKED.format(Instant.ofEpochMilli(list.finishedAt).atZone(ZoneId.systemDefault())) +
                    ". Including VAT, without delivery.",
            )
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("Search, e.g. oak sleeper, bark, MOT") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            if (query.isNotBlank()) {
                val found = remember(query, list) { PriceList.search(list.items, query, limit = 25) }
                if (found.isEmpty()) Hint("Nothing on the list matches \"$query\".")
                found.forEach { item -> PriceRow(item) }
            } else {
                val changes = remember(list, previous) {
                    if (previous.items.isEmpty()) emptyList() else PriceList.changes(previous, list)
                }
                if (changes.isNotEmpty()) {
                    Text(
                        text = "Biggest changes since last month",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                    )
                    changes.take(6).forEach { ChangeRow(it) }
                }
            }
        }
    }
}

/** The markup added when materials go on a quote by voice or chat. */
@Composable
private fun MarkupRow() {
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val saved by uk.co.jwgardenservices.crm.voice.AssistantPreferences.materialsMarkupFlow(context)
        .collectAsStateWithLifecycle(initialValue = uk.co.jwgardenservices.crm.voice.AssistantPreferences.DEFAULT_MARKUP)
    var draft by remember(saved) { mutableStateOf(saved.toInt().toString()) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = draft,
            onValueChange = { value ->
                draft = value.filter { it.isDigit() }.take(3)
                draft.toFloatOrNull()?.let { percent ->
                    scope.launch { uk.co.jwgardenservices.crm.voice.AssistantPreferences.setMaterialsMarkup(context, percent) }
                }
            },
            label = { Text("Markup on quotes %") },
            singleLine = true,
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                keyboardType = androidx.compose.ui.text.input.KeyboardType.Number,
            ),
            modifier = Modifier.weight(1f),
        )
    }
    Hint("Say \"add 8 oak sleepers to the Smith quote\" and the line goes on at the list price plus this.")
}

@Composable
private fun Hint(text: String) {
    Text(text = text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun PriceRow(item: SupplierPrice) {
    val context = LocalContext.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable {
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(item.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
            .padding(vertical = 4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text = item.label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text(
                text = PriceList.money(item.priceIncVat),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Text(
            text = item.category.replace("/", " › ") + " · " + PriceList.money(item.priceExVat) + " ex VAT",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        HorizontalDivider(Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun ChangeRow(change: PriceChange) {
    val up = change.percent > 0
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(text = change.item.label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        Text(
            text = "${if (up) "▲" else "▼"} ${"%.0f".format(abs(change.percent))}%  ${PriceList.money(change.item.priceIncVat)}",
            style = MaterialTheme.typography.bodySmall,
            color = if (up) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
        )
    }
}

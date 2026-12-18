package uk.co.jwgardenservices.crm.ui.dashboard

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import uk.co.jwgardenservices.crm.ui.common.JwCard
import uk.co.jwgardenservices.crm.ui.common.SectionLabel

/** One of the things on Home that are waiting for the owner. */
internal enum class NeedsYouKind { Mark, OnHold, Team, Money, DueAgain, Reminders }

/**
 * A line in "Needs you". [opens] is true when tapping shows the full card
 * under the list; false when it goes to another screen.
 */
internal data class NeedsYouRow(
    val kind: NeedsYouKind,
    val text: String,
    val opens: Boolean = true,
    val onClick: (() -> Unit)? = null,
)

/**
 * Everything waiting on the owner as one short list, one line each, instead of
 * a stack of separate cards. Tapping a line opens its card underneath.
 */
@Composable
internal fun NeedsYouCard(
    rows: List<NeedsYouRow>,
    open: NeedsYouKind?,
    onToggle: (NeedsYouKind) -> Unit,
) {
    JwCard(modifier = Modifier.fillMaxWidth(), padding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
        SectionLabel(
            "Needs you",
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 4.dp),
        )
        if (rows.isEmpty()) {
            Text(
                "All clear. Nothing waiting on you.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
            )
            return@JwCard
        }
        rows.forEachIndexed { index, row ->
            if (index > 0) {
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                )
            }
            val isOpen = open == row.kind
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .clickable(role = Role.Button) {
                        if (row.opens) onToggle(row.kind) else row.onClick?.invoke()
                    }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    row.text,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(4.dp))
                Icon(
                    imageVector = when {
                        !row.opens -> Icons.AutoMirrored.Outlined.KeyboardArrowRight
                        isOpen -> Icons.Outlined.KeyboardArrowUp
                        else -> Icons.Outlined.KeyboardArrowDown
                    },
                    contentDescription = when {
                        !row.opens -> "Open"
                        isOpen -> "Hide details"
                        else -> "Show details"
                    },
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.padding(bottom = 4.dp))
    }
}

internal fun plural(n: Int, one: String, many: String = one + "s"): String =
    "$n ${if (n == 1) one else many}"

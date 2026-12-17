package uk.co.jwgardenservices.crm.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import uk.co.jwgardenservices.crm.ui.theme.JwTheme
import uk.co.jwgardenservices.crm.ui.theme.JwTokens

data class BottomBarEntry(
    val label: String,
    val icon: ImageVector,
    val selected: Boolean,
    val onClick: () -> Unit,
    /** A small count on the icon, e.g. jobs waiting to be marked. */
    val badge: Int = 0,
)

/**
 * The bottom bar, Meadow style: a flat bar on the card colour with a hairline
 * on top. The active tab's icon sits in a pale lime pill and its label turns
 * to full ink; the rest are muted.
 */
@Composable
fun AppBottomBar(entries: List<BottomBarEntry>, modifier: Modifier = Modifier) {
    val palette = JwTheme.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface),
    ) {
        HorizontalDivider(thickness = JwTokens.hairline, color = palette.cardBorder)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .selectableGroup()
                .heightIn(min = JwTokens.bottomBarHeight)
                .height(IntrinsicSize.Min)
                .padding(horizontal = 4.dp, vertical = 6.dp),
        ) {
            entries.forEach { entry ->
                val muted = MaterialTheme.colorScheme.onSurfaceVariant
                Surface(
                    onClick = entry.onClick,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .semantics {
                            role = Role.Tab
                            selected = entry.selected
                        },
                    shape = RoundedCornerShape(16.dp),
                    color = Color.Transparent,
                    contentColor = if (entry.selected) MaterialTheme.colorScheme.onSurface else muted,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 52.dp, height = 28.dp)
                                .background(
                                    if (entry.selected) palette.brass else Color.Transparent,
                                    RoundedCornerShape(JwTokens.chipRadius),
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = entry.icon,
                                contentDescription = null,
                                tint = if (entry.selected) palette.onBrass else muted,
                                modifier = Modifier.size(20.dp),
                            )
                            if (entry.badge > 0) {
                                Text(
                                    text = if (entry.badge > 9) "9+" else entry.badge.toString(),
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 9.sp, lineHeight = 10.sp),
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .offset(x = (-6).dp, y = (-3).dp)
                                        .background(palette.attention, CircleShape)
                                        .padding(horizontal = 4.dp, vertical = 1.dp),
                                )
                            }
                        }
                        Text(
                            text = entry.label,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontSize = 11.sp,
                                lineHeight = 13.sp,
                            ),
                            fontWeight = if (entry.selected) FontWeight.SemiBold else FontWeight.Medium,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}

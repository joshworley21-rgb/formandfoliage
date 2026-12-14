package uk.co.jwgardenservices.crm.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/**
 * The Form & Foliage lockup: the leaf tile mark above the stacked wordmark.
 * The tiles take the theme colour, so it works on cream, on the primary green
 * banner and on the dark theme; the leaf stays green.
 */
@Composable
fun BrandMark(
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    reversed: Boolean = false,
) {
    val ink = if (reversed) {
        MaterialTheme.colorScheme.onPrimary
    } else {
        MaterialTheme.colorScheme.primary
    }
    val textColour = if (reversed) {
        MaterialTheme.colorScheme.onPrimary
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        LeafTileMark(
            tile = ink,
            leaf = if (reversed) LeafLight else LeafGreen,
            modifier = Modifier
                .size(if (compact) 28.dp else 64.dp)
                .semantics { contentDescription = "Form & Foliage" },
        )
        if (!compact) {
            Spacer(Modifier.height(10.dp))
            Text(
                text = "Form &\nFoliage",
                style = MaterialTheme.typography.headlineSmall,
                color = textColour,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                lineHeight = MaterialTheme.typography.headlineSmall.fontSize * 1.05f,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "CRM",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

private val LeafGreen = Color(0xFF3FA34D)
private val LeafLight = Color(0xFFB9E4BE)

/**
 * The leaf tile: three rounded app tiles and a fourth grown into a leaf.
 * Drawn on a 100-unit grid, the same geometry as the launcher icon.
 */
@Composable
fun LeafTileMark(tile: Color, leaf: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val u = size.minDimension / 100f
        val r = CornerRadius(10f * u)
        for ((x, y) in listOf(8f to 8f, 8f to 54f, 54f to 54f)) {
            drawRoundRect(tile, Offset(x * u, y * u), Size(38f * u, 38f * u), r)
        }
        val path = Path().apply {
            moveTo(54f * u, 46f * u)
            lineTo(54f * u, 24f * u)
            cubicTo(54f * u, 15f * u, 61f * u, 8f * u, 70f * u, 8f * u)
            lineTo(92f * u, 8f * u)
            lineTo(92f * u, 30f * u)
            cubicTo(92f * u, 39f * u, 85f * u, 46f * u, 76f * u, 46f * u)
            close()
        }
        drawPath(path, leaf)
    }
}

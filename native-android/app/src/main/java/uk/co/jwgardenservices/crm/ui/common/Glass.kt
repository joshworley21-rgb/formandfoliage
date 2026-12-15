package uk.co.jwgardenservices.crm.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import uk.co.jwgardenservices.crm.ui.theme.JwTheme
import uk.co.jwgardenservices.crm.ui.theme.JwTokens

/**
 * The frosted-glass look: a translucent pane with a light catching its top
 * edge. It is drawn, not blurred, so it costs nothing on an older phone; it
 * reads as glass when it sits over [glassBackdrop] or any tinted ground.
 */
@Composable
fun Modifier.glass(shape: Shape, strength: Float = 0.62f): Modifier {
    val surface = MaterialTheme.colorScheme.surface
    val dark = surface.luminance() < 0.5f
    val fill = Brush.verticalGradient(
        listOf(
            surface.copy(alpha = (strength + 0.14f).coerceAtMost(1f)),
            surface.copy(alpha = strength),
        ),
    )
    val edge = Brush.verticalGradient(
        if (dark) {
            listOf(Color.White.copy(alpha = 0.20f), Color.White.copy(alpha = 0.04f))
        } else {
            listOf(Color.White.copy(alpha = 0.95f), JwTheme.colors.cardBorder.copy(alpha = 0.55f))
        },
    )
    return this
        .clip(shape)
        .background(fill)
        .border(JwTokens.hairline, edge, shape)
}

/** The lit edge of a glass pane: bright at the top, fading down. */
@Composable
fun glassEdge(): Brush {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    return Brush.verticalGradient(
        if (dark) {
            listOf(Color.White.copy(alpha = 0.20f), Color.White.copy(alpha = 0.04f))
        } else {
            // A real edge, not a white-to-faint fade: cards have to stay distinct on a
            // cream page in bright daylight. Slightly darker at the foot, like a shadow.
            listOf(JwTheme.colors.cardBorder, JwTheme.colors.cardBorder.copy(red = JwTheme.colors.cardBorder.red * 0.92f, green = JwTheme.colors.cardBorder.green * 0.92f, blue = JwTheme.colors.cardBorder.blue * 0.92f))
        },
    )
}

/** The fill of a glass card: the card colour, let through a little. */
@Composable
fun glassFill(strength: Float = 0.80f): Color {
    // In light mode the card is nearly solid: see-through cream on cream washes out outdoors.
    val light = MaterialTheme.colorScheme.surface.luminance() >= 0.5f
    return MaterialTheme.colorScheme.surface.copy(alpha = if (light) maxOf(strength, 0.94f) else strength)
}

/** The colour behind anything docked at the bottom edge: the bottom bar's ground. */
@Composable
fun glassBackdropFoot(): Color = MaterialTheme.colorScheme.background

/** The page ground. Meadow is flat: no wash, so the green hero cards carry the colour. */
@Composable
fun Modifier.glassBackdrop(): Modifier = this.background(MaterialTheme.colorScheme.background)

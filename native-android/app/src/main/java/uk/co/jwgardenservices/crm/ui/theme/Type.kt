package uk.co.jwgardenservices.crm.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import uk.co.jwgardenservices.crm.R

/**
 * Meadow pairing: Instrument Serif for the few display lines that carry the
 * brand (screen titles, the next client's name, the big money figures), IBM
 * Plex Sans for everything read at arm's length, and IBM Plex Mono for the
 * small labels and times (NEXT VISIT, 08:30), with tabular figures for columns.
 *
 * Instrument Serif ships in one weight, so every display style asks for
 * Normal: asking for Bold would make Android fake a smudgy bold.
 */
internal val DisplayFamily = FontFamily(
    Font(R.font.instrument_serif_400, FontWeight.Normal),
)

internal val MonoFamily = FontFamily(
    Font(R.font.ibm_plex_mono_500, FontWeight.Medium),
)

private val BodyFamily = FontFamily(
    Font(R.font.ibm_plex_sans_400, FontWeight.Normal),
    Font(R.font.ibm_plex_sans_500, FontWeight.Medium),
    Font(R.font.ibm_plex_sans_600, FontWeight.SemiBold),
)

val JwTypography = Typography(
    displaySmall = TextStyle(
        // Figures line up in columns and do not shift as they change: totals, hours, times.
        fontFeatureSettings = "tnum",
        fontFamily = DisplayFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 40.sp,
        lineHeight = 42.sp,
        letterSpacing = (-0.4).sp,
    ),
    headlineMedium = TextStyle(
        // Figures line up in columns and do not shift as they change: totals, hours, times.
        fontFeatureSettings = "tnum",
        fontFamily = DisplayFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 30.sp,
        lineHeight = 32.sp,
        letterSpacing = (-0.3).sp,
    ),
    headlineSmall = TextStyle(
        // Figures line up in columns and do not shift as they change: totals, hours, times.
        fontFeatureSettings = "tnum",
        fontFamily = DisplayFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 24.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.2).sp,
    ),
    titleLarge = TextStyle(
        // Figures line up in columns and do not shift as they change: totals, hours, times.
        fontFeatureSettings = "tnum",
        fontFamily = BodyFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 24.sp,
    ),
    titleMedium = TextStyle(
        // Figures line up in columns and do not shift as they change: totals, hours, times.
        fontFeatureSettings = "tnum",
        fontFamily = BodyFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
    ),
    titleSmall = TextStyle(
        // Figures line up in columns and do not shift as they change: totals, hours, times.
        fontFeatureSettings = "tnum",
        fontFamily = BodyFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodyLarge = TextStyle(
        // Figures line up in columns and do not shift as they change: totals, hours, times.
        fontFeatureSettings = "tnum",
        fontFamily = BodyFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp,
    ),
    bodyMedium = TextStyle(
        // Figures line up in columns and do not shift as they change: totals, hours, times.
        fontFeatureSettings = "tnum",
        fontFamily = BodyFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodySmall = TextStyle(
        // Figures line up in columns and do not shift as they change: totals, hours, times.
        fontFeatureSettings = "tnum",
        fontFamily = BodyFamily,
        fontWeight = FontWeight.Normal,
        // 13 rather than 12: the small print here is details read outdoors.
        fontSize = 13.sp,
        lineHeight = 18.sp,
    ),
    labelLarge = TextStyle(
        // Figures line up in columns and do not shift as they change: totals, hours, times.
        fontFeatureSettings = "tnum",
        fontFamily = BodyFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    labelMedium = TextStyle(
        // Figures line up in columns and do not shift as they change: totals, hours, times.
        fontFeatureSettings = "tnum",
        fontFamily = BodyFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
    // Uppercase eyebrow labels and times: NEXT VISIT, OUTSTANDING, 08:30.
    labelSmall = TextStyle(
        // Figures line up in columns and do not shift as they change: totals, hours, times.
        fontFeatureSettings = "tnum",
        // Plex Mono, as in the Meadow design: the small print reads as a label.
        fontFamily = MonoFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.6.sp,
    ),
)

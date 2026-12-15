package uk.co.jwgardenservices.crm.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import uk.co.jwgardenservices.crm.R

/**
 * One modern geometric sans, Plus Jakarta Sans, for everything: bold and
 * tightly spaced for screen titles and big figures, regular for text read at
 * arm's length, with tabular figures so columns of money and times line up.
 * IBM Plex Mono is kept for the odd code-like value.
 */
internal val DisplayFamily = FontFamily(
    Font(R.font.plus_jakarta_sans_600, FontWeight.SemiBold),
    Font(R.font.plus_jakarta_sans_700, FontWeight.Bold),
    Font(R.font.plus_jakarta_sans_800, FontWeight.ExtraBold),
)

internal val MonoFamily = FontFamily(
    Font(R.font.ibm_plex_mono_500, FontWeight.Medium),
)

private val BodyFamily = FontFamily(
    Font(R.font.plus_jakarta_sans_400, FontWeight.Normal),
    Font(R.font.plus_jakarta_sans_500, FontWeight.Medium),
    Font(R.font.plus_jakarta_sans_600, FontWeight.SemiBold),
    Font(R.font.plus_jakarta_sans_700, FontWeight.Bold),
    Font(R.font.plus_jakarta_sans_800, FontWeight.ExtraBold),
)

val JwTypography = Typography(
    displaySmall = TextStyle(
        // Figures line up in columns and do not shift as they change: totals, hours, times.
        fontFeatureSettings = "tnum",
        fontFamily = DisplayFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 34.sp,
        lineHeight = 40.sp,
        letterSpacing = (-1.0).sp,
    ),
    headlineMedium = TextStyle(
        // Figures line up in columns and do not shift as they change: totals, hours, times.
        fontFeatureSettings = "tnum",
        fontFamily = DisplayFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 26.sp,
        lineHeight = 32.sp,
        letterSpacing = (-0.6).sp,
    ),
    headlineSmall = TextStyle(
        // Figures line up in columns and do not shift as they change: totals, hours, times.
        fontFeatureSettings = "tnum",
        fontFamily = DisplayFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 21.sp,
        lineHeight = 27.sp,
        letterSpacing = (-0.3).sp,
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
        fontFamily = BodyFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.6.sp,
    ),
)

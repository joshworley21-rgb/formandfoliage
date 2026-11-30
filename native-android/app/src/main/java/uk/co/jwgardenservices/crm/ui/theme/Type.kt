package uk.co.jwgardenservices.crm.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import uk.co.jwgardenservices.crm.R

/**
 * The same pairing as the customer-facing web build: Bricolage Grotesque for
 * the few display lines that carry the brand, IBM Plex Sans for everything
 * read at arm's length, with tabular figures for columns.
 */
private val DisplayFamily = FontFamily(
    Font(R.font.bricolage_grotesque_600, FontWeight.SemiBold),
    Font(R.font.bricolage_grotesque_700, FontWeight.Bold),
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
        fontWeight = FontWeight.Bold,
        fontSize = 32.sp,
        lineHeight = 36.sp,
        letterSpacing = (-0.7).sp,
    ),
    headlineMedium = TextStyle(
        // Figures line up in columns and do not shift as they change: totals, hours, times.
        fontFeatureSettings = "tnum",
        fontFamily = DisplayFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 26.sp,
        lineHeight = 30.sp,
        letterSpacing = (-0.4).sp,
    ),
    headlineSmall = TextStyle(
        // Figures line up in columns and do not shift as they change: totals, hours, times.
        fontFeatureSettings = "tnum",
        fontFamily = DisplayFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 21.sp,
        lineHeight = 27.sp,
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
    // Uppercase eyebrow labels and figures: THIS WEEK, WEEK TOTALS, OWED TO YOU.
    labelSmall = TextStyle(
        // Figures line up in columns and do not shift as they change: totals, hours, times.
        fontFeatureSettings = "tnum",
        // The body font, not a typewriter-style mono: tabular figures keep
        // columns lined up without the monospaced look on every label.
        fontFamily = BodyFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.6.sp,
    ),
)

package uk.co.jwgardenservices.crm.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * The only file in the app that spells a colour as hex. The Material scheme in
 * Theme.kt and the product palette in DesignSystem.kt both read from here, so
 * a screen can never drift onto a nearby shade.
 *
 * Slate and teal: a cool light-grey ground, crisp white cards with a hairline
 * edge, deep slate for the header and the hero cards, a darker recessed slate
 * for figures set into a hero, pale grey for labels and pill tracks, and teal
 * for the one action that matters. Green means done or paid, red means late,
 * blue means info. Text pairs are at least 4.5:1.
 */

// Brand: identical in light and dark, because the slate blocks never invert.
val Forest = Color(0xFF27313B)
val ForestRecessed = Color(0xFF1B232B)
val ForestRecessedBorder = Color(0x598FA3B5) // #8FA3B5 at 35%
val ForestSoft = Color(0xFF36424E)
val OnForest = Color(0xFFF7FAFB)
val Ochre = Color(0xFF2EC4B6)
val OchreDeep = Color(0xFF0E7C72)
val OnOchre = Color(0xFF06302C)

// Light
val LightBackground = Color(0xFFF4F6F7)
val LightForeground = Color(0xFF1E2730)
val LightCard = Color(0xFFFFFFFF)
// Strong enough to see a card's edge outdoors on the cream page, still quiet indoors.
val LightCardBorder = Color(0xFFD5DCE1)
val LightTrack = Color(0xFFE8ECEF)
val LightTrackStrong = Color(0xFFDCE2E6)
val LightPrimaryForeground = Color(0xFFF7FAFB)
val LightPrimaryContainer = Color(0xFFDDE5EB)
val LightMutedForeground = Color(0xFF5A6672)
val LightFieldBorder = Color(0xFFC3CCD3)
val LightDashed = Color(0xFF9AA6B0)
val LightDestructive = Color(0xFFB3261E)
val LightDestructiveForeground = Color(0xFFFFFFFF)
val LightErrorContainer = Color(0xFFFBE0DC)
val LightOnErrorContainer = Color(0xFF410E0B)
val LightOchreContainer = Color(0xFFD7F4F0)
val LightSurfaceLow = Color(0xFFF8F9FA)
val LightPositive = Color(0xFF2E7D32)
val LightAttention = Color(0xFFB8431F)
val LightInfo = Color(0xFF2F6DB5)

// Dark (opt-in from Settings → Appearance)
val DarkBackground = Color(0xFF12171C)
val DarkForeground = Color(0xFFEEF2F5)
val DarkCard = Color(0xFF1B2229)
val DarkCardBorder = Color(0xFF2E3842)
val DarkTrack = Color(0xFF252E37)
val DarkTrackStrong = Color(0xFF303B45)
val DarkPrimary = Color(0xFFCFE0EA)
val DarkPrimaryForeground = Color(0xFF12171C)
val DarkPrimaryContainer = Color(0xFF2C3A47)
val DarkOnPrimaryContainer = Color(0xFFDCE8F1)
val DarkMutedForeground = Color(0xFFAAB6C0)
val DarkFieldBorder = Color(0xFF52606C)
val DarkDashed = Color(0xFF62707C)
val DarkDestructive = Color(0xFFFF8A74)
val DarkDestructiveForeground = Color(0xFF3A0A03)
val DarkErrorContainer = Color(0xFF742A1B)
val DarkOnErrorContainer = Color(0xFFFFDAD3)
val DarkOchre = Color(0xFF5EDBCB)
val DarkOchreContainer = Color(0xFF164A45)
val DarkSurfaceLow = Color(0xFF171D23)
val DarkSurfaceHigh = Color(0xFF29323B)
val DarkPositive = Color(0xFF7FD68A)
val DarkAttention = Color(0xFFFF9E80)
val DarkInfo = Color(0xFF93BDF2)

// Cost-category tones for the Business donut: slates and blues with teal.
val LightCostTones = listOf(
    Color(0xFF27313B), Color(0xFF2EC4B6), Color(0xFF5A7FA6), Color(0xFF8FA3B5),
    Color(0xFF0E7C72), Color(0xFFB8C7D3), Color(0xFF6B7A88),
)
val DarkCostTones = listOf(
    Color(0xFF8FA3B5), Color(0xFF5EDBCB), Color(0xFF93BDF2), Color(0xFFC3CED8),
    Color(0xFF3FA89D), Color(0xFFDDE4EA), Color(0xFFA0AEBB),
)

// The in-call screen keeps telephone conventions: green to talk, red to end.
val CallGreenLight = Color(0xFF1B8F3A)
val CallGreenDark = Color(0xFF63C176)
val CallBar = Color(0xFFB6E388)
val CallEnd = Color(0xFFC33B3B)
val CallToggleLight = Color(0xFF27313B)
val CallToggleDark = Color(0xFF36424E)
val OnCall = Color(0xFFFFFFFF)

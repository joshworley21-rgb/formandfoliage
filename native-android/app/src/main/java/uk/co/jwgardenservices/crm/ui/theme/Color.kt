package uk.co.jwgardenservices.crm.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * The only file in the app that spells a colour as hex. The Material scheme in
 * Theme.kt and the product palette in DesignSystem.kt both read from here, so
 * a screen can never drift onto a nearby shade.
 *
 * Meadow: a soft sage-white ground, white cards with a hairline edge, deep
 * garden green for the hero cards and the selected tab, and pale lime for the
 * one action that matters (Navigate, Job sheet, the selected nav pill). Peach
 * marks overdue money. Green means done or paid, red means late, blue means
 * info. Text pairs are at least 4.5:1.
 *
 * The names below (Forest, Ochre) are kept from the earlier palette so every
 * screen picks the new colours up without a rename.
 */

// Brand: identical in light and dark, because the green blocks never invert.
val Forest = Color(0xFF2C4A38)
val ForestRecessed = Color(0xFF223B2C)
val ForestRecessedBorder = Color(0x59A9C58F) // #A9C58F at 35%
val ForestSoft = Color(0xFF365A44)
val OnForest = Color(0xFFF1F6EC)
val Ochre = Color(0xFFE6F2C4)
val OchreDeep = Color(0xFF4F7A3A)
val OnOchre = Color(0xFF23402E)

// Light
val LightBackground = Color(0xFFF4F5EF)
val LightForeground = Color(0xFF1D2A22)
val LightCard = Color(0xFFFFFFFF)
// Strong enough to see a card's edge outdoors on the cream page, still quiet indoors.
val LightCardBorder = Color(0xFFE0E4D9)
val LightTrack = Color(0xFFECEEE5)
val LightTrackStrong = Color(0xFFE1E5D8)
val LightPrimaryForeground = Color(0xFFF1F6EC)
val LightPrimaryContainer = Color(0xFFE6F2C4)
val LightMutedForeground = Color(0xFF626D65)
val LightFieldBorder = Color(0xFFC9CFC1)
val LightDashed = Color(0xFFA2AC9D)
val LightDestructive = Color(0xFFB3261E)
val LightDestructiveForeground = Color(0xFFFFFFFF)
val LightErrorContainer = Color(0xFFFBE0DC)
val LightOnErrorContainer = Color(0xFF410E0B)
val LightOchreContainer = Color(0xFFEEF6D6)
val LightSurfaceLow = Color(0xFFF8F9F4)
val LightPositive = Color(0xFF3B7A3F)
val LightAttention = Color(0xFFB4532A)
val LightInfo = Color(0xFF2F6DB5)

// Dark (opt-in from Settings → Appearance)
val DarkBackground = Color(0xFF121A15)
val DarkForeground = Color(0xFFE9EFE7)
val DarkCard = Color(0xFF1B261F)
val DarkCardBorder = Color(0xFF2B382F)
val DarkTrack = Color(0xFF223027)
val DarkTrackStrong = Color(0xFF2C3B31)
val DarkPrimary = Color(0xFFDCEBB0)
val DarkPrimaryForeground = Color(0xFF1A2E21)
val DarkPrimaryContainer = Color(0xFF2F5540)
val DarkOnPrimaryContainer = Color(0xFFE6F2C4)
val DarkMutedForeground = Color(0xFFA2AFA5)
val DarkFieldBorder = Color(0xFF4C5C50)
val DarkDashed = Color(0xFF5E6E61)
val DarkDestructive = Color(0xFFFF8A74)
val DarkDestructiveForeground = Color(0xFF3A0A03)
val DarkErrorContainer = Color(0xFF742A1B)
val DarkOnErrorContainer = Color(0xFFFFDAD3)
val DarkOchre = Color(0xFFDCEBB0)
val DarkOchreContainer = Color(0xFF34492A)
val DarkSurfaceLow = Color(0xFF17211B)
val DarkSurfaceHigh = Color(0xFF26332A)
val DarkPositive = Color(0xFF9ED48A)
val DarkAttention = Color(0xFFF2B48C)
val DarkInfo = Color(0xFF93BDF2)

// Cost-category tones for the Business donut: greens with peach and blue.
val LightCostTones = listOf(
    Color(0xFF2C4A38), Color(0xFF8DB36F), Color(0xFFF2B48C), Color(0xFF5A7FA6),
    Color(0xFF4F7A3A), Color(0xFFC9D8B0), Color(0xFF7A877D),
)
val DarkCostTones = listOf(
    Color(0xFFA9C58F), Color(0xFFDCEBB0), Color(0xFFF2B48C), Color(0xFF93BDF2),
    Color(0xFF6F9A63), Color(0xFFE4EAD8), Color(0xFFA2AFA5),
)

// The in-call screen keeps telephone conventions: green to talk, red to end.
val CallGreenLight = Color(0xFF1B8F3A)
val CallGreenDark = Color(0xFF63C176)
val CallBar = Color(0xFFB6E388)
val CallEnd = Color(0xFFC33B3B)
val CallToggleLight = Color(0xFF2C4A38)
val CallToggleDark = Color(0xFF365A44)
val OnCall = Color(0xFFFFFFFF)

// Overdue money: the peach end of the Billing bar.
val Peach = Color(0xFFF2B48C)

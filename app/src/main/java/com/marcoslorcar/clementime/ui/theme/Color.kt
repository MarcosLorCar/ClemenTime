@file:Suppress("unused")

package com.marcoslorcar.clementime.ui.theme

import androidx.compose.ui.graphics.Color

// Light Theme Clementine Colors (Citrus-Tangerine)
val ClementinePrimaryLight = Color(0xFF8B5000)
val ClementineOnPrimaryLight = Color(0xFFFFFFFF)
val ClementinePrimaryContainerLight = Color(0xFFFFDCBE)
val ClementineOnPrimaryContainerLight = Color(0xFF2D1600)

val ClementineSecondaryLight = Color(0xFF715A41)
val ClementineOnSecondaryLight = Color(0xFFFFFFFF)
val ClementineSecondaryContainerLight = Color(0xFFFDDABE)
val ClementineOnSecondaryContainerLight = Color(0xFF281805)

val ClementineTertiaryLight = Color(0xFF53643E)
val ClementineOnTertiaryLight = Color(0xFFFFFFFF)
val ClementineTertiaryContainerLight = Color(0xFFD6E9B9)
val ClementineOnTertiaryContainerLight = Color(0xFF121F03)

val ClementineBackgroundLight = Color(0xFFFFFBFF)
val ClementineOnBackgroundLight = Color(0xFF1F1B16)
val ClementineSurfaceLight = Color(0xFFFFFBFF)
val ClementineOnSurfaceLight = Color(0xFF1F1B16)
val ClementineSurfaceVariantLight = Color(0xFFF0E0D0)
val ClementineOnSurfaceVariantLight = Color(0xFF4F4539)
val ClementineOutlineLight = Color(0xFF817567)

// Dark Theme Clementine Colors (Citrus-Tangerine)
val ClementinePrimaryDark = Color(0xFFFFB86F)
val ClementineOnPrimaryDark = Color(0xFF4A2800)
val ClementinePrimaryContainerDark = Color(0xFF693C00)
val ClementineOnPrimaryContainerDark = Color(0xFFFFDCBE)

val ClementineSecondaryDark = Color(0xFFDFB997)
val ClementineOnSecondaryDark = Color(0xFF402D15)
val ClementineSecondaryContainerDark = Color(0xFF58422A)
val ClementineOnSecondaryContainerDark = Color(0xFFFDDABE)

val ClementineTertiaryDark = Color(0xFFBACC9F)
val ClementineOnTertiaryDark = Color(0xFF253513)
val ClementineTertiaryContainerDark = Color(0xFF3C4C28)
val ClementineOnTertiaryContainerDark = Color(0xFFD6E9B9)

val ClementineBackgroundDark = Color(0xFF1F1B16)
val ClementineOnBackgroundDark = Color(0xFFEAE1D9)
val ClementineSurfaceDark = Color(0xFF1F1B16)
val ClementineOnSurfaceDark = Color(0xFFEAE1D9)
val ClementineSurfaceVariantDark = Color(0xFF4F4539)
val ClementineOnSurfaceVariantDark = Color(0xFFD3C4B4)
val ClementineOutlineDark = Color(0xFF9C8F80)

// New Themes (Primary, Secondary, Tertiary, Container)
val ClementinePrimary = Color(0xFFFF9800)
val ClementineSecondary = Color(0xFFFB8C00)
val ClementineTertiary = Color(0xFFFFB74D)
val ClementineContainer = Color(0xFF4E2A00)

val BlueberryPrimary = Color(0xFF5B8CFF)
val BlueberrySecondary = Color(0xFF8CAEFF)
val BlueberryTertiary = Color(0xFF3B6ACC)
val BlueberryContainer = Color(0xFF002966)

val MatchaPrimary = Color(0xFF81C784)
val MatchaSecondary = Color(0xFFA5D6A7)
val MatchaTertiary = Color(0xFF4CAF50)
val MatchaContainer = Color(0xFF1B3E20)

// Espresso Colors
// Light theme uses rich, dark brown tones for legibility
val EspressoPrimaryLight = Color(0xFF5D4037)
val EspressoOnPrimaryLight = Color(0xFFFFFFFF)
val EspressoPrimaryContainerLight = Color(0xFFD7CCC8)
val EspressoOnPrimaryContainerLight = Color(0xFF2C1D18)
val EspressoSecondaryLight = Color(0xFF6D4C41)
val EspressoOnSecondaryLight = Color(0xFFFFFFFF)
val EspressoSecondaryContainerLight = Color(0xFFEFEBE9)
val EspressoOnSecondaryContainerLight = Color(0xFF281815)
val EspressoTertiaryLight = Color(0xFF4E342E)
val EspressoOnTertiaryLight = Color(0xFFFFFFFF)

// Dark theme colors
val EspressoPrimaryDark = Color(0xFFD7CCC8)
val EspressoOnPrimaryDark = Color(0xFF3E2723)
val EspressoSecondaryDark = Color(0xFFBCAAA4)
val EspressoOnSecondaryDark = Color(0xFF2C1D18)
val EspressoTertiaryDark = Color(0xFF8D6E63)
val EspressoOnTertiaryDark = Color(0xFF1C0D0A)
val EspressoContainerDark = Color(0xFF3E2723)

val GrapePrimary = Color(0xFFBA68C8)
val GrapeSecondary = Color(0xFFCE93D8)
val GrapeTertiary = Color(0xFF9C27B0)
val GrapeContainer = Color(0xFF3B1044)

private const val BT601_RED_WEIGHT = 0.299
private const val BT601_GREEN_WEIGHT = 0.587
private const val BT601_BLUE_WEIGHT = 0.114
private const val CONTRAST_LUMINANCE_THRESHOLD = 0.5

/**
 * Returns [Color.Black] or [Color.White] for foreground text over this color
 * using BT.601 perceived luminance (ignoring alpha).
 */
fun Color.contrastingTextColor(): Color {
    val luminance = BT601_RED_WEIGHT * red + BT601_GREEN_WEIGHT * green + BT601_BLUE_WEIGHT * blue
    return if (luminance > CONTRAST_LUMINANCE_THRESHOLD) Color.Black else Color.White
}

package com.marcoslorcar.clementime.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import com.marcoslorcar.clementime.data.SUBJECT_CARD_ALPHA
import com.marcoslorcar.clementime.data.Subject
import org.junit.Assert.assertEquals
import org.junit.Test

class ColorContrastTest {

    @Test
    fun darkColorsReturnWhiteText() {
        val darkColors =
            listOf(
                Color.Black,
                Color(0xFF1B1B1B),
                Color(0xFF0D47A1),
                Color(0xFF3F51B5),
                Color(0xFF795548),
                Color(0xFF673AB7),
            )
        for (color in darkColors) {
            assertEquals("Expected white text for $color", Color.White, color.contrastingTextColor())
        }
    }

    @Test
    fun lightColorsReturnBlackText() {
        val lightColors =
            listOf(
                Color.White,
                Color.Yellow,
                Color(0xFFFFC107),
                Color(0xFF8BC34A),
                Color(0xFFFF9800),
                Color(0xFF00BCD4),
            )
        for (color in lightColors) {
            assertEquals("Expected black text for $color", Color.Black, color.contrastingTextColor())
        }
    }

    @Test
    fun presetSubjectColorsReturnExpectedContrastingText() {
        val expectedByPreset =
            mapOf(
                0xFF4CAF50.toInt() to Color.Black, // Green
                0xFF2196F3.toInt() to Color.White, // Blue
                0xFF9C27B0.toInt() to Color.White, // Purple
                0xFFFF9800.toInt() to Color.Black, // Orange
                0xFFE91E63.toInt() to Color.White, // Pink
                0xFF00BCD4.toInt() to Color.Black, // Cyan
                0xFF3F51B5.toInt() to Color.White, // Indigo
                0xFF8BC34A.toInt() to Color.Black, // Lime
                0xFFFFC107.toInt() to Color.Black, // Amber
                0xFFFF5722.toInt() to Color.Black, // Deep Orange
                0xFF009688.toInt() to Color.White, // Teal
                0xFF673AB7.toInt() to Color.White, // Deep Purple
                0xFF795548.toInt() to Color.White, // Brown
                0xFF607D8B.toInt() to Color.White, // Blue Grey
            )

        assertEquals(Subject.PRESET_COLORS.toSet(), expectedByPreset.keys)
        for (presetArgb in Subject.PRESET_COLORS) {
            val expected = expectedByPreset.getValue(presetArgb)
            assertEquals(
                "Unexpected contrast for preset 0x${presetArgb.toUInt().toString(16)}",
                expected,
                Color(presetArgb).contrastingTextColor(),
            )
        }
    }

    @Test
    fun semiTransparentColorsIgnoreAlphaChannel() {
        for (presetArgb in Subject.PRESET_COLORS) {
            val opaque = Color(presetArgb)
            val cardAlpha = opaque.copy(alpha = SUBJECT_CARD_ALPHA)
            val fullyTransparent = opaque.copy(alpha = 0f)

            assertEquals(opaque.contrastingTextColor(), cardAlpha.contrastingTextColor())
            assertEquals(opaque.contrastingTextColor(), fullyTransparent.contrastingTextColor())
        }
    }

    @Test
    fun exactHalfLuminanceThresholdReturnsWhiteAndAboveReturnsBlack() {
        val exactThreshold =
            Color(
                red = 0.5f,
                green = 0.5f,
                blue = 0.5f,
                alpha = 1f,
                colorSpace = ColorSpaces.ExtendedSrgb,
            )
        val justBelowInSrgb = Color(0xFF7F7F7F)
        val justAboveInSrgb = Color(0xFF808080)

        assertEquals(Color.White, exactThreshold.contrastingTextColor())
        assertEquals(Color.White, justBelowInSrgb.contrastingTextColor())
        assertEquals(Color.Black, justAboveInSrgb.contrastingTextColor())
    }
}

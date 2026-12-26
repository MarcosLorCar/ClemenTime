package com.marcoslorcar.clementime.ui.screens.subject

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.marcoslorcar.clementime.data.SUBJECT_HIGH_CONTRAST_ALPHA
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExamCellColorsTest {
    private val themes = listOf(lightColorScheme(), darkColorScheme())

    @Test
    fun upcomingSingleExamUsesOpaqueSubjectTintAndContrastingText() {
        for (scheme in themes) {
            for ((subject, text) in listOf(Color.Yellow to Color.Black, Color.Blue to Color.White)) {
                val cell = examCellColors(subject, null, isPast = false, highContrast = true, colors = scheme)
                assertEquals(
                    subject.copy(alpha = SUBJECT_HIGH_CONTRAST_ALPHA).compositeOver(scheme.surfaceContainerLow),
                    cell.first,
                )
                assertEquals(text, cell.content)
                assertNull(cell.second)
            }
        }
    }

    @Test
    fun splitDatesHaveLegibleTextAcrossBothHalvesInEitherOrder() {
        val subjects = listOf(Color.Black, Color.White, Color.Blue, Color.Yellow, Color.Red, Color.Gray)
        for (scheme in themes) {
            for (first in subjects) {
                for (second in subjects) {
                    for (past in listOf(false, true)) {
                        val cell = examCellColors(first, second, past, highContrast = true, colors = scheme)
                        assertLegible(cell.content, cell.first)
                        assertLegible(cell.content, requireNotNull(cell.second))
                    }
                }
            }
        }
    }

    @Test
    fun normalColorsRetainTheirTintAndPastDatesRemainDistinct() {
        for (scheme in themes) {
            val normal = examCellColors(Color.Blue, Color.Red, false, false, scheme)
            assertEquals(Color.Blue.copy(alpha = 0.32f).compositeOver(scheme.surfaceContainerLow), normal.first)
            assertEquals(Color.Red.copy(alpha = 0.32f).compositeOver(scheme.surfaceContainerLow), normal.second)
            assertEquals(scheme.onSurface, normal.content)
            for (highContrast in listOf(true, false)) {
                val past = examCellColors(Color.Blue, null, true, highContrast, scheme)
                val future = examCellColors(Color.Blue, null, false, highContrast, scheme)
                assertNotEquals(past.first, future.first)
            }
        }
    }

    private fun assertLegible(text: Color, fill: Color) {
        val a = text.luminance()
        val b = fill.luminance()
        val contrast = (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f)
        assertTrue("Contrast was $contrast", contrast >= 4.5f)
    }
}

package com.marcoslorcar.clementime.ui.screens.subject

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import com.marcoslorcar.clementime.data.SUBJECT_HIGH_CONTRAST_ALPHA

private const val EXAM_TINT = 0.32f
private const val PAST_EXAM_TINT = 0.16f
private const val PAST_SATURATION = 0.20f

// At this relative luminance black and white have nearly equal contrast against the fill.
private const val BLACK_WHITE_CROSSOVER = 0.179f

internal data class ExamCellColors(val first: Color, val second: Color?, val content: Color)

internal fun examCellColors(
    first: Color,
    second: Color?,
    isPast: Boolean,
    highContrast: Boolean,
    colors: ColorScheme,
): ExamCellColors {
    val alpha =
        when {
            highContrast -> SUBJECT_HIGH_CONTRAST_ALPHA
            isPast -> PAST_EXAM_TINT
            else -> EXAM_TINT
        }
    fun tint(subject: Color): Color {
        val accent = if (isPast) lerp(colors.onSurfaceVariant, subject, PAST_SATURATION) else subject
        return accent.copy(alpha = alpha).compositeOver(colors.surfaceContainerLow)
    }

    val start = tint(first)
    val end = second?.let(::tint)
    if (!highContrast) {
        return ExamCellColors(start, end, if (isPast) colors.onSurfaceVariant else colors.onSurface)
    }

    val darkText = start.luminance() >= BLACK_WHITE_CROSSOVER
    // A single caption crosses both halves. Adjust only a conflicting second color.
    val adjustedEnd = end?.let { fill ->
        val overlay = if (darkText) Color.White else Color.Black
        val matching = (fill.luminance() >= BLACK_WHITE_CROSSOVER) == darkText
        if (matching) fill else overlay.copy(alpha = if (darkText) 0.5f else 0.6f).compositeOver(fill)
    }
    return ExamCellColors(start, adjustedEnd, if (darkText) Color.Black else Color.White)
}

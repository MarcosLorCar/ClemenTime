package com.marcoslorcar.clementime.ui.components

internal data class ClassCardLayout(val titleLines: Int, val detailLines: Int)

private const val MAX_TITLE_LINES = 3

/** Reserve the first title line, then time/room, code/group and instructor, in that order. */
internal fun classCardLayout(
    availablePx: Int,
    titleLinePx: Int,
    detailLinePx: Int,
    hasCode: Boolean,
    hasProfessor: Boolean,
): ClassCardLayout {
    val requestedDetails = 1 + listOf(hasCode, hasProfessor).count { it }
    val details = ((availablePx - titleLinePx) / detailLinePx).coerceIn(0, requestedDetails)
    val titleLines = ((availablePx - details * detailLinePx) / titleLinePx).coerceIn(1, MAX_TITLE_LINES)
    return ClassCardLayout(titleLines, details)
}

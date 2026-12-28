package com.marcoslorcar.clementime.utils

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private val StartFadeColors = listOf(Color.Transparent, Color.Black)
private val EndFadeColors = listOf(Color.Black, Color.Transparent)

internal data class FadingEdgeStrip(
    val topLeft: Offset,
    val size: Size,
)

internal data class FadingEdgeStrips(
    val start: FadingEdgeStrip?,
    val end: FadingEdgeStrip?,
)

internal fun shouldUseOffscreenCompositing(
    canScrollBackward: Boolean,
    canScrollForward: Boolean,
    startEdgePx: Float,
    endEdgePx: Float,
): Boolean = (canScrollBackward && startEdgePx > 0f) || (canScrollForward && endEdgePx > 0f)

internal fun resolveFadingEdgesCompositingStrategy(
    canScrollBackward: Boolean,
    canScrollForward: Boolean,
    startEdgePx: Float,
    endEdgePx: Float,
): CompositingStrategy =
    if (shouldUseOffscreenCompositing(canScrollBackward, canScrollForward, startEdgePx, endEdgePx)) {
        CompositingStrategy.Offscreen
    } else {
        CompositingStrategy.Auto
    }

internal fun computeFadingEdgeStrips(
    viewportSize: Size,
    startEdgePx: Float,
    endEdgePx: Float,
    horizontal: Boolean,
): FadingEdgeStrips {
    if (!(viewportSize.width > 0f && viewportSize.height > 0f)) {
        return FadingEdgeStrips(start = null, end = null)
    }

    val axisLength = if (horizontal) viewportSize.width else viewportSize.height
    val startLength = startEdgePx.coerceAtMost(axisLength)
    val endLength = endEdgePx.coerceAtMost(axisLength)

    val startStrip =
        if (startLength > 0f) {
            if (horizontal) {
                FadingEdgeStrip(
                    topLeft = Offset.Zero,
                    size = Size(width = startLength, height = viewportSize.height),
                )
            } else {
                FadingEdgeStrip(
                    topLeft = Offset.Zero,
                    size = Size(width = viewportSize.width, height = startLength),
                )
            }
        } else {
            null
        }

    val endStrip =
        if (endLength > 0f) {
            if (horizontal) {
                FadingEdgeStrip(
                    topLeft = Offset(x = viewportSize.width - endLength, y = 0f),
                    size = Size(width = endLength, height = viewportSize.height),
                )
            } else {
                FadingEdgeStrip(
                    topLeft = Offset(x = 0f, y = viewportSize.height - endLength),
                    size = Size(width = viewportSize.width, height = endLength),
                )
            }
        } else {
            null
        }

    return FadingEdgeStrips(start = startStrip, end = endStrip)
}

/**
 * A custom modifier that applies a smooth gradient fade-out to the leading and trailing edges of a scrollable list
 * (LazyColumn or LazyRow) to signal that there is scrollable content beyond the current viewport. The fading edge
 * disappears dynamically when the user reaches the beginning/end of the list.
 */
fun Modifier.fadingEdges(
    state: LazyListState,
    topEdgeHeight: Dp = 16.dp,
    bottomEdgeHeight: Dp = 24.dp,
    horizontal: Boolean = false,
): Modifier =
    this.graphicsLayer {
            compositingStrategy =
                resolveFadingEdgesCompositingStrategy(
                    canScrollBackward = state.canScrollBackward,
                    canScrollForward = state.canScrollForward,
                    startEdgePx = topEdgeHeight.toPx(),
                    endEdgePx = bottomEdgeHeight.toPx(),
                )
        }
        .drawWithCache {
            val strips =
                computeFadingEdgeStrips(
                    viewportSize = size,
                    startEdgePx = topEdgeHeight.toPx(),
                    endEdgePx = bottomEdgeHeight.toPx(),
                    horizontal = horizontal,
                )

            val startBrush =
                strips.start?.let { strip ->
                    if (horizontal) {
                        Brush.horizontalGradient(
                            colors = StartFadeColors,
                            startX = strip.topLeft.x,
                            endX = strip.topLeft.x + strip.size.width,
                        )
                    } else {
                        Brush.verticalGradient(
                            colors = StartFadeColors,
                            startY = strip.topLeft.y,
                            endY = strip.topLeft.y + strip.size.height,
                        )
                    }
                }

            val endBrush =
                strips.end?.let { strip ->
                    if (horizontal) {
                        Brush.horizontalGradient(
                            colors = EndFadeColors,
                            startX = strip.topLeft.x,
                            endX = strip.topLeft.x + strip.size.width,
                        )
                    } else {
                        Brush.verticalGradient(
                            colors = EndFadeColors,
                            startY = strip.topLeft.y,
                            endY = strip.topLeft.y + strip.size.height,
                        )
                    }
                }

            onDrawWithContent {
                drawContent()

                if (strips.start != null && startBrush != null && state.canScrollBackward) {
                    drawRect(
                        brush = startBrush,
                        topLeft = strips.start.topLeft,
                        size = strips.start.size,
                        blendMode = BlendMode.DstIn,
                    )
                }

                if (strips.end != null && endBrush != null && state.canScrollForward) {
                    drawRect(
                        brush = endBrush,
                        topLeft = strips.end.topLeft,
                        size = strips.end.size,
                        blendMode = BlendMode.DstIn,
                    )
                }
            }
        }

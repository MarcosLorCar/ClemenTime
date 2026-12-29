package com.marcoslorcar.clementime.utils

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.CompositingStrategy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FadingEdgesUtilsTest {

    @Test
    fun offscreenGating_usesAutoWhenNeitherDirectionCanScroll() {
        assertFalse(
            shouldUseOffscreenCompositing(
                canScrollBackward = false,
                canScrollForward = false,
                startEdgePx = 32f,
                endEdgePx = 48f,
            )
        )
        assertEquals(
            CompositingStrategy.Auto,
            resolveFadingEdgesCompositingStrategy(
                canScrollBackward = false,
                canScrollForward = false,
                startEdgePx = 32f,
                endEdgePx = 48f,
            ),
        )
    }

    @Test
    fun offscreenGating_usesOffscreenWhenAnyActiveEdgeHasPositiveSize() {
        assertTrue(
            shouldUseOffscreenCompositing(
                canScrollBackward = true,
                canScrollForward = false,
                startEdgePx = 32f,
                endEdgePx = 0f,
            )
        )
        assertEquals(
            CompositingStrategy.Offscreen,
            resolveFadingEdgesCompositingStrategy(
                canScrollBackward = true,
                canScrollForward = false,
                startEdgePx = 32f,
                endEdgePx = 0f,
            ),
        )

        assertTrue(
            shouldUseOffscreenCompositing(
                canScrollBackward = false,
                canScrollForward = true,
                startEdgePx = 0f,
                endEdgePx = 48f,
            )
        )
        assertEquals(
            CompositingStrategy.Offscreen,
            resolveFadingEdgesCompositingStrategy(
                canScrollBackward = false,
                canScrollForward = true,
                startEdgePx = 0f,
                endEdgePx = 48f,
            ),
        )

        assertEquals(
            CompositingStrategy.Offscreen,
            resolveFadingEdgesCompositingStrategy(
                canScrollBackward = true,
                canScrollForward = true,
                startEdgePx = 32f,
                endEdgePx = 48f,
            ),
        )
    }

    @Test
    fun offscreenGating_usesAutoWhenScrollableDirectionsHaveZeroOrNegativeEdges() {
        assertEquals(
            CompositingStrategy.Auto,
            resolveFadingEdgesCompositingStrategy(
                canScrollBackward = true,
                canScrollForward = false,
                startEdgePx = 0f,
                endEdgePx = 48f,
            ),
        )
        assertEquals(
            CompositingStrategy.Auto,
            resolveFadingEdgesCompositingStrategy(
                canScrollBackward = false,
                canScrollForward = true,
                startEdgePx = 32f,
                endEdgePx = 0f,
            ),
        )
        assertEquals(
            CompositingStrategy.Auto,
            resolveFadingEdgesCompositingStrategy(
                canScrollBackward = true,
                canScrollForward = true,
                startEdgePx = -8f,
                endEdgePx = 0f,
            ),
        )
    }

    @Test
    fun computeFadingEdgeStrips_verticalBoundsCoverOnlyConfiguredStrips() {
        val strips =
            computeFadingEdgeStrips(
                viewportSize = Size(width = 400f, height = 800f),
                startEdgePx = 32f,
                endEdgePx = 48f,
                horizontal = false,
            )

        assertEquals(
            FadingEdgeStrip(topLeft = Offset(0f, 0f), size = Size(400f, 32f)),
            strips.start,
        )
        assertEquals(
            FadingEdgeStrip(topLeft = Offset(0f, 752f), size = Size(400f, 48f)),
            strips.end,
        )
    }

    @Test
    fun computeFadingEdgeStrips_horizontalBoundsCoverOnlyConfiguredStrips() {
        val strips =
            computeFadingEdgeStrips(
                viewportSize = Size(width = 600f, height = 120f),
                startEdgePx = 32f,
                endEdgePx = 48f,
                horizontal = true,
            )

        assertEquals(
            FadingEdgeStrip(topLeft = Offset(0f, 0f), size = Size(32f, 120f)),
            strips.start,
        )
        assertEquals(
            FadingEdgeStrip(topLeft = Offset(552f, 0f), size = Size(48f, 120f)),
            strips.end,
        )
    }

    @Test
    fun computeFadingEdgeStrips_zeroAndNegativeEdgeSizesReturnNullStrip() {
        val zeroStart =
            computeFadingEdgeStrips(
                viewportSize = Size(width = 400f, height = 800f),
                startEdgePx = 0f,
                endEdgePx = 48f,
                horizontal = false,
            )
        assertNull(zeroStart.start)
        assertEquals(
            FadingEdgeStrip(topLeft = Offset(0f, 752f), size = Size(400f, 48f)),
            zeroStart.end,
        )

        val negativeEnd =
            computeFadingEdgeStrips(
                viewportSize = Size(width = 400f, height = 800f),
                startEdgePx = 32f,
                endEdgePx = -10f,
                horizontal = true,
            )
        assertEquals(
            FadingEdgeStrip(topLeft = Offset(0f, 0f), size = Size(32f, 800f)),
            negativeEnd.start,
        )
        assertNull(negativeEnd.end)
    }

    @Test
    fun computeFadingEdgeStrips_clampsStripsOnNarrowViewportsWithoutNegativeOffsets() {
        val narrowVertical =
            computeFadingEdgeStrips(
                viewportSize = Size(width = 300f, height = 20f),
                startEdgePx = 32f,
                endEdgePx = 48f,
                horizontal = false,
            )
        assertEquals(
            FadingEdgeStrip(topLeft = Offset(0f, 0f), size = Size(300f, 20f)),
            narrowVertical.start,
        )
        assertEquals(
            FadingEdgeStrip(topLeft = Offset(0f, 0f), size = Size(300f, 20f)),
            narrowVertical.end,
        )

        val narrowHorizontal =
            computeFadingEdgeStrips(
                viewportSize = Size(width = 16f, height = 80f),
                startEdgePx = 32f,
                endEdgePx = 48f,
                horizontal = true,
            )
        assertEquals(
            FadingEdgeStrip(topLeft = Offset(0f, 0f), size = Size(16f, 80f)),
            narrowHorizontal.start,
        )
        assertEquals(
            FadingEdgeStrip(topLeft = Offset(0f, 0f), size = Size(16f, 80f)),
            narrowHorizontal.end,
        )
    }

    @Test
    fun computeFadingEdgeStrips_emptyOrUnspecifiedViewportReturnsNullStrips() {
        val zeroWidth =
            computeFadingEdgeStrips(
                viewportSize = Size(width = 0f, height = 200f),
                startEdgePx = 32f,
                endEdgePx = 48f,
                horizontal = true,
            )
        assertNull(zeroWidth.start)
        assertNull(zeroWidth.end)

        val zeroHeight =
            computeFadingEdgeStrips(
                viewportSize = Size(width = 200f, height = 0f),
                startEdgePx = 32f,
                endEdgePx = 48f,
                horizontal = false,
            )
        assertNull(zeroHeight.start)
        assertNull(zeroHeight.end)

        val unspecified =
            computeFadingEdgeStrips(
                viewportSize = Size.Unspecified,
                startEdgePx = 32f,
                endEdgePx = 48f,
                horizontal = false,
            )
        assertNull(unspecified.start)
        assertNull(unspecified.end)
    }
}

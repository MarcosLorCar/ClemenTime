package com.marcoslorcar.clementime

import org.junit.Assert.assertEquals
import org.junit.Test

class TabSlideDirectionTest {

    @Test
    fun forwardTabSwitch_enterAndPopEnterSlideFromRight() {
        assertEquals(1, tabSlideDirection(fromIndex = 0, toIndex = 1, fallbackDirection = 1, isExit = false))
        assertEquals(1, tabSlideDirection(fromIndex = 0, toIndex = 2, fallbackDirection = -1, isExit = false))
        assertEquals(1, tabSlideDirection(fromIndex = 1, toIndex = 2, fallbackDirection = -1, isExit = false))
    }

    @Test
    fun forwardTabSwitch_exitAndPopExitSlideToLeft() {
        assertEquals(-1, tabSlideDirection(fromIndex = 0, toIndex = 1, fallbackDirection = 1, isExit = true))
        assertEquals(-1, tabSlideDirection(fromIndex = 0, toIndex = 2, fallbackDirection = 1, isExit = true))
        assertEquals(-1, tabSlideDirection(fromIndex = 1, toIndex = 2, fallbackDirection = -1, isExit = true))
    }

    @Test
    fun backwardTabSwitch_enterAndPopEnterSlideFromLeft() {
        assertEquals(-1, tabSlideDirection(fromIndex = 1, toIndex = 0, fallbackDirection = 1, isExit = false))
        assertEquals(-1, tabSlideDirection(fromIndex = 2, toIndex = 0, fallbackDirection = -1, isExit = false))
        assertEquals(-1, tabSlideDirection(fromIndex = 2, toIndex = 1, fallbackDirection = 1, isExit = false))
    }

    @Test
    fun backwardTabSwitch_exitAndPopExitSlideToRight() {
        assertEquals(1, tabSlideDirection(fromIndex = 1, toIndex = 0, fallbackDirection = 1, isExit = true))
        assertEquals(1, tabSlideDirection(fromIndex = 2, toIndex = 0, fallbackDirection = 1, isExit = true))
        assertEquals(1, tabSlideDirection(fromIndex = 2, toIndex = 1, fallbackDirection = -1, isExit = true))
    }

    @Test
    fun sameTabTransition_usesFallbackDirectionAcrossAllTransitionTypes() {
        // enterTransition (fallback = 1, isExit = false)
        assertEquals(1, tabSlideDirection(fromIndex = 0, toIndex = 0, fallbackDirection = 1, isExit = false))
        // popEnterTransition (fallback = -1, isExit = false)
        assertEquals(-1, tabSlideDirection(fromIndex = 1, toIndex = 1, fallbackDirection = -1, isExit = false))
        // exitTransition & popExitTransition (fallback = 1, isExit = true)
        assertEquals(1, tabSlideDirection(fromIndex = 2, toIndex = 2, fallbackDirection = 1, isExit = true))
    }

    @Test
    fun nonTabTransitions_preserveOppositeEnterAndPopEnterFallbacks() {
        // Non-tab -> tab
        assertEquals(1, tabSlideDirection(fromIndex = -1, toIndex = 0, fallbackDirection = 1, isExit = false))
        assertEquals(-1, tabSlideDirection(fromIndex = -1, toIndex = 0, fallbackDirection = -1, isExit = false))

        // Tab -> non-tab
        assertEquals(1, tabSlideDirection(fromIndex = 0, toIndex = -1, fallbackDirection = 1, isExit = false))
        assertEquals(-1, tabSlideDirection(fromIndex = 0, toIndex = -1, fallbackDirection = -1, isExit = false))

        // Non-tab -> non-tab
        assertEquals(1, tabSlideDirection(fromIndex = -1, toIndex = -1, fallbackDirection = 1, isExit = false))
        assertEquals(-1, tabSlideDirection(fromIndex = -1, toIndex = -1, fallbackDirection = -1, isExit = false))
    }

    @Test
    fun nonTabTransitions_preserveIdenticalExitAndPopExitFallback() {
        assertEquals(1, tabSlideDirection(fromIndex = -1, toIndex = 0, fallbackDirection = 1, isExit = true))
        assertEquals(1, tabSlideDirection(fromIndex = 0, toIndex = -1, fallbackDirection = 1, isExit = true))
        assertEquals(1, tabSlideDirection(fromIndex = -1, toIndex = -1, fallbackDirection = 1, isExit = true))
    }
}

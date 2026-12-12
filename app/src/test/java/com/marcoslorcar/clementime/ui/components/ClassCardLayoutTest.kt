package com.marcoslorcar.clementime.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class ClassCardLayoutTest {
    @Test
    fun ninetyMinutesFitsTwoTitleLinesAndAllDetails() {
        assertEquals(ClassCardLayout(2, 3), classCardLayout(107, 28, 16, hasCode = true, hasProfessor = true))
    }

    @Test
    fun shorterCardsAndLargeTextKeepTimeBeforeOptionalDetails() {
        assertEquals(ClassCardLayout(1, 3), classCardLayout(73, 24, 16, hasCode = true, hasProfessor = true))
        assertEquals(ClassCardLayout(1, 2), classCardLayout(107, 42, 24, hasCode = true, hasProfessor = true))
        assertEquals(ClassCardLayout(1, 1), classCardLayout(35, 16, 16, hasCode = true, hasProfessor = true))
        assertEquals(ClassCardLayout(1, 0), classCardLayout(20, 24, 16, hasCode = true, hasProfessor = true))
    }

    @Test
    fun missingDetailsFreeSpaceForLongNames() {
        assertEquals(ClassCardLayout(3, 2), classCardLayout(120, 28, 16, hasCode = true, hasProfessor = false))
        assertEquals(ClassCardLayout(3, 2), classCardLayout(120, 28, 16, hasCode = false, hasProfessor = true))
        assertEquals(ClassCardLayout(3, 1), classCardLayout(120, 28, 16, hasCode = false, hasProfessor = false))
    }
}

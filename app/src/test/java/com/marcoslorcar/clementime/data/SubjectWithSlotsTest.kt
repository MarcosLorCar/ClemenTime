package com.marcoslorcar.clementime.data

import java.time.DayOfWeek
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Test

class SubjectWithSlotsTest {

    private fun testSubject(selectedLabGroup: String? = null) =
        Subject(
            id = 1L,
            code = "ALG",
            name = "Algorithms",
            color = Subject.PRESET_COLORS.first(),
            isActive = true,
            selectedLabGroup = selectedLabGroup,
        )

    private fun theorySlot(id: Long, labGroupName: String? = null) =
        ClassSlot(
            id = id,
            subjectId = 1L,
            dayOfWeek = DayOfWeek.MONDAY,
            startTime = LocalTime.of(9, 0),
            endTime = LocalTime.of(10, 30),
            labGroupName = labGroupName,
            entryType = EntryType.THEORY,
        )

    private fun labSlot(id: Long, labGroupName: String?) =
        ClassSlot(
            id = id,
            subjectId = 1L,
            dayOfWeek = DayOfWeek.TUESDAY,
            startTime = LocalTime.of(11, 0),
            endTime = LocalTime.of(12, 30),
            labGroupName = labGroupName,
            entryType = EntryType.LAB,
        )

    @Test
    fun visibleSlots_withSelectedLabGroup_returnsTheoryAndMatchingLabSlotsOnly() {
        val theory = theorySlot(id = 1L)
        val matchingLab = labSlot(id = 2L, labGroupName = "Lab-A1")
        val nonMatchingLab = labSlot(id = 3L, labGroupName = "Lab-B2")
        val unnamedLab = labSlot(id = 4L, labGroupName = null)
        val subjectWithSlots =
            SubjectWithSlots(
                subject = testSubject(selectedLabGroup = "Lab-A1"),
                slots = listOf(theory, nonMatchingLab, matchingLab, unnamedLab),
            )

        assertEquals(listOf(theory, matchingLab), subjectWithSlots.visibleSlots())
    }

    @Test
    fun visibleSlots_withNullSelectedLabGroup_returnsAllTheoryAndLabSlots() {
        val theory = theorySlot(id = 1L)
        val labA = labSlot(id = 2L, labGroupName = "Lab-A1")
        val labB = labSlot(id = 3L, labGroupName = "Lab-B2")
        val unnamedLab = labSlot(id = 4L, labGroupName = null)
        val allSlots = listOf(theory, labA, labB, unnamedLab)
        val subjectWithSlots =
            SubjectWithSlots(
                subject = testSubject(selectedLabGroup = null),
                slots = allSlots,
            )

        assertEquals(allSlots, subjectWithSlots.visibleSlots())
    }

    @Test
    fun visibleSlots_withSelectedLabGroup_alwaysIncludesTheorySlotsEvenWithDifferentLabGroupName() {
        val theory = theorySlot(id = 1L, labGroupName = "Other")
        val nonMatchingLab = labSlot(id = 2L, labGroupName = "Lab-B2")
        val subjectWithSlots =
            SubjectWithSlots(
                subject = testSubject(selectedLabGroup = "Lab-A1"),
                slots = listOf(theory, nonMatchingLab),
            )

        assertEquals(listOf(theory), subjectWithSlots.visibleSlots())
    }

    @Test
    fun visibleSlots_withNoSlots_returnsEmptyList() {
        val subjectWithSlots =
            SubjectWithSlots(
                subject = testSubject(selectedLabGroup = "Lab-A1"),
                slots = emptyList(),
            )

        assertEquals(emptyList<ClassSlot>(), subjectWithSlots.visibleSlots())
    }
}

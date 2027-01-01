package com.marcoslorcar.clementime.ui.components

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.marcoslorcar.clementime.data.ClassSlot
import com.marcoslorcar.clementime.data.EntryType
import com.marcoslorcar.clementime.data.Subject
import com.marcoslorcar.clementime.data.uiColor
import com.marcoslorcar.clementime.ui.theme.contrastingTextColor
import com.marcoslorcar.clementime.utils.DAY_END_TIME
import com.marcoslorcar.clementime.utils.DAY_START_TIME
import java.time.DayOfWeek
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduleMiniPreviewLayoutTest {

    private val testColors = MiniPreviewColors(highlightBorderColor = Color.Blue, overlapBorderColor = Color.Red)

    private fun subject(id: Long = 1L, code: String = "PROG", color: Int = 0xFF2196F3.toInt()) =
        Subject(id = id, code = code, name = code, color = color, isActive = true)

    private fun slot(
        id: Long = 1L,
        subjectId: Long = 1L,
        day: DayOfWeek = DayOfWeek.MONDAY,
        start: LocalTime = LocalTime.of(9, 0),
        end: LocalTime = LocalTime.of(11, 0),
        entryType: EntryType = EntryType.THEORY,
        isIgnored: Boolean = false,
    ) =
        ClassSlot(
            id = id,
            subjectId = subjectId,
            dayOfWeek = day,
            startTime = start,
            endTime = end,
            entryType = entryType,
            isIgnored = isIgnored,
        )

    @Test
    fun highlightIndex_matchesPositiveIdsAndIgnoresNonPositiveIds() {
        val sub = subject(id = 1L, code = "PROG")
        val index =
            buildHighlightIndex(
                highlightedSlotIds = setOf(0L, -5L, 42L),
                highlightedSlots = emptySet(),
            )

        assertTrue(index.isHighlighted(sub, slot(id = 42L)))
        assertFalse(index.isHighlighted(sub, slot(id = 0L)))
        assertFalse(index.isHighlighted(sub, slot(id = -5L)))
        assertFalse(index.isHighlighted(sub, slot(id = 99L)))
    }

    @Test
    fun highlightIndex_matchesHighlightedSlotsByPositiveIdOrCompositeKey() {
        val subA = subject(id = 1L, code = "PROG")
        val subB = subject(id = 2L, code = "ED")
        val highlightedById =
            slot(
                id = 10L,
                subjectId = 1L,
                day = DayOfWeek.MONDAY,
                start = LocalTime.of(9, 0),
                end = LocalTime.of(10, 0),
            )
        val highlightedComposite =
            slot(
                id = 0L,
                subjectId = 2L,
                day = DayOfWeek.WEDNESDAY,
                start = LocalTime.of(12, 0),
                end = LocalTime.of(14, 0),
            )

        val index =
            buildHighlightIndex(
                highlightedSlotIds = emptySet(),
                highlightedSlots = setOf(subA to highlightedById, subB to highlightedComposite),
            )

        // Matches by positive ID even if subject code or times differ (preserving exact original predicate)
        assertTrue(
            index.isHighlighted(
                subject(id = 99L, code = "OTHER"),
                slot(id = 10L, day = DayOfWeek.FRIDAY, start = LocalTime.of(16, 0), end = LocalTime.of(17, 0)),
            )
        )
        // Matches by composite key when ID is 0
        assertTrue(
            index.isHighlighted(
                subject(id = 50L, code = "ED"),
                slot(id = 0L, day = DayOfWeek.WEDNESDAY, start = LocalTime.of(12, 0), end = LocalTime.of(14, 0)),
            )
        )
        // Non-matching composite key (different end time) with ID 0 does not match
        assertFalse(
            index.isHighlighted(
                subject(id = 50L, code = "ED"),
                slot(id = 0L, day = DayOfWeek.WEDNESDAY, start = LocalTime.of(12, 0), end = LocalTime.of(13, 30)),
            )
        )
    }

    @Test
    fun computeLayout_emptySlotsReturnsDefaultMinutesAndNoGeometry() {
        val layout = computeMiniPreviewLayout(slots = emptyList(), colors = testColors)

        assertEquals(780, layout.totalMinutes)
        assertTrue(layout.slots.isEmpty())
    }

    @Test
    fun computeLayout_computesNormalizedGeometryLabelsAndIgnoredAlpha() {
        val theorySub = subject(id = 1L, code = "PROG", color = 0xFF2196F3.toInt())
        val labSub = subject(id = 2L, code = "IA", color = 0xFFFFC107.toInt())
        val theorySlot =
            slot(
                id = 1L,
                subjectId = 1L,
                day = DayOfWeek.MONDAY,
                start = LocalTime.of(9, 30),
                end = LocalTime.of(11, 30),
                entryType = EntryType.THEORY,
                isIgnored = false,
            )
        val ignoredLabSlot =
            slot(
                id = 2L,
                subjectId = 2L,
                day = DayOfWeek.FRIDAY,
                start = LocalTime.of(15, 0),
                end = LocalTime.of(17, 0),
                entryType = EntryType.LAB,
                isIgnored = true,
            )

        val layout =
            computeMiniPreviewLayout(
                slots = listOf(theorySub to theorySlot, labSub to ignoredLabSlot),
                colors = testColors,
                startTime = DAY_START_TIME,
                endTime = DAY_END_TIME,
            )

        assertEquals(780, layout.totalMinutes)
        assertEquals(2, layout.slots.size)

        val first = layout.slots[0]
        assertEquals(0, first.dayIndex)
        assertEquals(60f / 780f, first.topFraction, 1e-5f)
        assertEquals(120f / 780f, first.heightFraction, 1e-5f)
        assertEquals(120f / 780f, first.clusterHeightFraction, 1e-5f)
        assertEquals(1, first.columnCount)
        assertEquals(0, first.columnIndex)
        assertEquals(theorySub.uiColor.copy(alpha = 1f), first.fillColor)
        assertNull(first.borderColor)
        assertEquals(0f, first.borderWidthDp, 1e-5f)
        assertEquals("PROG", first.label)
        assertEquals(theorySub.uiColor.contrastingTextColor(), first.textColor)

        val second = layout.slots[1]
        assertEquals(4, second.dayIndex)
        assertEquals(390f / 780f, second.topFraction, 1e-5f)
        assertEquals(120f / 780f, second.heightFraction, 1e-5f)
        assertEquals(labSub.uiColor.copy(alpha = 0.3f), second.fillColor)
        assertEquals("IA-L", second.label)
        assertEquals(Color.Black, second.textColor)
    }

    @Test
    fun computeLayout_packsOverlappingClustersAndAppliesHighlightPrecedence() {
        val sub1 = subject(id = 1L, code = "BD")
        val sub2 = subject(id = 2L, code = "SO")
        val s1 =
            slot(
                id = 10L,
                subjectId = 1L,
                day = DayOfWeek.TUESDAY,
                start = LocalTime.of(9, 0),
                end = LocalTime.of(12, 0),
            )
        val s2 =
            slot(
                id = 20L,
                subjectId = 2L,
                day = DayOfWeek.TUESDAY,
                start = LocalTime.of(10, 0),
                end = LocalTime.of(10, 30),
            )

        val layout =
            computeMiniPreviewLayout(
                slots = listOf(sub1 to s1, sub2 to s2),
                colors = testColors,
                overlappingSlotIds = setOf(10L, 20L),
                highlightIndex = buildHighlightIndex(highlightedSlotIds = setOf(20L), highlightedSlots = emptySet()),
            )

        assertEquals(2, layout.slots.size)
        val first = layout.slots[0]
        val second = layout.slots[1]

        assertEquals(2, first.columnCount)
        assertEquals(0, first.columnIndex)
        assertEquals(Color.Red, first.borderColor)
        assertEquals(OVERLAP_BORDER_WIDTH_DP, first.borderWidthDp, 1e-5f)

        // Highlight overrides overlap, and clusterHeightFraction reflects the 3h cluster rather than 30m slot
        assertEquals(2, second.columnCount)
        assertEquals(1, second.columnIndex)
        assertEquals(Color.Blue, second.borderColor)
        assertEquals(HIGHLIGHT_BORDER_WIDTH_DP, second.borderWidthDp, 1e-5f)
        assertEquals(30f / 780f, second.heightFraction, 1e-5f)
        assertEquals(180f / 780f, second.clusterHeightFraction, 1e-5f)
    }

    @Test
    fun computeLayout_expandsHoursForEarlyAndLateSlotsAndExcludesWeekendFromGrid() {
        val sub = subject(id = 1L, code = "ALG")
        val earlySlot = slot(id = 1L, day = DayOfWeek.MONDAY, start = LocalTime.of(7, 30), end = LocalTime.of(8, 30))
        val lateSlot = slot(id = 2L, day = DayOfWeek.THURSDAY, start = LocalTime.of(21, 30), end = LocalTime.of(22, 30))
        val saturdaySlot =
            slot(id = 3L, day = DayOfWeek.SATURDAY, start = LocalTime.of(10, 0), end = LocalTime.of(12, 0))

        val layout =
            computeMiniPreviewLayout(
                slots = listOf(sub to earlySlot, sub to lateSlot, sub to saturdaySlot),
                colors = testColors,
                startTime = DAY_START_TIME,
                endTime = DAY_END_TIME,
            )

        // Expanded from 07:30 to 22:30 = 15 hours = 900 minutes
        assertEquals(900, layout.totalMinutes)
        // Only Monday and Thursday slots are placed on the 5-day grid
        assertEquals(2, layout.slots.size)
        assertEquals(0f, layout.slots[0].topFraction, 1e-5f)
        assertEquals(60f / 900f, layout.slots[0].heightFraction, 1e-5f)
        assertEquals(840f / 900f, layout.slots[1].topFraction, 1e-5f)
        assertEquals(60f / 900f, layout.slots[1].heightFraction, 1e-5f)
    }

    @Test
    fun computeLayout_thirtySlotScheduleProducesFlatGeometryWithIndexedHighlights() {
        val weekdays =
            listOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)
        val slots =
            (0 until 30).map { i ->
                val day = weekdays[i % weekdays.size]
                val block = i / weekdays.size
                val startHour = 9 + block * 2
                val sub = subject(id = (i + 1).toLong(), code = "S$i")
                val classSlot =
                    slot(
                        id = (i + 1).toLong(),
                        subjectId = sub.id,
                        day = day,
                        start = LocalTime.of(startHour, 0),
                        end = LocalTime.of(startHour + 1, 30),
                        entryType = if (i % 3 == 0) EntryType.LAB else EntryType.THEORY,
                    )
                sub to classSlot
            }
        val highlighted = slots.filterIndexed { index, _ -> index % 5 == 0 }.toSet()
        val index = buildHighlightIndex(highlightedSlotIds = emptySet(), highlightedSlots = highlighted)

        val layout =
            computeMiniPreviewLayout(
                slots = slots,
                colors = testColors,
                highlightIndex = index,
            )

        assertEquals(30, layout.slots.size)
        assertEquals(6, layout.slots.count { it.borderColor == Color.Blue })
        assertEquals(10, layout.slots.count { it.label.endsWith("-L") })
    }

    @Test
    fun computeSlotBounds_mirrorsDaysAndOverlapColumnsInRtl() {
        val sub1 = subject(id = 1L, code = "PROG")
        val sub2 = subject(id = 2L, code = "ED")
        val sub3 = subject(id = 3L, code = "BD")
        val mondayCol0 =
            slot(id = 1L, subjectId = 1L, day = DayOfWeek.MONDAY, start = LocalTime.of(9, 0), end = LocalTime.of(11, 0))
        val mondayCol1 =
            slot(id = 2L, subjectId = 2L, day = DayOfWeek.MONDAY, start = LocalTime.of(9, 0), end = LocalTime.of(11, 0))
        val wednesday =
            slot(
                id = 3L,
                subjectId = 3L,
                day = DayOfWeek.WEDNESDAY,
                start = LocalTime.of(10, 0),
                end = LocalTime.of(12, 0),
            )
        val friday =
            slot(id = 4L, subjectId = 1L, day = DayOfWeek.FRIDAY, start = LocalTime.of(9, 0), end = LocalTime.of(11, 0))

        val layout =
            computeMiniPreviewLayout(
                slots = listOf(sub1 to mondayCol0, sub2 to mondayCol1, sub3 to wednesday, sub1 to friday),
                colors = testColors,
            )

        val canvasSize = Size(500f, 200f)
        val metrics = MiniPreviewDrawMetrics(canvasWidth = canvasSize.width, density = Density(1f))

        val mon0Geom = layout.slots.first { it.dayIndex == 0 && it.columnIndex == 0 }
        val mon1Geom = layout.slots.first { it.dayIndex == 0 && it.columnIndex == 1 }
        val wedGeom = layout.slots.first { it.dayIndex == 2 }
        val friGeom = layout.slots.first { it.dayIndex == 4 }

        val mon0Ltr = computeMiniPreviewSlotBounds(mon0Geom, canvasSize, metrics, LayoutDirection.Ltr)
        val mon1Ltr = computeMiniPreviewSlotBounds(mon1Geom, canvasSize, metrics, LayoutDirection.Ltr)
        val wedLtr = computeMiniPreviewSlotBounds(wedGeom, canvasSize, metrics, LayoutDirection.Ltr)
        val friLtr = computeMiniPreviewSlotBounds(friGeom, canvasSize, metrics, LayoutDirection.Ltr)

        val mon0Rtl = computeMiniPreviewSlotBounds(mon0Geom, canvasSize, metrics, LayoutDirection.Rtl)
        val mon1Rtl = computeMiniPreviewSlotBounds(mon1Geom, canvasSize, metrics, LayoutDirection.Rtl)
        val wedRtl = computeMiniPreviewSlotBounds(wedGeom, canvasSize, metrics, LayoutDirection.Rtl)
        val friRtl = computeMiniPreviewSlotBounds(friGeom, canvasSize, metrics, LayoutDirection.Rtl)

        // LTR: Monday is in leftmost fifth [0, 100), Friday is in rightmost fifth [400, 500)
        assertTrue(mon0Ltr.left >= 0f && mon0Ltr.left + mon0Ltr.width <= 100f)
        assertTrue(mon1Ltr.left >= 0f && mon1Ltr.left + mon1Ltr.width <= 100f)
        assertTrue(mon0Ltr.left < mon1Ltr.left)
        assertTrue(friLtr.left >= 400f && friLtr.left + friLtr.width <= 500f)

        // RTL: Monday mirrors to rightmost fifth [400, 500) and overlap columns mirror right-to-left
        assertTrue(mon0Rtl.left >= 400f && mon0Rtl.left + mon0Rtl.width <= 500f)
        assertTrue(mon1Rtl.left >= 400f && mon1Rtl.left + mon1Rtl.width <= 500f)
        assertTrue(mon0Rtl.left > mon1Rtl.left)
        assertEquals(mon0Ltr.top, mon0Rtl.top, 1e-5f)
        assertEquals(mon0Ltr.height, mon0Rtl.height, 1e-5f)
        assertEquals(canvasSize.width, mon0Ltr.left + mon0Rtl.left + mon0Rtl.width, 1f)
        assertEquals(canvasSize.width, mon1Ltr.left + mon1Rtl.left + mon1Rtl.width, 1f)

        // RTL: Friday mirrors to leftmost fifth [0, 100), Wednesday stays centered in [200, 300)
        assertTrue(friRtl.left >= 0f && friRtl.left + friRtl.width <= 100f)
        assertEquals(canvasSize.width, friLtr.left + friRtl.left + friRtl.width, 1f)
        assertEquals(wedLtr.left, wedRtl.left, 1e-5f)
        assertEquals(wedLtr.width, wedRtl.width, 1e-5f)
    }
}

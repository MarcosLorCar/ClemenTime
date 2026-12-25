package com.marcoslorcar.clementime.ui.widget

import com.marcoslorcar.clementime.data.ClassSlot
import com.marcoslorcar.clementime.data.Subject
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetTimelineTest {
    private val subject =
        Subject(id = 1, code = "IPO", name = "Interacción Persona-Ordenador", color = 0, isActive = true)

    private fun lesson(start: String, end: String) =
        subject to
            ClassSlot(
                subjectId = subject.id,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.parse(start),
                endTime = LocalTime.parse(end),
            )

    @Test
    fun longGapPreservesDurationAndHasNoLeadingOrTrailingSpace() {
        val early = lesson("08:00", "09:15")
        val late = lesson("18:25", "20:00")
        val segments = buildTimelineSegments(listOf(late, early))
        assertEquals(early.second.startTime, segments.first().startTime)
        assertEquals(late.second.endTime, segments.last().endTime)
        assertTrue(segments.zipWithNext().all { (left, right) -> left.endTime == right.startTime })
        val gaps = segments.filterIsInstance<WidgetTimelineSegment.EmptySegment>()
        assertEquals(19, gaps.size)
        assertTrue(gaps.all { Duration.between(it.startTime, it.endTime).toMinutes() in 1..30 })
        assertEquals(550L, gaps.sumOf { Duration.between(it.startTime, it.endTime).toMinutes() })
    }

    @Test
    fun titlesWrapOnlyWhenThereIsRoomAfterReservingTime() {
        assertEquals(WidgetTextLayout.INLINE, widgetTextLayout(20f, 1f))
        assertEquals(WidgetTextLayout.COMPACT, widgetTextLayout(40f, 1f))
        assertEquals(WidgetTextLayout.NORMAL, widgetTextLayout(60f, 1f))
        assertEquals(WidgetTextLayout.WRAPPED, widgetTextLayout(80f, 1f))
        assertEquals(WidgetTextLayout.NORMAL, widgetTextLayout(80f, 1.5f))
        assertEquals(WidgetTextLayout.INLINE, widgetTextLayout(60f, 2f))
    }

    @Test
    fun emptyDaysAndAdjacentOrOverlappingLessonsHaveNoGaps() {
        assertTrue(buildTimelineSegments(emptyList()).isEmpty())
        val segments =
            buildTimelineSegments(listOf(lesson("08:30", "10:00"), lesson("09:00", "10:30"), lesson("10:30", "11:00")))
        assertEquals(2, segments.size)
        val first = segments.first() as WidgetTimelineSegment.ClusterSegment
        assertEquals(2, first.cluster.columns.size)
        assertEquals(LocalTime.of(10, 30), first.endTime)
    }
}

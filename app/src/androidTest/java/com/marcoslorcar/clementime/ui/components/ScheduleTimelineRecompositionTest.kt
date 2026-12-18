package com.marcoslorcar.clementime.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.marcoslorcar.clementime.data.ClassSlot
import com.marcoslorcar.clementime.data.Subject
import com.marcoslorcar.clementime.utils.TimelineCluster
import com.marcoslorcar.clementime.utils.groupSlotsIntoClusters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

@RunWith(AndroidJUnit4::class)
class ScheduleTimelineRecompositionTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleClusters(dayOfWeek: DayOfWeek): List<TimelineCluster> {
        val subject = Subject(
            id = 1L,
            code = "CS101",
            name = "Algorithms",
            color = 0xFF2196F3.toInt(),
            isActive = true
        )
        val slots = listOf(
            subject to ClassSlot(
                id = 1L,
                subjectId = 1L,
                dayOfWeek = dayOfWeek,
                startTime = LocalTime.of(9, 0),
                endTime = LocalTime.of(10, 30),
                classroom = "A1.1"
            ),
            subject to ClassSlot(
                id = 2L,
                subjectId = 1L,
                dayOfWeek = dayOfWeek,
                startTime = LocalTime.of(11, 0),
                endTime = LocalTime.of(12, 30),
                classroom = "A1.2"
            )
        )
        return groupSlotsIntoClusters(slots)
    }

    @Test
    fun clockTicksDoNotRecomposeGridOrCardsAndMoveNowLine() {
        val today = LocalDate.now().dayOfWeek
        val clusters = sampleClusters(today)
        val clock = mutableStateOf(LocalTime.of(10, 0, 0))
        val timeProvider = { clock.value }

        var timelineCompositions = 0
        var hourGridCompositions = 0
        var classSlotCompositions = 0
        var nowLineCompositions = 0

        val tracker = ScheduleTimelineRecompositionTracker(
            onTimelineComposed = { timelineCompositions++ },
            onHourGridComposed = { hourGridCompositions++ },
            onClassSlotComposed = { classSlotCompositions++ },
            onNowLineComposed = { nowLineCompositions++ },
        )

        composeRule.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalScheduleTimelineRecompositionTracker provides tracker) {
                    ScheduleTimeline(
                        clusters = clusters,
                        startTime = LocalTime.of(8, 0),
                        endTime = LocalTime.of(20, 0),
                        showNowLine = true,
                        dayOfWeek = today,
                        onClickSubject = { _, _ -> },
                        currentTimeProvider = timeProvider,
                    )
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag(NOW_LINE_TEST_TAG).assertExists()

        val initialTop = composeRule.onNodeWithTag(NOW_LINE_TEST_TAG).getUnclippedBoundsInRoot().top
        val baselineTimeline = timelineCompositions
        val baselineHourGrid = hourGridCompositions
        val baselineClassSlot = classSlotCompositions
        val baselineNowLine = nowLineCompositions

        val ticks = listOf(
            LocalTime.of(10, 0, 30),
            LocalTime.of(10, 1, 0),
            LocalTime.of(10, 1, 30),
            LocalTime.of(10, 5, 0),
            LocalTime.of(10, 15, 0),
        )
        ticks.forEach { nextTime ->
            composeRule.runOnIdle { clock.value = nextTime }
            composeRule.waitForIdle()
        }

        val updatedTop = composeRule.onNodeWithTag(NOW_LINE_TEST_TAG).getUnclippedBoundsInRoot().top

        assertEquals(baselineTimeline, timelineCompositions)
        assertEquals(baselineHourGrid, hourGridCompositions)
        assertEquals(baselineClassSlot, classSlotCompositions)
        assertEquals(baselineNowLine, nowLineCompositions)
        assertTrue("Expected NowLine to move down from $initialTop to $updatedTop", updatedTop > initialTop)
    }

    @Test
    fun clockCrossingRangeTogglesNowLineWithoutRecomposingGridOrCards() {
        val today = LocalDate.now().dayOfWeek
        val clusters = sampleClusters(today)
        val clock = mutableStateOf(LocalTime.of(10, 0, 0))
        val timeProvider = { clock.value }

        var timelineCompositions = 0
        var hourGridCompositions = 0
        var classSlotCompositions = 0

        val tracker = ScheduleTimelineRecompositionTracker(
            onTimelineComposed = { timelineCompositions++ },
            onHourGridComposed = { hourGridCompositions++ },
            onClassSlotComposed = { classSlotCompositions++ },
        )

        composeRule.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalScheduleTimelineRecompositionTracker provides tracker) {
                    ScheduleTimeline(
                        clusters = clusters,
                        startTime = LocalTime.of(8, 0),
                        endTime = LocalTime.of(20, 0),
                        showNowLine = true,
                        dayOfWeek = today,
                        onClickSubject = { _, _ -> },
                        currentTimeProvider = timeProvider,
                    )
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag(NOW_LINE_TEST_TAG).assertExists()

        val baselineTimeline = timelineCompositions
        val baselineHourGrid = hourGridCompositions
        val baselineClassSlot = classSlotCompositions

        composeRule.runOnIdle { clock.value = LocalTime.of(7, 59, 0) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(NOW_LINE_TEST_TAG).assertDoesNotExist()

        composeRule.runOnIdle { clock.value = LocalTime.of(12, 0, 0) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(NOW_LINE_TEST_TAG).assertExists()

        composeRule.runOnIdle { clock.value = LocalTime.of(20, 1, 0) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(NOW_LINE_TEST_TAG).assertDoesNotExist()

        assertEquals(baselineTimeline, timelineCompositions)
        assertEquals(baselineHourGrid, hourGridCompositions)
        assertEquals(baselineClassSlot, classSlotCompositions)
    }

    @Test
    fun nonTodayPageDoesNotComposeNowLineOrTriggerUpdates() {
        val otherDay = LocalDate.now().dayOfWeek.plus(1)
        val clusters = sampleClusters(otherDay)
        val clock = mutableStateOf(LocalTime.of(10, 0, 0))
        var clockReads = 0
        val timeProvider = {
            clockReads++
            clock.value
        }

        var timelineCompositions = 0
        var hourGridCompositions = 0
        var classSlotCompositions = 0
        var nowLineCompositions = 0

        val tracker = ScheduleTimelineRecompositionTracker(
            onTimelineComposed = { timelineCompositions++ },
            onHourGridComposed = { hourGridCompositions++ },
            onClassSlotComposed = { classSlotCompositions++ },
            onNowLineComposed = { nowLineCompositions++ },
        )

        composeRule.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalScheduleTimelineRecompositionTracker provides tracker) {
                    ScheduleTimeline(
                        clusters = clusters,
                        startTime = LocalTime.of(8, 0),
                        endTime = LocalTime.of(20, 0),
                        showNowLine = true,
                        dayOfWeek = otherDay,
                        onClickSubject = { _, _ -> },
                        currentTimeProvider = timeProvider,
                    )
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag(NOW_LINE_TEST_TAG).assertDoesNotExist()
        assertEquals(0, nowLineCompositions)

        val baselineTimeline = timelineCompositions
        val baselineHourGrid = hourGridCompositions
        val baselineClassSlot = classSlotCompositions
        val baselineClockReads = clockReads

        composeRule.runOnIdle { clock.value = LocalTime.of(10, 0, 30) }
        composeRule.waitForIdle()
        composeRule.runOnIdle { clock.value = LocalTime.of(10, 1, 0) }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(NOW_LINE_TEST_TAG).assertDoesNotExist()
        assertEquals(0, nowLineCompositions)
        assertEquals(baselineTimeline, timelineCompositions)
        assertEquals(baselineHourGrid, hourGridCompositions)
        assertEquals(baselineClassSlot, classSlotCompositions)
        assertEquals(baselineClockReads, clockReads)
    }

    @Test
    fun showNowLineFalseDoesNotComposeNowLineOrRecomposeOnClockTicks() {
        val today = LocalDate.now().dayOfWeek
        val clusters = sampleClusters(today)
        val clock = mutableStateOf(LocalTime.of(10, 0, 0))
        val timeProvider = { clock.value }

        var timelineCompositions = 0
        var hourGridCompositions = 0
        var classSlotCompositions = 0
        var nowLineCompositions = 0

        val tracker = ScheduleTimelineRecompositionTracker(
            onTimelineComposed = { timelineCompositions++ },
            onHourGridComposed = { hourGridCompositions++ },
            onClassSlotComposed = { classSlotCompositions++ },
            onNowLineComposed = { nowLineCompositions++ },
        )

        composeRule.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalScheduleTimelineRecompositionTracker provides tracker) {
                    ScheduleTimeline(
                        clusters = clusters,
                        startTime = LocalTime.of(8, 0),
                        endTime = LocalTime.of(20, 0),
                        showNowLine = false,
                        dayOfWeek = today,
                        onClickSubject = { _, _ -> },
                        currentTimeProvider = timeProvider,
                    )
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag(NOW_LINE_TEST_TAG).assertDoesNotExist()
        assertEquals(0, nowLineCompositions)

        val baselineTimeline = timelineCompositions
        val baselineHourGrid = hourGridCompositions
        val baselineClassSlot = classSlotCompositions

        composeRule.runOnIdle { clock.value = LocalTime.of(10, 0, 30) }
        composeRule.waitForIdle()
        composeRule.runOnIdle { clock.value = LocalTime.of(10, 5, 0) }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(NOW_LINE_TEST_TAG).assertDoesNotExist()
        assertEquals(0, nowLineCompositions)
        assertEquals(baselineTimeline, timelineCompositions)
        assertEquals(baselineHourGrid, hourGridCompositions)
        assertEquals(baselineClassSlot, classSlotCompositions)
    }
}

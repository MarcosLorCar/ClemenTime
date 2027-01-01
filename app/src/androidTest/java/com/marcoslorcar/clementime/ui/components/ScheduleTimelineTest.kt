package com.marcoslorcar.clementime.ui.components

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.marcoslorcar.clementime.R
import com.marcoslorcar.clementime.data.ClassSlot
import com.marcoslorcar.clementime.data.EntryType
import com.marcoslorcar.clementime.data.Subject
import com.marcoslorcar.clementime.ui.theme.ClemenTimeTheme
import com.marcoslorcar.clementime.utils.groupSlotsIntoClusters
import java.time.DayOfWeek
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ScheduleTimelineTest {

    @get:Rule val composeRule = createComposeRule()

    private fun getString(resId: Int): String =
        InstrumentationRegistry.getInstrumentation().targetContext.getString(resId)

    @Test
    fun fiveDayPager_rendersCardsImmediatelyHandlesInteractionsAndSwipesCleanly() {
        val days =
            listOf(
                DayOfWeek.MONDAY,
                DayOfWeek.TUESDAY,
                DayOfWeek.WEDNESDAY,
                DayOfWeek.THURSDAY,
                DayOfWeek.FRIDAY,
            )
        val clustersByDay = days.mapIndexed { dayIndex, day ->
            val subjectBaseId = (dayIndex + 1) * 10L
            val theorySubject =
                Subject(
                    id = subjectBaseId + 1,
                    code = "CS10${dayIndex + 1}",
                    name = "Algorithms Day ${dayIndex + 1}",
                    color = 0xFF2196F3.toInt(),
                    isActive = true,
                )
            val labSubject =
                Subject(
                    id = subjectBaseId + 2,
                    code = "LAB10${dayIndex + 1}",
                    name = "Systems Lab ${dayIndex + 1}",
                    color = 0xFF4CAF50.toInt(),
                    isActive = true,
                )
            val ignoredSubject =
                Subject(
                    id = subjectBaseId + 3,
                    code = "OPT10${dayIndex + 1}",
                    name = "Seminar ${dayIndex + 1}",
                    color = 0xFFFF9800.toInt(),
                    isActive = true,
                )
            val slots =
                listOf(
                    theorySubject to
                        ClassSlot(
                            id = subjectBaseId + 1,
                            subjectId = theorySubject.id,
                            dayOfWeek = day,
                            startTime = LocalTime.of(9, 0),
                            endTime = LocalTime.of(10, 30),
                            professor = "Dr. Lovelace",
                            classroom = "Hall A",
                        ),
                    labSubject to
                        ClassSlot(
                            id = subjectBaseId + 2,
                            subjectId = labSubject.id,
                            dayOfWeek = day,
                            startTime = LocalTime.of(9, 0),
                            endTime = LocalTime.of(9, 30),
                            entryType = EntryType.LAB,
                            labGroupName = "L1",
                        ),
                    ignoredSubject to
                        ClassSlot(
                            id = subjectBaseId + 3,
                            subjectId = ignoredSubject.id,
                            dayOfWeek = day,
                            startTime = LocalTime.of(11, 0),
                            endTime = LocalTime.of(12, 0),
                            isIgnored = true,
                        ),
                )
            groupSlotsIntoClusters(slots)
        }

        var clickedPair: Pair<Long, Long>? = null
        var longClickedPair: Pair<Long, Long>? = null

        composeRule.setContent {
            ClemenTimeTheme {
                val pagerState = rememberPagerState(pageCount = { days.size })
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.fillMaxSize(),
                ) { page ->
                    ScheduleTimeline(
                        modifier = Modifier.fillMaxSize(),
                        clusters = clustersByDay[page],
                        dayOfWeek = days[page],
                        onClickSubject = { subjectId, slotId -> clickedPair = subjectId to slotId },
                        onLongClickSubject = { subjectId, slotId -> longClickedPair = subjectId to slotId },
                    )
                }
            }
        }

        // Day 1 cards appear immediately without fade-in animation delay
        composeRule.onNodeWithText("Algorithms Day 1").assertIsDisplayed().performClick()
        assertEquals(11L to 11L, clickedPair)

        composeRule.onNodeWithText("Algorithms Day 1").performTouchInput { longClick() }
        assertEquals(11L to 11L, longClickedPair)

        composeRule.onNodeWithContentDescription(getString(R.string.content_description_ignored)).assertIsDisplayed()

        // Swipe across the remaining 4 days without subcomposition errors
        for (dayNumber in 2..days.size) {
            composeRule.onNodeWithText("Algorithms Day ${dayNumber - 1}").performTouchInput { swipeLeft() }
            composeRule.waitForIdle()
            composeRule.onNodeWithText("Algorithms Day $dayNumber").assertIsDisplayed()
        }
    }
}

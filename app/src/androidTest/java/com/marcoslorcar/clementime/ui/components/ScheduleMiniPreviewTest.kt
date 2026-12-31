package com.marcoslorcar.clementime.ui.components

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.marcoslorcar.clementime.data.ClassSlot
import com.marcoslorcar.clementime.data.EntryType
import com.marcoslorcar.clementime.data.Subject
import com.marcoslorcar.clementime.ui.theme.ClemenTimeTheme
import java.time.DayOfWeek
import java.time.LocalTime
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ScheduleMiniPreviewTest {

    @get:Rule val composeRule = createComposeRule()

    @Test
    fun thirtySlotSchedule_rendersSlotsOnCanvasWithoutPerSlotTextNodes() {
        val weekdays =
            listOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)
        val slots =
            (0 until 30).map { i ->
                val day = weekdays[i % weekdays.size]
                val block = i / weekdays.size
                val startHour = 9 + block * 2
                val subject =
                    Subject(
                        id = (i + 1).toLong(),
                        code = "SUB$i",
                        name = "Subject $i",
                        color = Subject.PRESET_COLORS[i % Subject.PRESET_COLORS.size],
                        isActive = true,
                    )
                val classSlot =
                    ClassSlot(
                        id = (i + 1).toLong(),
                        subjectId = subject.id,
                        dayOfWeek = day,
                        startTime = LocalTime.of(startHour, 0),
                        endTime = LocalTime.of(startHour + 1, 30),
                        entryType = if (i % 2 == 0) EntryType.LAB else EntryType.THEORY,
                    )
                subject to classSlot
            }

        composeRule.setContent {
            ClemenTimeTheme(dynamicColor = false) {
                ScheduleMiniPreview(
                    slots = slots,
                    overlappingSlotIds = setOf(1L, 2L),
                    highlightedSlots = setOf(slots.first(), slots.last()),
                    modifier = Modifier.width(360.dp).height(180.dp),
                )
            }
        }

        // Slot labels are rendered via Canvas + TextMeasurer, not individual Compose Text nodes.
        composeRule.onNodeWithText("SUB0-L").assertDoesNotExist()
        composeRule.onNodeWithText("SUB1").assertDoesNotExist()
        composeRule.onAllNodesWithText("SUB", substring = true).assertCountEquals(0)
    }
}

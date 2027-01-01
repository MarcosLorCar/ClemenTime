package com.marcoslorcar.clementime.screenshots

import android.content.res.Configuration
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.marcoslorcar.clementime.data.ClassSlot
import com.marcoslorcar.clementime.data.EntryType
import com.marcoslorcar.clementime.data.Subject
import com.marcoslorcar.clementime.ui.components.ScheduleMiniPreview
import com.marcoslorcar.clementime.ui.theme.ClemenTimeTheme
import java.time.DayOfWeek
import java.time.LocalTime

private object ScheduleMiniPreviewFixture {
    val prog = Subject(id = 1, code = "PROG", name = "Programming", color = 0xFF2196F3.toInt(), isActive = true)
    val ed = Subject(id = 2, code = "ED", name = "Data Structures", color = 0xFF4CAF50.toInt(), isActive = true)
    val bd = Subject(id = 3, code = "BD", name = "Databases", color = 0xFFFF9800.toInt(), isActive = true)
    val so = Subject(id = 4, code = "SO", name = "Operating Systems", color = 0xFF9C27B0.toInt(), isActive = true)
    val ia = Subject(id = 5, code = "IA", name = "AI", color = 0xFFFFC107.toInt(), isActive = true)

    val compositeHighlightedSlot =
        ClassSlot(
            id = 0,
            subjectId = 4,
            dayOfWeek = DayOfWeek.THURSDAY,
            startTime = LocalTime.of(12, 0),
            endTime = LocalTime.of(14, 0),
            entryType = EntryType.LAB,
        )

    val slots: List<Pair<Subject, ClassSlot>> =
        listOf(
            // Default theory slot
            prog to
                ClassSlot(
                    id = 101,
                    subjectId = 1,
                    dayOfWeek = DayOfWeek.MONDAY,
                    startTime = LocalTime.of(9, 0),
                    endTime = LocalTime.of(11, 0),
                ),
            // Highlighted by ID
            ed to
                ClassSlot(
                    id = 102,
                    subjectId = 2,
                    dayOfWeek = DayOfWeek.TUESDAY,
                    startTime = LocalTime.of(10, 0),
                    endTime = LocalTime.of(12, 0),
                    entryType = EntryType.LAB,
                ),
            // Overlapping cluster (2 columns): one overlap-only, one overlap + highlighted by ID
            bd to
                ClassSlot(
                    id = 103,
                    subjectId = 3,
                    dayOfWeek = DayOfWeek.WEDNESDAY,
                    startTime = LocalTime.of(9, 30),
                    endTime = LocalTime.of(11, 30),
                ),
            prog to
                ClassSlot(
                    id = 104,
                    subjectId = 1,
                    dayOfWeek = DayOfWeek.WEDNESDAY,
                    startTime = LocalTime.of(10, 0),
                    endTime = LocalTime.of(12, 0),
                    entryType = EntryType.LAB,
                ),
            // Highlighted by composite key (id = 0)
            so to compositeHighlightedSlot,
            // Ignored slot (0.3 alpha) with light color to verify contrasting black text
            ia to
                ClassSlot(
                    id = 106,
                    subjectId = 5,
                    dayOfWeek = DayOfWeek.FRIDAY,
                    startTime = LocalTime.of(15, 0),
                    endTime = LocalTime.of(17, 30),
                    isIgnored = true,
                ),
        )

    val overlappingIds: Set<Long> = setOf(103L, 104L)
    val highlightedIds: Set<Long> = setOf(102L, 104L)
    val highlightedSlots: Set<Pair<Subject, ClassSlot>> = setOf(so to compositeHighlightedSlot)

    val extendedHoursSlots: List<Pair<Subject, ClassSlot>> =
        slots +
            listOf(
                ed to
                    ClassSlot(
                        id = 201,
                        subjectId = 2,
                        dayOfWeek = DayOfWeek.MONDAY,
                        startTime = LocalTime.of(7, 30),
                        endTime = LocalTime.of(8, 30),
                    ),
                bd to
                    ClassSlot(
                        id = 202,
                        subjectId = 3,
                        dayOfWeek = DayOfWeek.FRIDAY,
                        startTime = LocalTime.of(21, 0),
                        endTime = LocalTime.of(22, 30),
                    ),
            )
}

@PreviewTest
@Preview(showBackground = true, widthDp = 360, heightDp = 200, locale = "en")
@Composable
fun ScheduleMiniPreviewStatesLight() {
    ClemenTimeTheme(darkTheme = false, dynamicColor = false) {
        ScheduleMiniPreview(
            slots = ScheduleMiniPreviewFixture.slots,
            overlappingSlotIds = ScheduleMiniPreviewFixture.overlappingIds,
            highlightedSlotIds = ScheduleMiniPreviewFixture.highlightedIds,
            highlightedSlots = ScheduleMiniPreviewFixture.highlightedSlots,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@PreviewTest
@Preview(
    showBackground = true,
    widthDp = 360,
    heightDp = 200,
    locale = "en",
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
fun ScheduleMiniPreviewStatesDark() {
    ClemenTimeTheme(darkTheme = true, dynamicColor = false) {
        ScheduleMiniPreview(
            slots = ScheduleMiniPreviewFixture.slots,
            overlappingSlotIds = ScheduleMiniPreviewFixture.overlappingIds,
            highlightedSlotIds = ScheduleMiniPreviewFixture.highlightedIds,
            highlightedSlots = ScheduleMiniPreviewFixture.highlightedSlots,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@PreviewTest
@Preview(showBackground = true, widthDp = 360, heightDp = 150, locale = "en")
@Composable
fun ScheduleMiniPreviewExtendedHoursCompactLight() {
    ClemenTimeTheme(darkTheme = false, dynamicColor = false) {
        ScheduleMiniPreview(
            slots = ScheduleMiniPreviewFixture.extendedHoursSlots,
            overlappingSlotIds = ScheduleMiniPreviewFixture.overlappingIds,
            highlightedSlotIds = ScheduleMiniPreviewFixture.highlightedIds,
            highlightedSlots = ScheduleMiniPreviewFixture.highlightedSlots,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

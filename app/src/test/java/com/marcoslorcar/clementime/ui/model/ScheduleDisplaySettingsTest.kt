package com.marcoslorcar.clementime.ui.model

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import com.marcoslorcar.clementime.data.ActiveSlotTimeBounds
import com.marcoslorcar.clementime.data.ClassSlot
import com.marcoslorcar.clementime.data.Converters
import com.marcoslorcar.clementime.data.EntryType
import com.marcoslorcar.clementime.data.SettingsRepository
import com.marcoslorcar.clementime.data.Subject
import com.marcoslorcar.clementime.data.SubjectWithSlots
import com.marcoslorcar.clementime.testing.FakeScheduleDao
import com.marcoslorcar.clementime.testing.InMemoryPreferences
import java.time.DayOfWeek
import java.time.LocalTime
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScheduleDisplaySettingsTest {

    @Test
    fun localTimeIsoSerialization_preservesChronologicalOrderUnderLexicographicalMinMax() {
        val converters = Converters()
        val chronologicalTimes =
            listOf(
                LocalTime.of(0, 0),
                LocalTime.of(0, 5),
                LocalTime.of(7, 5),
                LocalTime.of(8, 15),
                LocalTime.of(8, 15, 30),
                LocalTime.of(8, 30),
                LocalTime.of(9, 45),
                LocalTime.of(10, 0),
                LocalTime.of(12, 30),
                LocalTime.of(19, 5),
                LocalTime.of(21, 30),
                LocalTime.of(23, 59),
            )

        val serialized = chronologicalTimes.map { requireNotNull(converters.fromLocalTime(it)) }
        assertEquals(serialized.sorted(), serialized)
        assertEquals(chronologicalTimes.first(), converters.toLocalTime(serialized.min()))
        assertEquals(chronologicalTimes.last(), converters.toLocalTime(serialized.max()))
    }

    @Test
    fun fitScheduleHoursToBounds_leavesSettingsUnchangedWhenBoundsMissingOrInvalid() = runTest {
        val (settings, store) = countingSettings(startHour = 8, startMinute = 30, endHour = 21, endMinute = 30)

        settings.fitScheduleHoursToBounds(null)
        settings.fitScheduleHoursToBounds(ActiveSlotTimeBounds(earliestStart = null, latestEnd = null))
        settings.fitScheduleHoursToBounds(ActiveSlotTimeBounds(earliestStart = LocalTime.of(9, 0), latestEnd = null))
        settings.fitScheduleHoursToBounds(ActiveSlotTimeBounds(earliestStart = null, latestEnd = LocalTime.of(18, 0)))
        settings.fitScheduleHoursToBounds(
            ActiveSlotTimeBounds(earliestStart = LocalTime.of(10, 0), latestEnd = LocalTime.of(10, 0))
        )
        settings.fitScheduleHoursToBounds(
            ActiveSlotTimeBounds(earliestStart = LocalTime.of(12, 0), latestEnd = LocalTime.of(10, 0))
        )

        assertEquals(0, store.writeCalls)
        assertEquals(8, settings.dayStartHourFlow.first())
        assertEquals(30, settings.dayStartMinuteFlow.first())
        assertEquals(21, settings.dayEndHourFlow.first())
        assertEquals(30, settings.dayEndMinuteFlow.first())
    }

    @Test
    fun fitScheduleHoursToBounds_skipsRedundantWritesWhenAlreadyFitted() = runTest {
        val (settings, store) = countingSettings(startHour = 8, startMinute = 15, endHour = 19, endMinute = 45)

        settings.fitScheduleHoursToBounds(
            ActiveSlotTimeBounds(earliestStart = LocalTime.of(8, 15), latestEnd = LocalTime.of(19, 45))
        )

        assertEquals(0, store.writeCalls)
    }

    @Test
    fun activeVisibleSlotTimeBounds_filtersByActiveStatusTheoryAndSelectedLabGroup() = runTest {
        val pinnedSubject =
            Subject(
                id = 1L,
                code = "SO",
                name = "Operating Systems",
                color = 0,
                isActive = true,
                selectedLabGroup = "Lab-A",
            )
        val unpinnedSubject =
            Subject(
                id = 2L,
                code = "BD",
                name = "Databases",
                color = 1,
                isActive = true,
                selectedLabGroup = null,
            )
        val inactiveSubject =
            Subject(
                id = 3L,
                code = "OLD",
                name = "Archived",
                color = 2,
                isActive = false,
                selectedLabGroup = null,
            )
        val dao =
            FakeScheduleDao(
                listOf(
                    SubjectWithSlots(
                        pinnedSubject,
                        listOf(
                            ClassSlot(
                                id = 1L,
                                subjectId = 1L,
                                dayOfWeek = DayOfWeek.MONDAY,
                                startTime = LocalTime.of(9, 0),
                                endTime = LocalTime.of(10, 30),
                                entryType = EntryType.THEORY,
                                labGroupName = "Other",
                            ),
                            ClassSlot(
                                id = 2L,
                                subjectId = 1L,
                                dayOfWeek = DayOfWeek.TUESDAY,
                                startTime = LocalTime.of(8, 30),
                                endTime = LocalTime.of(10, 0),
                                entryType = EntryType.LAB,
                                labGroupName = "Lab-A",
                            ),
                            ClassSlot(
                                id = 3L,
                                subjectId = 1L,
                                dayOfWeek = DayOfWeek.WEDNESDAY,
                                startTime = LocalTime.of(7, 0),
                                endTime = LocalTime.of(22, 30),
                                entryType = EntryType.LAB,
                                labGroupName = "Lab-B",
                            ),
                            ClassSlot(
                                id = 4L,
                                subjectId = 1L,
                                dayOfWeek = DayOfWeek.THURSDAY,
                                startTime = LocalTime.of(6, 30),
                                endTime = LocalTime.of(23, 0),
                                entryType = EntryType.LAB,
                                labGroupName = null,
                            ),
                        ),
                    ),
                    SubjectWithSlots(
                        unpinnedSubject,
                        listOf(
                            ClassSlot(
                                id = 5L,
                                subjectId = 2L,
                                dayOfWeek = DayOfWeek.FRIDAY,
                                startTime = LocalTime.of(18, 0),
                                endTime = LocalTime.of(20, 15),
                                entryType = EntryType.LAB,
                                labGroupName = "Lab-Z",
                            )
                        ),
                    ),
                    SubjectWithSlots(
                        inactiveSubject,
                        listOf(
                            ClassSlot(
                                id = 6L,
                                subjectId = 3L,
                                dayOfWeek = DayOfWeek.MONDAY,
                                startTime = LocalTime.of(6, 0),
                                endTime = LocalTime.of(23, 30),
                                entryType = EntryType.THEORY,
                            )
                        ),
                    ),
                )
            )

        val bounds = dao.getActiveVisibleSlotTimeBounds()
        assertEquals(LocalTime.of(8, 30), bounds?.earliestStart)
        assertEquals(LocalTime.of(20, 15), bounds?.latestEnd)

        val (settings, store) = countingSettings(startHour = 9, startMinute = 0, endHour = 19, endMinute = 0)
        settings.fitScheduleHoursToBounds(bounds)
        assertEquals(8, settings.dayStartHourFlow.first())
        assertEquals(30, settings.dayStartMinuteFlow.first())
        assertEquals(20, settings.dayEndHourFlow.first())
        assertEquals(15, settings.dayEndMinuteFlow.first())
        assertEquals(2, store.writeCalls)

        val emptyBounds = FakeScheduleDao().getActiveVisibleSlotTimeBounds()
        assertNull(emptyBounds?.earliestStart)
        assertNull(emptyBounds?.latestEnd)
    }
}

private suspend fun countingSettings(
    startHour: Int,
    startMinute: Int,
    endHour: Int,
    endMinute: Int,
): Pair<SettingsRepository, CountingPreferences> {
    val store = CountingPreferences()
    val settings =
        SettingsRepository(store).apply {
            setDayStartTime(startHour, startMinute)
            setDayEndTime(endHour, endMinute)
        }
    store.writeCalls = 0
    return settings to store
}

private class CountingPreferences(private val delegate: InMemoryPreferences = InMemoryPreferences()) :
    DataStore<Preferences> by delegate {
    var writeCalls = 0

    override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
        writeCalls++
        return delegate.updateData(transform)
    }
}

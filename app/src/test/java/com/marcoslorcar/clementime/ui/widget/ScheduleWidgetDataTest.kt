package com.marcoslorcar.clementime.ui.widget

import com.marcoslorcar.clementime.data.ClassSlot
import com.marcoslorcar.clementime.data.Subject
import com.marcoslorcar.clementime.data.SubjectWithSlots
import com.marcoslorcar.clementime.testing.FakeScheduleDao
import com.marcoslorcar.clementime.testing.inMemorySettingsRepository
import java.time.DayOfWeek
import java.time.LocalTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ScheduleWidgetDataTest {

    private fun subjectWithSlot(
        id: Long,
        code: String,
        semester: Int = 1,
        isActive: Boolean = true,
    ): SubjectWithSlots {
        val subject =
            Subject(
                id = id,
                code = code,
                name = "Subject $code",
                color = 0,
                semester = semester,
                isActive = isActive,
            )
        val slot =
            ClassSlot(
                subjectId = id,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(9, 0),
                endTime = LocalTime.of(10, 30),
            )
        return SubjectWithSlots(subject = subject, slots = listOf(slot))
    }

    @Test
    fun observeScheduleWidgetData_emitsSingleCompleteInitialSnapshot() = runTest {
        val sem1Active = subjectWithSlot(id = 1, code = "S1A", semester = 1, isActive = true)
        val sem1Inactive = subjectWithSlot(id = 2, code = "S1I", semester = 1, isActive = false)
        val sem2Active = subjectWithSlot(id = 3, code = "S2A", semester = 2, isActive = true)
        val dao = FakeScheduleDao(initialSubjects = listOf(sem1Active, sem1Inactive, sem2Active))
        val settings = inMemorySettingsRepository {
            setCurrentSemester(1)
            setThemeMode("dark")
            setSelectedTheme("ocean")
            setHighContrast(true)
        }

        val emissions = mutableListOf<ScheduleWidgetData>()
        val job =
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                observeScheduleWidgetData(dao, settings).collect { emissions.add(it) }
            }

        assertEquals(1, emissions.size)
        assertEquals(
            ScheduleWidgetData(
                subjectsWithSlots = listOf(sem1Active),
                themeMode = "dark",
                selectedTheme = "ocean",
                highContrast = true,
            ),
            emissions.single(),
        )
        job.cancel()
    }

    @Test
    fun observeScheduleWidgetData_suppressesEmissionsOnUnrelatedPreferenceWrites() = runTest {
        val sem1Active = subjectWithSlot(id = 1, code = "S1A", semester = 1, isActive = true)
        val dao = FakeScheduleDao(initialSubjects = listOf(sem1Active))
        val settings = inMemorySettingsRepository {
            setThemeMode("light")
            setSelectedTheme("clementine")
            setHighContrast(false)
        }

        val emissions = mutableListOf<ScheduleWidgetData>()
        val job =
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                observeScheduleWidgetData(dao, settings).collect { emissions.add(it) }
            }
        assertEquals(1, emissions.size)

        settings.setShowNowLine(false)
        settings.setScrollableTabs(true)
        // Re-writing the same values should also be deduplicated.
        settings.setThemeMode("light")
        settings.setHighContrast(false)

        assertEquals(1, emissions.size)
        job.cancel()
    }

    @Test
    fun observeScheduleWidgetData_emitsReactiveUpdatesForScheduleAndWidgetPreferences() = runTest {
        val sem1Subject = subjectWithSlot(id = 1, code = "S1", semester = 1, isActive = true)
        val sem2Subject = subjectWithSlot(id = 2, code = "S2", semester = 2, isActive = true)
        val dao = FakeScheduleDao(initialSubjects = listOf(sem1Subject, sem2Subject))
        val settings = inMemorySettingsRepository()

        val emissions = mutableListOf<ScheduleWidgetData>()
        val job =
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                observeScheduleWidgetData(dao, settings).collect { emissions.add(it) }
            }

        assertEquals(1, emissions.size)
        assertEquals(listOf(sem1Subject), emissions.last().subjectsWithSlots)

        settings.setThemeMode("dark")
        assertEquals(2, emissions.size)
        assertEquals("dark", emissions.last().themeMode)

        settings.setSelectedTheme("forest")
        assertEquals(3, emissions.size)
        assertEquals("forest", emissions.last().selectedTheme)

        settings.setHighContrast(true)
        assertEquals(4, emissions.size)
        assertTrue(emissions.last().highContrast)

        settings.setCurrentSemester(2)
        assertEquals(5, emissions.size)
        assertEquals(listOf(sem2Subject), emissions.last().subjectsWithSlots)

        val updatedSem2Subject = subjectWithSlot(id = 3, code = "S2B", semester = 2, isActive = true)
        dao.subjectsFlow.value = listOf(sem1Subject, sem2Subject, updatedSem2Subject)
        assertEquals(6, emissions.size)
        assertEquals(listOf(sem2Subject, updatedSem2Subject), emissions.last().subjectsWithSlots)

        job.cancel()
    }

    @Test
    fun loadInitialScheduleWidgetData_returnsInitialSnapshotOnSuccess() = runTest {
        val sem1Subject = subjectWithSlot(id = 1, code = "S1", semester = 1, isActive = true)
        val dao = FakeScheduleDao(initialSubjects = listOf(sem1Subject))
        val settings = inMemorySettingsRepository {
            setThemeMode("dark")
            setSelectedTheme("lavender")
            setHighContrast(true)
        }

        val initial = loadInitialScheduleWidgetData(observeScheduleWidgetData(dao, settings))

        assertEquals(
            ScheduleWidgetData(
                subjectsWithSlots = listOf(sem1Subject),
                themeMode = "dark",
                selectedTheme = "lavender",
                highContrast = true,
            ),
            initial,
        )
    }

    @Test
    fun loadInitialScheduleWidgetData_returnsNullOnNonCancellationError() = runTest {
        var caught: Exception? = null
        val failingFlow = flow<ScheduleWidgetData> { throw IllegalStateException("Room read failed") }

        val result = loadInitialScheduleWidgetData(failingFlow, onFailure = { caught = it })

        assertNull(result)
        assertTrue(caught is IllegalStateException)

        var emptyCaught: Exception? = null
        val emptyResult = loadInitialScheduleWidgetData(emptyFlow(), onFailure = { emptyCaught = it })
        assertNull(emptyResult)
        assertTrue(emptyCaught is NoSuchElementException)
    }

    @Test(expected = CancellationException::class)
    fun loadInitialScheduleWidgetData_propagatesCancellationException() = runTest {
        val cancellingFlow = flow<ScheduleWidgetData> { throw CancellationException("cancelled") }

        loadInitialScheduleWidgetData(
            dataFlow = cancellingFlow,
            onFailure = { throw AssertionError("Should not swallow cancellation") },
        )
    }
}

package com.marcoslorcar.clementime.ui.screens.conflictresolver

import com.marcoslorcar.clementime.data.ClassSlot
import com.marcoslorcar.clementime.data.EntryType
import com.marcoslorcar.clementime.data.Subject
import com.marcoslorcar.clementime.data.SubjectWithSlots
import com.marcoslorcar.clementime.data.SettingsRepository
import com.marcoslorcar.clementime.testing.FakeScheduleDao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalTime

@OptIn(ExperimentalCoroutinesApi::class)
class ConflictResolverViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var fakeDao: FakeScheduleDao
    private lateinit var fakeSettingsRepository: SettingsRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        fakeDao = FakeScheduleDao()
        fakeSettingsRepository = SettingsRepository(context = null)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `uiState contains sorted solutions with correct isCurrent flag`() = runTest {
        // Setup data: Subject 1 has two lab options (L1 and L2), unpinned (selectedLabGroup = null).
        val subject1 = Subject(id = 1L, name = "Subject 1", code = "S1", color = 0, isActive = true, selectedLabGroup = null)
        val s1Theory = ClassSlot(id = 1L, subjectId = 1L, dayOfWeek = DayOfWeek.MONDAY, startTime = LocalTime.of(9, 0), endTime = LocalTime.of(10, 0), entryType = EntryType.THEORY)
        val s1Lab1 = ClassSlot(id = 2L, subjectId = 1L, dayOfWeek = DayOfWeek.MONDAY, startTime = LocalTime.of(11, 0), endTime = LocalTime.of(12, 0), entryType = EntryType.LAB, labGroupName = "L1")
        val s1Lab2 = ClassSlot(id = 3L, subjectId = 1L, dayOfWeek = DayOfWeek.TUESDAY, startTime = LocalTime.of(11, 0), endTime = LocalTime.of(12, 0), entryType = EntryType.LAB, labGroupName = "L2")

        val subjects = listOf(
            SubjectWithSlots(subject1, listOf(s1Theory, s1Lab1, s1Lab2))
        )
        fakeDao.subjectsFlow.value = subjects

        val viewModel = ConflictResolverViewModel(
            dao = fakeDao,
            settingsRepository = fakeSettingsRepository,
            solverDispatcher = testDispatcher
        )
        val collectJob = launch {
            viewModel.uiState.collect {}
        }

        testDispatcher.scheduler.advanceUntilIdle()
        val state = viewModel.uiState.value

        assertFalse(state.isLoading)
        assertEquals(2, state.solutions.size)
        collectJob.cancel()
    }

    @Test
    fun `applySolution and undoLastApply restore previous lab selections`() = runTest {
        val subject1 = Subject(id = 1L, name = "Subject 1", code = "S1", color = 0, isActive = true, selectedLabGroup = "L1")
        val s1Theory = ClassSlot(id = 1L, subjectId = 1L, dayOfWeek = DayOfWeek.MONDAY, startTime = LocalTime.of(9, 0), endTime = LocalTime.of(10, 0), entryType = EntryType.THEORY)
        val s1Lab1 = ClassSlot(id = 2L, subjectId = 1L, dayOfWeek = DayOfWeek.MONDAY, startTime = LocalTime.of(11, 0), endTime = LocalTime.of(12, 0), entryType = EntryType.LAB, labGroupName = "L1")
        val s1Lab2 = ClassSlot(id = 3L, subjectId = 1L, dayOfWeek = DayOfWeek.TUESDAY, startTime = LocalTime.of(11, 0), endTime = LocalTime.of(12, 0), entryType = EntryType.LAB, labGroupName = "L2")

        fakeDao.subjectsFlow.value = listOf(SubjectWithSlots(subject1, listOf(s1Theory, s1Lab1, s1Lab2)))

        val viewModel = ConflictResolverViewModel(
            dao = fakeDao,
            settingsRepository = fakeSettingsRepository,
            solverDispatcher = testDispatcher
        )
        val collectJob = launch { viewModel.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()
        val state = viewModel.uiState.value

        val solutionToApply = state.solutions.first()
        viewModel.applySolution(solutionToApply)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(mapOf(1L to "L1"), fakeDao.updateSelectedLabGroupsCalledWith)

        viewModel.undoLastApply()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(mapOf(1L to "L1"), fakeDao.updateSelectedLabGroupsCalledWith)
        collectJob.cancel()
    }

    @Test
    fun `locking a lab group constrains solver to that lab group`() = runTest {
        val subject1 = Subject(id = 1L, name = "Subject 1", code = "S1", color = 0, isActive = true, selectedLabGroup = "L2")
        val s1Theory = ClassSlot(id = 1L, subjectId = 1L, dayOfWeek = DayOfWeek.MONDAY, startTime = LocalTime.of(9, 0), endTime = LocalTime.of(10, 0), entryType = EntryType.THEORY)
        val s1Lab1 = ClassSlot(id = 2L, subjectId = 1L, dayOfWeek = DayOfWeek.MONDAY, startTime = LocalTime.of(11, 0), endTime = LocalTime.of(12, 0), entryType = EntryType.LAB, labGroupName = "L1")
        val s1Lab2 = ClassSlot(id = 3L, subjectId = 1L, dayOfWeek = DayOfWeek.TUESDAY, startTime = LocalTime.of(11, 0), endTime = LocalTime.of(12, 0), entryType = EntryType.LAB, labGroupName = "L2")

        fakeDao.subjectsFlow.value = listOf(SubjectWithSlots(subject1, listOf(s1Theory, s1Lab1, s1Lab2)))

        val viewModel = ConflictResolverViewModel(
            dao = fakeDao,
            settingsRepository = fakeSettingsRepository,
            solverDispatcher = testDispatcher
        )
        val collectJob = launch { viewModel.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()
        val state = viewModel.uiState.value

        assertEquals(1, state.solutions.size)
        assertEquals(listOf("L2"), state.solutions[0].labSelections[1L])
        collectJob.cancel()
    }

    @Test
    fun `same time slot labs in unpinned subject does not cause self-conflict`() = runTest {
        val subject1 = Subject(id = 1L, name = "Subject 1", code = "S1", color = 0, isActive = true, selectedLabGroup = null)
        val s1Lab1 = ClassSlot(id = 1L, subjectId = 1L, dayOfWeek = DayOfWeek.MONDAY, startTime = LocalTime.of(10, 0), endTime = LocalTime.of(12, 0), entryType = EntryType.LAB, labGroupName = "L1")
        val s1Lab2 = ClassSlot(id = 2L, subjectId = 1L, dayOfWeek = DayOfWeek.MONDAY, startTime = LocalTime.of(10, 0), endTime = LocalTime.of(12, 0), entryType = EntryType.LAB, labGroupName = "L2")

        fakeDao.subjectsFlow.value = listOf(SubjectWithSlots(subject1, listOf(s1Lab1, s1Lab2)))

        val viewModel = ConflictResolverViewModel(
            dao = fakeDao,
            settingsRepository = fakeSettingsRepository,
            solverDispatcher = testDispatcher
        )
        val collectJob = launch { viewModel.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()
        val state = viewModel.uiState.value

        assertEquals(1, state.solutions.size)
        assertEquals(0, state.solutions[0].overlapsCount)
        collectJob.cancel()
    }

    @Test
    fun `isCurrent marks matching multi-subject solution with equivalent lab groups`() = runTest {
        val sub1 = Subject(
            id = 1L,
            name = "Sub 1",
            code = "S1",
            color = 0,
            isActive = true,
            selectedLabGroup = "L2"
        )
        val sub2 = Subject(
            id = 2L,
            name = "Sub 2",
            code = "S2",
            color = 0,
            isActive = true,
            selectedLabGroup = "G1"
        )
        val s1Lab1 = ClassSlot(
            id = 1L,
            subjectId = 1L,
            dayOfWeek = DayOfWeek.MONDAY,
            startTime = LocalTime.of(9, 0),
            endTime = LocalTime.of(10, 0),
            entryType = EntryType.LAB,
            labGroupName = "L1"
        )
        val s1Lab2 = ClassSlot(
            id = 2L,
            subjectId = 1L,
            dayOfWeek = DayOfWeek.MONDAY,
            startTime = LocalTime.of(9, 0),
            endTime = LocalTime.of(10, 0),
            entryType = EntryType.LAB,
            labGroupName = "L2"
        )
        val s2Lab1 = ClassSlot(
            id = 3L,
            subjectId = 2L,
            dayOfWeek = DayOfWeek.TUESDAY,
            startTime = LocalTime.of(10, 0),
            endTime = LocalTime.of(11, 0),
            entryType = EntryType.LAB,
            labGroupName = "G1"
        )
        val s2Lab2 = ClassSlot(
            id = 4L,
            subjectId = 2L,
            dayOfWeek = DayOfWeek.WEDNESDAY,
            startTime = LocalTime.of(10, 0),
            endTime = LocalTime.of(11, 0),
            entryType = EntryType.LAB,
            labGroupName = "G2"
        )

        fakeDao.subjectsFlow.value = listOf(
            SubjectWithSlots(sub1, listOf(s1Lab1, s1Lab2)),
            SubjectWithSlots(sub2, listOf(s2Lab1, s2Lab2))
        )

        val viewModel = ConflictResolverViewModel(
            dao = fakeDao,
            settingsRepository = fakeSettingsRepository,
            solverDispatcher = testDispatcher
        )
        val collectJob = launch { viewModel.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()
        val state = viewModel.uiState.value

        assertEquals(1, state.solutions.size)
        assertEquals(true, state.solutions[0].isCurrent)
        collectJob.cancel()
    }
}

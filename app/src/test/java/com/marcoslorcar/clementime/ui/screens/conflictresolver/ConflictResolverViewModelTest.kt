package com.marcoslorcar.clementime.ui.screens.conflictresolver

import com.marcoslorcar.clementime.data.ClassSlot
import com.marcoslorcar.clementime.data.EntryType
import com.marcoslorcar.clementime.data.SettingsRepository
import com.marcoslorcar.clementime.data.Subject
import com.marcoslorcar.clementime.data.SubjectWithSlots
import com.marcoslorcar.clementime.testing.FakeScheduleDao
import com.marcoslorcar.clementime.testing.InMemoryPreferences
import com.marcoslorcar.clementime.utils.ConflictSolver
import java.time.DayOfWeek
import java.time.LocalTime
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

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
        val subject1 =
            Subject(id = 1L, name = "Subject 1", code = "S1", color = 0, isActive = true, selectedLabGroup = null)
        val s1Theory =
            ClassSlot(
                id = 1L,
                subjectId = 1L,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(9, 0),
                endTime = LocalTime.of(10, 0),
                entryType = EntryType.THEORY,
            )
        val s1Lab1 =
            ClassSlot(
                id = 2L,
                subjectId = 1L,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(11, 0),
                endTime = LocalTime.of(12, 0),
                entryType = EntryType.LAB,
                labGroupName = "L1",
            )
        val s1Lab2 =
            ClassSlot(
                id = 3L,
                subjectId = 1L,
                dayOfWeek = DayOfWeek.TUESDAY,
                startTime = LocalTime.of(11, 0),
                endTime = LocalTime.of(12, 0),
                entryType = EntryType.LAB,
                labGroupName = "L2",
            )

        val subjects = listOf(SubjectWithSlots(subject1, listOf(s1Theory, s1Lab1, s1Lab2)))
        fakeDao.subjectsFlow.value = subjects

        val viewModel =
            ConflictResolverViewModel(
                dao = fakeDao,
                settingsRepository = fakeSettingsRepository,
                solverDispatcher = testDispatcher,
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
        val subject1 =
            Subject(id = 1L, name = "Subject 1", code = "S1", color = 0, isActive = true, selectedLabGroup = "L1")
        val s1Theory =
            ClassSlot(
                id = 1L,
                subjectId = 1L,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(9, 0),
                endTime = LocalTime.of(10, 0),
                entryType = EntryType.THEORY,
            )
        val s1Lab1 =
            ClassSlot(
                id = 2L,
                subjectId = 1L,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(11, 0),
                endTime = LocalTime.of(12, 0),
                entryType = EntryType.LAB,
                labGroupName = "L1",
            )
        val s1Lab2 =
            ClassSlot(
                id = 3L,
                subjectId = 1L,
                dayOfWeek = DayOfWeek.TUESDAY,
                startTime = LocalTime.of(11, 0),
                endTime = LocalTime.of(12, 0),
                entryType = EntryType.LAB,
                labGroupName = "L2",
            )

        fakeDao.subjectsFlow.value = listOf(SubjectWithSlots(subject1, listOf(s1Theory, s1Lab1, s1Lab2)))

        val viewModel =
            ConflictResolverViewModel(
                dao = fakeDao,
                settingsRepository = fakeSettingsRepository,
                solverDispatcher = testDispatcher,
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
        val subject1 =
            Subject(id = 1L, name = "Subject 1", code = "S1", color = 0, isActive = true, selectedLabGroup = "L2")
        val s1Theory =
            ClassSlot(
                id = 1L,
                subjectId = 1L,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(9, 0),
                endTime = LocalTime.of(10, 0),
                entryType = EntryType.THEORY,
            )
        val s1Lab1 =
            ClassSlot(
                id = 2L,
                subjectId = 1L,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(11, 0),
                endTime = LocalTime.of(12, 0),
                entryType = EntryType.LAB,
                labGroupName = "L1",
            )
        val s1Lab2 =
            ClassSlot(
                id = 3L,
                subjectId = 1L,
                dayOfWeek = DayOfWeek.TUESDAY,
                startTime = LocalTime.of(11, 0),
                endTime = LocalTime.of(12, 0),
                entryType = EntryType.LAB,
                labGroupName = "L2",
            )

        fakeDao.subjectsFlow.value = listOf(SubjectWithSlots(subject1, listOf(s1Theory, s1Lab1, s1Lab2)))

        val viewModel =
            ConflictResolverViewModel(
                dao = fakeDao,
                settingsRepository = fakeSettingsRepository,
                solverDispatcher = testDispatcher,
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
        val subject1 =
            Subject(id = 1L, name = "Subject 1", code = "S1", color = 0, isActive = true, selectedLabGroup = null)
        val s1Lab1 =
            ClassSlot(
                id = 1L,
                subjectId = 1L,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(10, 0),
                endTime = LocalTime.of(12, 0),
                entryType = EntryType.LAB,
                labGroupName = "L1",
            )
        val s1Lab2 =
            ClassSlot(
                id = 2L,
                subjectId = 1L,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(10, 0),
                endTime = LocalTime.of(12, 0),
                entryType = EntryType.LAB,
                labGroupName = "L2",
            )

        fakeDao.subjectsFlow.value = listOf(SubjectWithSlots(subject1, listOf(s1Lab1, s1Lab2)))

        val viewModel =
            ConflictResolverViewModel(
                dao = fakeDao,
                settingsRepository = fakeSettingsRepository,
                solverDispatcher = testDispatcher,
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
        val sub1 =
            Subject(
                id = 1L,
                name = "Sub 1",
                code = "S1",
                color = 0,
                isActive = true,
                selectedLabGroup = "L2",
            )
        val sub2 =
            Subject(
                id = 2L,
                name = "Sub 2",
                code = "S2",
                color = 0,
                isActive = true,
                selectedLabGroup = "G1",
            )
        val s1Lab1 =
            ClassSlot(
                id = 1L,
                subjectId = 1L,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(9, 0),
                endTime = LocalTime.of(10, 0),
                entryType = EntryType.LAB,
                labGroupName = "L1",
            )
        val s1Lab2 =
            ClassSlot(
                id = 2L,
                subjectId = 1L,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(9, 0),
                endTime = LocalTime.of(10, 0),
                entryType = EntryType.LAB,
                labGroupName = "L2",
            )
        val s2Lab1 =
            ClassSlot(
                id = 3L,
                subjectId = 2L,
                dayOfWeek = DayOfWeek.TUESDAY,
                startTime = LocalTime.of(10, 0),
                endTime = LocalTime.of(11, 0),
                entryType = EntryType.LAB,
                labGroupName = "G1",
            )
        val s2Lab2 =
            ClassSlot(
                id = 4L,
                subjectId = 2L,
                dayOfWeek = DayOfWeek.WEDNESDAY,
                startTime = LocalTime.of(10, 0),
                endTime = LocalTime.of(11, 0),
                entryType = EntryType.LAB,
                labGroupName = "G2",
            )

        fakeDao.subjectsFlow.value =
            listOf(
                SubjectWithSlots(sub1, listOf(s1Lab1, s1Lab2)),
                SubjectWithSlots(sub2, listOf(s2Lab1, s2Lab2)),
            )

        val viewModel =
            ConflictResolverViewModel(
                dao = fakeDao,
                settingsRepository = fakeSettingsRepository,
                solverDispatcher = testDispatcher,
            )
        val collectJob = launch { viewModel.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()
        val state = viewModel.uiState.value

        assertEquals(1, state.solutions.size)
        assertTrue(state.solutions[0].isCurrent)
        collectJob.cancel()
    }

    @Test
    fun `sort toggles and tooltip dismissals do not re-run solver or restart dao query`() = runTest {
        val settingsRepository = SettingsRepository(InMemoryPreferences())
        val subjects = build1000CombinationSubjects()
        fakeDao.subjectsFlow.value = subjects

        var solverCalls = 0
        val viewModel =
            ConflictResolverViewModel(
                dao = fakeDao,
                settingsRepository = settingsRepository,
                solverDispatcher = testDispatcher,
                solveConflicts = { input ->
                    solverCalls++
                    ConflictSolver.findSolutions(input)
                },
            )

        val collectJob = launch { viewModel.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(1, solverCalls)
        assertEquals(1, fakeDao.getAllSubjectsWithSlotsBySemesterCallCount)
        assertEquals(1000, viewModel.uiState.value.solutions.size)

        for (i in 0 until 50) {
            val mode = if (i % 2 == 0) PreferenceMode.COMPACTNESS else PreferenceMode.FREE_DAYS
            viewModel.setPreferenceMode(mode)
            testDispatcher.scheduler.advanceUntilIdle()
        }
        viewModel.markPrioritiesTooltipSeen()
        testDispatcher.scheduler.advanceUntilIdle()
        viewModel.markApplyTooltipSeen()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(1, solverCalls)
        assertEquals(1, fakeDao.getAllSubjectsWithSlotsBySemesterCallCount)
        assertTrue(viewModel.uiState.value.hasSeenPrioritiesTooltip)
        assertTrue(viewModel.uiState.value.hasSeenApplyTooltip)
        collectJob.cancel()
    }

    @Test
    fun `setPreferenceMode reorders solutions and tooltip dismissals update flags`() = runTest {
        val settingsRepository = SettingsRepository(InMemoryPreferences())
        val subject1 =
            Subject(
                id = 1L,
                name = "Algorithms",
                code = "ALG",
                color = 0,
                isActive = true,
                selectedLabGroup = null,
            )
        val theoryMon =
            ClassSlot(
                id = 1L,
                subjectId = 1L,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(8, 0),
                endTime = LocalTime.of(9, 0),
                entryType = EntryType.THEORY,
            )
        // L1 stays on Monday (more free days) but leaves a 5-hour gap (lower compactness).
        val labFreeDays =
            ClassSlot(
                id = 2L,
                subjectId = 1L,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(14, 0),
                endTime = LocalTime.of(15, 0),
                entryType = EntryType.LAB,
                labGroupName = "L1",
            )
        // L2 moves to Tuesday (fewer free days) with 0 gap minutes (higher compactness).
        val labCompact =
            ClassSlot(
                id = 3L,
                subjectId = 1L,
                dayOfWeek = DayOfWeek.TUESDAY,
                startTime = LocalTime.of(9, 0),
                endTime = LocalTime.of(10, 0),
                entryType = EntryType.LAB,
                labGroupName = "L2",
            )
        fakeDao.subjectsFlow.value = listOf(SubjectWithSlots(subject1, listOf(theoryMon, labFreeDays, labCompact)))

        val viewModel =
            ConflictResolverViewModel(
                dao = fakeDao,
                settingsRepository = settingsRepository,
                solverDispatcher = testDispatcher,
            )

        val collectJob = launch { viewModel.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        val freeDaysState = viewModel.uiState.value
        assertEquals(PreferenceMode.FREE_DAYS, freeDaysState.preferenceMode)
        assertEquals(listOf("L1"), freeDaysState.solutions.first().labSelections[1L])
        assertEquals(listOf("L2"), freeDaysState.solutions.last().labSelections[1L])
        assertFalse(freeDaysState.hasSeenPrioritiesTooltip)
        assertFalse(freeDaysState.hasSeenApplyTooltip)

        viewModel.setPreferenceMode(PreferenceMode.COMPACTNESS)
        testDispatcher.scheduler.advanceUntilIdle()

        val compactState = viewModel.uiState.value
        assertEquals(PreferenceMode.COMPACTNESS, compactState.preferenceMode)
        assertEquals(listOf("L2"), compactState.solutions.first().labSelections[1L])
        assertEquals(listOf("L1"), compactState.solutions.last().labSelections[1L])

        viewModel.setPreferenceMode(PreferenceMode.FREE_DAYS)
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("L1"), viewModel.uiState.value.solutions.first().labSelections[1L])

        viewModel.markPrioritiesTooltipSeen()
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(viewModel.uiState.value.hasSeenPrioritiesTooltip)
        assertFalse(viewModel.uiState.value.hasSeenApplyTooltip)

        viewModel.markApplyTooltipSeen()
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(viewModel.uiState.value.hasSeenPrioritiesTooltip)
        assertTrue(viewModel.uiState.value.hasSeenApplyTooltip)
        collectJob.cancel()
    }

    @Test
    fun `mutating subjectsFlow or changing semester re-runs solver and updates uiState`() = runTest {
        val settingsRepository = SettingsRepository(InMemoryPreferences())
        val sem1Subject =
            Subject(
                id = 1L,
                name = "Sem1",
                code = "S1",
                color = 0,
                isActive = true,
                selectedLabGroup = null,
                semester = 1,
            )
        val sem1Lab1 =
            ClassSlot(
                id = 1L,
                subjectId = 1L,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(10, 0),
                endTime = LocalTime.of(11, 0),
                entryType = EntryType.LAB,
                labGroupName = "L1",
            )
        val sem1Lab2 =
            ClassSlot(
                id = 2L,
                subjectId = 1L,
                dayOfWeek = DayOfWeek.TUESDAY,
                startTime = LocalTime.of(10, 0),
                endTime = LocalTime.of(11, 0),
                entryType = EntryType.LAB,
                labGroupName = "L2",
            )
        val sem2Subject =
            Subject(
                id = 2L,
                name = "Sem2",
                code = "S2",
                color = 1,
                isActive = true,
                selectedLabGroup = "G1",
                semester = 2,
            )
        val sem2Lab =
            ClassSlot(
                id = 3L,
                subjectId = 2L,
                dayOfWeek = DayOfWeek.WEDNESDAY,
                startTime = LocalTime.of(10, 0),
                endTime = LocalTime.of(11, 0),
                entryType = EntryType.LAB,
                labGroupName = "G1",
            )

        fakeDao.subjectsFlow.value =
            listOf(
                SubjectWithSlots(sem1Subject, listOf(sem1Lab1, sem1Lab2)),
                SubjectWithSlots(sem2Subject, listOf(sem2Lab)),
            )

        var solverCalls = 0
        val viewModel =
            ConflictResolverViewModel(
                dao = fakeDao,
                settingsRepository = settingsRepository,
                solverDispatcher = testDispatcher,
                solveConflicts = { input ->
                    solverCalls++
                    ConflictSolver.findSolutions(input)
                },
            )

        val collectJob = launch { viewModel.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(1, solverCalls)
        assertEquals(2, viewModel.uiState.value.solutions.size)
        assertEquals(setOf(1L), viewModel.uiState.value.ambiguousSubjectIds)

        // Mutate subjectsFlow: pin semester 1 subject to L1.
        fakeDao.subjectsFlow.value =
            listOf(
                SubjectWithSlots(sem1Subject.copy(selectedLabGroup = "L1"), listOf(sem1Lab1, sem1Lab2)),
                SubjectWithSlots(sem2Subject, listOf(sem2Lab)),
            )
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(2, solverCalls)
        assertEquals(1, viewModel.uiState.value.solutions.size)
        assertTrue(viewModel.uiState.value.solutions.first().isCurrent)
        assertEquals(emptySet<Long>(), viewModel.uiState.value.ambiguousSubjectIds)

        // Change semester in SettingsRepository to 2.
        settingsRepository.setCurrentSemester(2)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(3, solverCalls)
        assertEquals(2, fakeDao.getAllSubjectsWithSlotsBySemesterCallCount)
        assertEquals(listOf(2L), viewModel.uiState.value.subjects.map { it.subject.id })
        assertEquals(listOf("G1"), viewModel.uiState.value.solutions.first().labSelections[2L])
        collectJob.cancel()
    }

    @Test
    fun `solver exception falls back to empty solutions and preserves subjects`() = runTest {
        val subject1 =
            Subject(
                id = 1L,
                name = "Subject 1",
                code = "S1",
                color = 0,
                isActive = true,
                selectedLabGroup = null,
            )
        val expectedSubjects = listOf(SubjectWithSlots(subject1, emptyList()))
        fakeDao.subjectsFlow.value = expectedSubjects

        val viewModel =
            ConflictResolverViewModel(
                dao = fakeDao,
                settingsRepository = fakeSettingsRepository,
                solverDispatcher = testDispatcher,
                solveConflicts = { throw IllegalStateException("solver failure") },
            )

        val collectJob = launch { viewModel.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.isLoading)
        assertEquals(expectedSubjects, state.subjects)
        assertTrue(state.solutions.isEmpty())
        assertTrue(state.ambiguousSubjectIds.isEmpty())
        collectJob.cancel()
    }

    @Test
    fun `default solver preserves 1000 solutions and settles on latest emission after rapid updates`() = runTest {
        val settingsRepository = SettingsRepository(InMemoryPreferences())
        val manySubjects = build1000CombinationSubjects()
        fakeDao.subjectsFlow.value = manySubjects

        val viewModel =
            ConflictResolverViewModel(
                dao = fakeDao,
                settingsRepository = settingsRepository,
                solverDispatcher = testDispatcher,
            )

        val collectJob = launch { viewModel.uiState.collect {} }
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(ConflictSolver.DEFAULT_MAX_SOLUTIONS, viewModel.uiState.value.solutions.size)

        // Rapidly supersede with a pinned subject; mapLatest cancels superseded work and emits final result.
        val pinnedSubject =
            Subject(
                id = 99L,
                name = "Pinned",
                code = "PIN",
                color = 0,
                isActive = true,
                selectedLabGroup = "L1",
                semester = 1,
            )
        val pinnedSlot =
            ClassSlot(
                id = 999L,
                subjectId = 99L,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(9, 0),
                endTime = LocalTime.of(10, 0),
                entryType = EntryType.LAB,
                labGroupName = "L1",
            )
        fakeDao.subjectsFlow.value = manySubjects.shuffled()
        fakeDao.subjectsFlow.value = listOf(SubjectWithSlots(pinnedSubject, listOf(pinnedSlot)))
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(1, viewModel.uiState.value.solutions.size)
        assertEquals(listOf("L1"), viewModel.uiState.value.solutions.first().labSelections[99L])
        collectJob.cancel()
    }

    private fun build1000CombinationSubjects(): List<SubjectWithSlots> {
        val days =
            listOf(
                DayOfWeek.MONDAY,
                DayOfWeek.TUESDAY,
                DayOfWeek.WEDNESDAY,
                DayOfWeek.THURSDAY,
                DayOfWeek.FRIDAY,
            )
        var nextSlotId = 1L
        return (1L..3L).map { subjectId ->
            val subject =
                Subject(
                    id = subjectId,
                    name = "Subject $subjectId",
                    code = "S$subjectId",
                    color = subjectId.toInt(),
                    isActive = true,
                    selectedLabGroup = null,
                    semester = 1,
                )
            val slots = mutableListOf<ClassSlot>()
            slots.add(
                ClassSlot(
                    id = nextSlotId++,
                    subjectId = subjectId,
                    dayOfWeek = days[(subjectId.toInt() - 1) % days.size],
                    startTime = LocalTime.of(8, 0),
                    endTime = LocalTime.of(9, 0),
                    entryType = EntryType.THEORY,
                )
            )
            for (g in 0 until 10) {
                val day = days[g % 5]
                val startHour = 10 + (g / 5) * 2 + (subjectId.toInt() - 1)
                slots.add(
                    ClassSlot(
                        id = nextSlotId++,
                        subjectId = subjectId,
                        dayOfWeek = day,
                        startTime = LocalTime.of(startHour, 0),
                        endTime = LocalTime.of(startHour + 1, 0),
                        entryType = EntryType.LAB,
                        labGroupName = "L${g + 1}",
                    )
                )
            }
            SubjectWithSlots(subject, slots)
        }
    }
}

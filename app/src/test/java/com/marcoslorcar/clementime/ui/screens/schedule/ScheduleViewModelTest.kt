package com.marcoslorcar.clementime.ui.screens.schedule

import com.marcoslorcar.clementime.data.ClassSlot
import com.marcoslorcar.clementime.data.EntryType
import com.marcoslorcar.clementime.data.PeriodConfig
import com.marcoslorcar.clementime.data.PeriodType
import com.marcoslorcar.clementime.data.SettingsRepository
import com.marcoslorcar.clementime.data.Subject
import com.marcoslorcar.clementime.data.SubjectWithSlots
import com.marcoslorcar.clementime.testing.FakeScheduleDao
import com.marcoslorcar.clementime.testing.InMemoryPreferences
import com.marcoslorcar.clementime.testing.inMemorySettingsRepository
import java.time.DayOfWeek
import java.time.LocalTime
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ScheduleViewModelTest {
    @Before fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

    @After fun tearDown() = Dispatchers.resetMain()

    @Test
    fun scheduleStateCombinesDisplaySettingsAndFiltersTheEffectivePeriod() = runTest {
        val subject =
            Subject(
                id = 1,
                code = "A",
                name = "Algebra",
                color = 0,
                isActive = true,
                semester = 3,
                selectedLabGroup = "A",
            )
        val theory =
            ClassSlot(
                id = 1,
                subjectId = 1,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(9, 0),
                endTime = LocalTime.of(10, 0),
            )
        val selectedLab = theory.copy(id = 2, entryType = EntryType.LAB, labGroupName = "A")
        val otherLab = selectedLab.copy(id = 3, labGroupName = "B")
        val otherPeriod = subject.copy(id = 2, semester = 1)
        val inactive = subject.copy(id = 3, isActive = false)
        val dao =
            FakeScheduleDao(
                listOf(
                    SubjectWithSlots(subject, listOf(theory, selectedLab, otherLab)),
                    SubjectWithSlots(otherPeriod, emptyList()),
                    SubjectWithSlots(inactive, emptyList()),
                )
            )
        val settings = scheduleSettings()
        val viewModel = ScheduleViewModel(dao, settings)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect {} }

        advanceUntilIdle()
        val state = viewModel.uiState.value
        assertFalse(state.isLoading)
        assertEquals(3, state.selectedSemester)
        assertEquals(settings.periodConfigFlow.first(), state.periodConfig)
        assertEquals(listOf(SubjectWithSlots(subject, listOf(theory, selectedLab))), state.subjectsWithSlots)
        assertTrue(state.hasOverlaps)
        assertTrue(state.hasAnySubjects)
        assertTrue(state.showAutoChangeTooltip)
        assertTrue(state.scrollableTabs)
        assertFalse(state.showNowLine)
        assertEquals("obvious", state.nowLineStyle)
        assertTrue(state.highContrast)
        assertFalse(state.onboardingTooltipsEnabled)
        assertTrue(state.hasSeenOptimizerTooltip)
        assertEquals(LocalTime.of(7, 15), state.dayStartTime)
        assertEquals(LocalTime.of(20, 45), state.dayEndTime)

        viewModel.changeTab(ScheduleTab.MONDAY)
        viewModel.toggleSemesterSwitcher()
        viewModel.changeSemester(1)
        advanceUntilIdle()
        val updated = viewModel.uiState.value
        assertEquals(ScheduleTab.MONDAY, updated.selectedTab)
        assertEquals(1, updated.selectedSemester)
        assertEquals(listOf(SubjectWithSlots(otherPeriod, emptyList())), updated.subjectsWithSlots)
        assertTrue(updated.isSemesterSwitcherVisible)
        assertFalse(updated.showAutoChangeTooltip)
        assertFalse(updated.hasOverlaps)
    }

    @Test
    fun scheduleStateExpandsDayBoundsToAccommodateEarlierAndLaterActiveSlots() = runTest {
        val subject =
            Subject(
                id = 1,
                code = "TC",
                name = "Tecnología de Computadores",
                color = 0,
                isActive = true,
                semester = 1,
            )
        val earlySlot =
            ClassSlot(
                id = 1,
                subjectId = 1,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(8, 15),
                endTime = LocalTime.of(9, 45),
            )
        val lateSlot =
            ClassSlot(
                id = 2,
                subjectId = 1,
                dayOfWeek = DayOfWeek.TUESDAY,
                startTime = LocalTime.of(20, 30),
                endTime = LocalTime.of(22, 0),
            )
        val dao = FakeScheduleDao(listOf(SubjectWithSlots(subject, listOf(earlySlot, lateSlot))))
        val settings = scheduleSettings {
            setCurrentSemester(1)
            setDayStartTime(8, 30)
            setDayEndTime(21, 30)
        }
        val viewModel = ScheduleViewModel(dao, settings)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect {} }

        advanceUntilIdle()
        val state = viewModel.uiState.value
        assertEquals(LocalTime.of(8, 15), state.dayStartTime)
        assertEquals(LocalTime.of(22, 0), state.dayEndTime)

        // Deleting the late slot fits persisted bounds tightly back to 08:15..09:45.
        viewModel.deleteSlot(lateSlot.id)
        advanceUntilIdle()
        assertEquals(8, settings.dayStartHourFlow.first())
        assertEquals(15, settings.dayStartMinuteFlow.first())
        assertEquals(9, settings.dayEndHourFlow.first())
        assertEquals(45, settings.dayEndMinuteFlow.first())
        assertEquals(0, dao.getAllSubjectsWithSlotsCalls)
        assertEquals(1, dao.getActiveVisibleSlotTimeBoundsCalls)

        // Saving an updated slot fits persisted bounds without calling getAllSubjectsWithSlots.
        viewModel.saveSlot(
            com.marcoslorcar.clementime.ui.model.ClassSlotUiModel(
                id = earlySlot.id,
                subjectId = subject.id,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(7, 30),
                endTime = LocalTime.of(11, 15),
                entryType = EntryType.THEORY,
            )
        )
        advanceUntilIdle()
        assertEquals(7, settings.dayStartHourFlow.first())
        assertEquals(30, settings.dayStartMinuteFlow.first())
        assertEquals(11, settings.dayEndHourFlow.first())
        assertEquals(15, settings.dayEndMinuteFlow.first())
        assertEquals(0, dao.getAllSubjectsWithSlotsCalls)
        assertEquals(2, dao.getActiveVisibleSlotTimeBoundsCalls)
    }

    @Test
    fun uiStateSubscribesToActiveSemesterAndDistinctSemestersInsteadOfAllSubjects() = runTest {
        val activeSem3 =
            Subject(
                id = 1,
                code = "ALG",
                name = "Algebra",
                color = 0,
                isActive = true,
                semester = 3,
            )
        val inactiveSem1 =
            Subject(
                id = 2,
                code = "CALC",
                name = "Calculus",
                color = 1,
                isActive = false,
                semester = 1,
            )
        val dao =
            FakeScheduleDao(
                listOf(
                    SubjectWithSlots(activeSem3, emptyList()),
                    SubjectWithSlots(inactiveSem1, emptyList()),
                )
            )
        val settings = scheduleSettings {
            setWasSemesterAutoChanged(false)
            setHasManuallyChangedSemester(false)
        }
        val viewModel = ScheduleViewModel(dao, settings)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect {} }

        advanceUntilIdle()
        assertEquals(0, dao.getAllSubjectsWithSlotsCalls)
        assertEquals(1, dao.observeSubjectSemestersCalls)
        assertEquals(listOf(3), dao.activeSubjectsBySemesterCalls)
        assertTrue(viewModel.uiState.value.hasAnySubjects)
        assertTrue(viewModel.uiState.value.showAutoChangeTooltip)

        viewModel.changeSemester(1)
        advanceUntilIdle()
        assertEquals(0, dao.getAllSubjectsWithSlotsCalls)
        assertEquals(listOf(3, 1), dao.activeSubjectsBySemesterCalls)
        assertEquals(emptyList<SubjectWithSlots>(), viewModel.uiState.value.subjectsWithSlots)
        assertTrue(viewModel.uiState.value.hasAnySubjects)
    }

    @Test
    fun tabSwipesAndSwitcherTogglesPreserveSubjectsReference() = runTest {
        val subject =
            Subject(
                id = 1,
                code = "OS",
                name = "Operating Systems",
                color = 0,
                isActive = true,
                semester = 1,
                selectedLabGroup = "L1",
            )
        val theory =
            ClassSlot(
                id = 1,
                subjectId = 1,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(9, 0),
                endTime = LocalTime.of(10, 30),
            )
        val lab =
            ClassSlot(
                id = 2,
                subjectId = 1,
                dayOfWeek = DayOfWeek.WEDNESDAY,
                startTime = LocalTime.of(11, 0),
                endTime = LocalTime.of(13, 0),
                entryType = EntryType.LAB,
                labGroupName = "L1",
            )
        val otherLab = lab.copy(id = 3, labGroupName = "L2")
        val dao = FakeScheduleDao(listOf(SubjectWithSlots(subject, listOf(theory, lab, otherLab))))
        val settings = scheduleSettings {
            setCurrentSemester(1)
        }
        val viewModel = ScheduleViewModel(dao, settings)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect {} }

        advanceUntilIdle()
        val initialSubjects = viewModel.uiState.value.subjectsWithSlots

        for (tab in ScheduleTab.entries) {
            viewModel.changeTab(tab)
            advanceUntilIdle()
            assertEquals(tab, viewModel.uiState.value.selectedTab)
            assertSame(initialSubjects, viewModel.uiState.value.subjectsWithSlots)
        }

        repeat(4) {
            viewModel.toggleSemesterSwitcher()
            advanceUntilIdle()
            assertSame(initialSubjects, viewModel.uiState.value.subjectsWithSlots)
        }

        assertEquals(0, dao.getAllSubjectsWithSlotsCalls)
        assertEquals(listOf(1), dao.activeSubjectsBySemesterCalls)
    }

    @Test
    fun semesterSwitchDoesNotEmitMismatchedSemesterAndSubjectsWhileDaoQueryIsPending() = runTest {
        val sem1Subject =
            Subject(
                id = 1,
                code = "S1",
                name = "Semester 1 Subject",
                color = 0,
                isActive = true,
                semester = 1,
            )
        val sem2Subject =
            Subject(
                id = 2,
                code = "S2",
                name = "Semester 2 Subject",
                color = 1,
                isActive = true,
                semester = 2,
            )
        val releaseSem2Query = CompletableDeferred<Unit>()
        val delegateDao =
            FakeScheduleDao(
                listOf(
                    SubjectWithSlots(sem1Subject, emptyList()),
                    SubjectWithSlots(sem2Subject, emptyList()),
                )
            )
        val delayedDao =
            object : com.marcoslorcar.clementime.data.ScheduleDao by delegateDao {
                override fun getActiveSubjectsWithSlotsBySemester(semester: Int): Flow<List<SubjectWithSlots>> {
                    val base = delegateDao.getActiveSubjectsWithSlotsBySemester(semester)
                    return if (semester == 2) base.onStart { releaseSem2Query.await() } else base
                }
            }
        val settings = scheduleSettings {
            setCurrentSemester(1)
        }
        val viewModel = ScheduleViewModel(delayedDao, settings)
        val observedStates = mutableListOf<ScheduleUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect { observedStates.add(it) }
        }

        advanceUntilIdle()
        assertEquals(1, viewModel.uiState.value.selectedSemester)
        assertEquals(listOf(sem1Subject), viewModel.uiState.value.subjectsWithSlots.map { it.subject })

        viewModel.changeSemester(2)
        advanceUntilIdle()
        // While semester 2's Room query is still pending, uiState must not pair semester 2 with semester 1 subjects.
        assertTrue(
            observedStates
                .filterNot { it.isLoading }
                .all { state ->
                    state.subjectsWithSlots.all { it.subject.semester == state.selectedSemester }
                }
        )

        releaseSem2Query.complete(Unit)
        advanceUntilIdle()
        assertEquals(2, viewModel.uiState.value.selectedSemester)
        assertEquals(listOf(sem2Subject), viewModel.uiState.value.subjectsWithSlots.map { it.subject })
        assertTrue(
            observedStates
                .filterNot { it.isLoading }
                .all { state ->
                    state.subjectsWithSlots.all { it.subject.semester == state.selectedSemester }
                }
        )
    }

    @Test
    fun detectAnyOverlapMatchesPairwiseComparisonAcrossEdgeCases() {
        val realSubject = Subject(id = 1, code = "S1", name = "Real 1", color = 0, isActive = true)
        val realSubject2 = Subject(id = 2, code = "S2", name = "Real 2", color = 1, isActive = true)
        val dummySubject = Subject(id = 3, code = "D1", name = "Dummy", color = 2, isActive = true, isDummy = true)

        fun slot(
            id: Long,
            subjectId: Long,
            day: DayOfWeek,
            startHour: Int,
            startMin: Int,
            endHour: Int,
            endMin: Int,
            isIgnored: Boolean = false,
        ) =
            ClassSlot(
                id = id,
                subjectId = subjectId,
                dayOfWeek = day,
                startTime = LocalTime.of(startHour, startMin),
                endTime = LocalTime.of(endHour, endMin),
                isIgnored = isIgnored,
            )

        val cases =
            listOf(
                emptyList(),
                listOf(
                    SubjectWithSlots(
                        realSubject,
                        listOf(
                            slot(1, 1, DayOfWeek.MONDAY, 9, 0, 10, 0),
                            slot(2, 1, DayOfWeek.MONDAY, 10, 0, 11, 0),
                            slot(3, 1, DayOfWeek.MONDAY, 11, 0, 12, 30),
                        ),
                    )
                ),
                listOf(
                    SubjectWithSlots(realSubject, listOf(slot(1, 1, DayOfWeek.TUESDAY, 9, 0, 10, 30))),
                    SubjectWithSlots(realSubject2, listOf(slot(2, 2, DayOfWeek.TUESDAY, 10, 0, 11, 0))),
                ),
                listOf(
                    SubjectWithSlots(
                        realSubject,
                        listOf(
                            slot(1, 1, DayOfWeek.WEDNESDAY, 9, 0, 14, 0),
                            slot(2, 1, DayOfWeek.WEDNESDAY, 10, 0, 10, 30),
                            slot(3, 1, DayOfWeek.WEDNESDAY, 11, 0, 12, 0),
                        ),
                    )
                ),
                listOf(
                    SubjectWithSlots(realSubject, listOf(slot(1, 1, DayOfWeek.MONDAY, 9, 0, 11, 0))),
                    SubjectWithSlots(realSubject2, listOf(slot(2, 2, DayOfWeek.THURSDAY, 9, 0, 11, 0))),
                ),
                listOf(
                    SubjectWithSlots(realSubject, listOf(slot(1, 1, DayOfWeek.FRIDAY, 9, 0, 11, 0))),
                    SubjectWithSlots(dummySubject, listOf(slot(2, 3, DayOfWeek.FRIDAY, 9, 30, 10, 30))),
                ),
                listOf(
                    SubjectWithSlots(
                        realSubject,
                        listOf(
                            slot(1, 1, DayOfWeek.MONDAY, 9, 0, 11, 0),
                            slot(2, 1, DayOfWeek.MONDAY, 9, 30, 10, 30, isIgnored = true),
                        ),
                    )
                ),
                listOf(
                    SubjectWithSlots(
                        realSubject,
                        listOf(
                            slot(1, 1, DayOfWeek.TUESDAY, 9, 0, 9, 0),
                            slot(2, 1, DayOfWeek.TUESDAY, 9, 0, 10, 0),
                        ),
                    )
                ),
                listOf(
                    SubjectWithSlots(
                        realSubject,
                        listOf(
                            slot(1, 1, DayOfWeek.TUESDAY, 9, 0, 11, 0),
                            slot(2, 1, DayOfWeek.TUESDAY, 10, 0, 10, 0),
                        ),
                    )
                ),
            )

        cases.forEachIndexed { index, subjects ->
            assertEquals(
                "Case $index mismatch between sweep-line and pairwise overlap detection",
                detectAnyOverlapPairwiseReference(subjects),
                detectAnyOverlap(subjects),
            )
        }
    }

    @Test
    fun changeSemesterAndToggleSemesterSwitcher_batchPreferenceWritesIntoSingleEdit() = runTest {
        val store = InMemoryPreferences()
        val settings =
            SettingsRepository(store).apply {
                setPeriodConfig(PeriodConfig.normalized(PeriodType.SEMESTERS, 2))
                setCurrentSemester(1)
                setHasManuallyChangedSemester(false)
                setWasSemesterAutoChanged(true)
            }
        val viewModel = ScheduleViewModel(FakeScheduleDao(), settings)
        val afterSeed = store.updateCount

        viewModel.toggleSemesterSwitcher()
        advanceUntilIdle()
        assertEquals(1, store.updateCount - afterSeed)
        assertTrue(settings.hasManuallyChangedSemesterFlow.first())
        assertFalse(settings.wasSemesterAutoChangedFlow.first())

        // Closing the switcher performs 0 writes.
        val afterOpen = store.updateCount
        viewModel.toggleSemesterSwitcher()
        advanceUntilIdle()
        assertEquals(0, store.updateCount - afterOpen)

        // Switching semester performs 1 write for currentSemester + manual flags.
        settings.setHasManuallyChangedSemester(false)
        settings.setWasSemesterAutoChanged(true)
        val beforeChange = store.updateCount
        viewModel.changeSemester(2)
        advanceUntilIdle()
        assertEquals(1, store.updateCount - beforeChange)
        assertEquals(2, settings.currentSemesterFlow.first())
        assertTrue(settings.hasManuallyChangedSemesterFlow.first())
        assertFalse(settings.wasSemesterAutoChangedFlow.first())
    }

    private fun detectAnyOverlapPairwiseReference(subjects: List<SubjectWithSlots>): Boolean {
        val allSlots = subjects.flatMap { s -> s.slots.map { s.subject to it } }
        val slotsByDay = allSlots.groupBy { it.second.dayOfWeek }
        for (daySlots in slotsByDay.values) {
            val sorted = daySlots.sortedBy { it.second.startTime }
            for (i in 0 until sorted.size - 1) {
                for (j in i + 1 until sorted.size) {
                    val sub1 = sorted[i].first
                    val sub2 = sorted[j].first
                    val s1 = sorted[i].second
                    val s2 = sorted[j].second
                    if (
                        !sub1.isDummy &&
                            !sub2.isDummy &&
                            !s1.isIgnored &&
                            !s2.isIgnored &&
                            s1.startTime < s2.endTime &&
                            s2.startTime < s1.endTime
                    ) {
                        return true
                    }
                }
            }
        }
        return false
    }
}

private suspend fun scheduleSettings(seed: suspend SettingsRepository.() -> Unit = {}): SettingsRepository =
    inMemorySettingsRepository {
        setPeriodConfig(PeriodConfig.normalized(PeriodType.TRIMESTERS, 3))
        setCurrentSemester(8)
        setHasManuallyChangedSemester(false)
        setWasSemesterAutoChanged(true)
        setScrollableTabs(true)
        setShowNowLine(false)
        setNowLineStyle("obvious")
        setHighContrast(true)
        setOnboardingTooltipsEnabled(false)
        setHasSeenOptimizerTooltip(true)
        setDayStartTime(7, 15)
        setDayEndTime(20, 45)
        seed()
    }

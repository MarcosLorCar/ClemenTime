package com.marcoslorcar.clementime.ui.screens.schedule

import com.marcoslorcar.clementime.data.ClassSlot
import com.marcoslorcar.clementime.data.EntryType
import com.marcoslorcar.clementime.data.PeriodConfig
import com.marcoslorcar.clementime.data.PeriodType
import com.marcoslorcar.clementime.data.SettingsRepository
import com.marcoslorcar.clementime.data.Subject
import com.marcoslorcar.clementime.data.SubjectWithSlots
import com.marcoslorcar.clementime.testing.FakeScheduleDao
import com.marcoslorcar.clementime.ui.model.ScheduleHours
import java.time.DayOfWeek
import java.time.LocalTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ScheduleViewModelTest {
    @Before
    fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun scheduleStateCombinesDisplaySettingsAndFiltersTheEffectivePeriod() = runTest {
        val subject = Subject(
            id = 1, code = "A", name = "Algebra", color = 0,
            isActive = true, semester = 3, selectedLabGroup = "A"
        )
        val theory = ClassSlot(
            id = 1, subjectId = 1, dayOfWeek = DayOfWeek.MONDAY,
            startTime = LocalTime.of(9, 0), endTime = LocalTime.of(10, 0)
        )
        val selectedLab = theory.copy(id = 2, entryType = EntryType.LAB, labGroupName = "A")
        val otherLab = selectedLab.copy(id = 3, labGroupName = "B")
        val otherPeriod = subject.copy(id = 2, semester = 1)
        val inactive = subject.copy(id = 3, isActive = false)
        val dao = FakeScheduleDao(
            listOf(
                SubjectWithSlots(subject, listOf(theory, selectedLab, otherLab)),
                SubjectWithSlots(otherPeriod, emptyList()),
                SubjectWithSlots(inactive, emptyList())
            )
        )
        val settings = ScheduleSettingsFake()
        val viewModel = ScheduleViewModel(dao, settings)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect {} }

        advanceUntilIdle()
        val state = viewModel.uiState.value
        assertFalse(state.isLoading)
        assertEquals(3, state.selectedSemester)
        assertEquals(settings.periodConfigFlow.value, state.periodConfig)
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
        val subject = Subject(
            id = 1, code = "TC", name = "Tecnología de Computadores", color = 0,
            isActive = true, semester = 1
        )
        val earlySlot = ClassSlot(
            id = 1, subjectId = 1, dayOfWeek = DayOfWeek.MONDAY,
            startTime = LocalTime.of(8, 15), endTime = LocalTime.of(9, 45)
        )
        val lateSlot = ClassSlot(
            id = 2, subjectId = 1, dayOfWeek = DayOfWeek.TUESDAY,
            startTime = LocalTime.of(20, 30), endTime = LocalTime.of(22, 0)
        )
        val dao = FakeScheduleDao(listOf(SubjectWithSlots(subject, listOf(earlySlot, lateSlot))))
        val settings = ScheduleSettingsFake().apply {
            currentSemesterFlow.value = 1
            dayStartHourFlow.value = 8
            dayStartMinuteFlow.value = 30
            dayEndHourFlow.value = 21
            dayEndMinuteFlow.value = 30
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
        assertEquals(8, settings.dayStartHourFlow.value)
        assertEquals(15, settings.dayStartMinuteFlow.value)
        assertEquals(9, settings.dayEndHourFlow.value)
        assertEquals(45, settings.dayEndMinuteFlow.value)
    }

    @Test
    fun uiStateSubscribesToActiveSemesterAndDistinctSemestersInsteadOfAllSubjects() = runTest {
        val activeSem3 = Subject(
            id = 1, code = "ALG", name = "Algebra", color = 0,
            isActive = true, semester = 3
        )
        val inactiveSem1 = Subject(
            id = 2, code = "CALC", name = "Calculus", color = 1,
            isActive = false, semester = 1
        )
        val dao = FakeScheduleDao(
            listOf(
                SubjectWithSlots(activeSem3, emptyList()),
                SubjectWithSlots(inactiveSem1, emptyList())
            )
        )
        val settings = ScheduleSettingsFake().apply {
            wasSemesterAutoChangedFlow.value = false
            hasManuallyChangedSemesterFlow.value = false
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
    fun tabSwipesAndSwitcherTogglesPreserveSubjectsReferenceAndAvoidRecomputation() = runTest {
        val subject = Subject(
            id = 1, code = "OS", name = "Operating Systems", color = 0,
            isActive = true, semester = 1, selectedLabGroup = "L1"
        )
        val theory = ClassSlot(
            id = 1, subjectId = 1, dayOfWeek = DayOfWeek.MONDAY,
            startTime = LocalTime.of(9, 0), endTime = LocalTime.of(10, 30)
        )
        val lab = ClassSlot(
            id = 2, subjectId = 1, dayOfWeek = DayOfWeek.WEDNESDAY,
            startTime = LocalTime.of(11, 0), endTime = LocalTime.of(13, 0),
            entryType = EntryType.LAB, labGroupName = "L1"
        )
        val otherLab = lab.copy(id = 3, labGroupName = "L2")
        val dao = FakeScheduleDao(listOf(SubjectWithSlots(subject, listOf(theory, lab, otherLab))))
        val settings = ScheduleSettingsFake().apply {
            currentSemesterFlow.value = 1
        }
        val viewModel = ScheduleViewModel(dao, settings)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect {} }

        advanceUntilIdle()
        val initialSubjects = viewModel.uiState.value.subjectsWithSlots
        assertEquals(1, viewModel.scheduleComputationCount)
        assertEquals(1, viewModel.hoursComputationCount)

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

        assertEquals(1, viewModel.scheduleComputationCount)
        assertEquals(1, viewModel.hoursComputationCount)
        assertEquals(0, dao.getAllSubjectsWithSlotsCalls)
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
            isIgnored: Boolean = false
        ) = ClassSlot(
            id = id,
            subjectId = subjectId,
            dayOfWeek = day,
            startTime = LocalTime.of(startHour, startMin),
            endTime = LocalTime.of(endHour, endMin),
            isIgnored = isIgnored
        )

        val cases = listOf(
            // Empty schedule
            emptyList(),
            // Adjacent non-overlapping slots
            listOf(
                SubjectWithSlots(
                    realSubject,
                    listOf(
                        slot(1, 1, DayOfWeek.MONDAY, 9, 0, 10, 0),
                        slot(2, 1, DayOfWeek.MONDAY, 10, 0, 11, 0),
                        slot(3, 1, DayOfWeek.MONDAY, 11, 0, 12, 30)
                    )
                )
            ),
            // Overlapping slots on the same day
            listOf(
                SubjectWithSlots(realSubject, listOf(slot(1, 1, DayOfWeek.TUESDAY, 9, 0, 10, 30))),
                SubjectWithSlots(realSubject2, listOf(slot(2, 2, DayOfWeek.TUESDAY, 10, 0, 11, 0)))
            ),
            // Nested/contained slot where maxEndTime comes from an earlier long slot
            listOf(
                SubjectWithSlots(
                    realSubject,
                    listOf(
                        slot(1, 1, DayOfWeek.WEDNESDAY, 9, 0, 14, 0),
                        slot(2, 1, DayOfWeek.WEDNESDAY, 10, 0, 10, 30),
                        slot(3, 1, DayOfWeek.WEDNESDAY, 11, 0, 12, 0)
                    )
                )
            ),
            // Same times on different days (no overlap)
            listOf(
                SubjectWithSlots(realSubject, listOf(slot(1, 1, DayOfWeek.MONDAY, 9, 0, 11, 0))),
                SubjectWithSlots(realSubject2, listOf(slot(2, 2, DayOfWeek.THURSDAY, 9, 0, 11, 0)))
            ),
            // Dummy subject overlapping a real subject (must not count)
            listOf(
                SubjectWithSlots(realSubject, listOf(slot(1, 1, DayOfWeek.FRIDAY, 9, 0, 11, 0))),
                SubjectWithSlots(dummySubject, listOf(slot(2, 3, DayOfWeek.FRIDAY, 9, 30, 10, 30)))
            ),
            // Ignored slot overlapping a normal slot (must not count)
            listOf(
                SubjectWithSlots(
                    realSubject,
                    listOf(
                        slot(1, 1, DayOfWeek.MONDAY, 9, 0, 11, 0),
                        slot(2, 1, DayOfWeek.MONDAY, 9, 30, 10, 30, isIgnored = true)
                    )
                )
            ),
            // Zero-duration slot at boundary vs inside an interval
            listOf(
                SubjectWithSlots(
                    realSubject,
                    listOf(
                        slot(1, 1, DayOfWeek.TUESDAY, 9, 0, 9, 0),
                        slot(2, 1, DayOfWeek.TUESDAY, 9, 0, 10, 0)
                    )
                )
            ),
            listOf(
                SubjectWithSlots(
                    realSubject,
                    listOf(
                        slot(1, 1, DayOfWeek.TUESDAY, 9, 0, 11, 0),
                        slot(2, 1, DayOfWeek.TUESDAY, 10, 0, 10, 0)
                    )
                )
            )
        )

        cases.forEachIndexed { index, subjects ->
            assertEquals(
                "Case $index mismatch between sweep-line and pairwise overlap detection",
                detectAnyOverlapPairwiseReference(subjects),
                detectAnyOverlap(subjects)
            )
        }
    }

    @Test
    fun benchmarkTabSwipesBaselineVsOptimized() = runTest {
        val seededSubjects = seedMultiSemesterSchedule(
            semesterCount = 4,
            subjectsPerSemester = 10,
            slotsPerSubject = 8
        )
        val swipeCount = 200
        val tabs = ScheduleTab.entries

        // Baseline: single-stage combine over getAllSubjectsWithSlots() + O(N^2) overlap check.
        val baselineDao = FakeScheduleDao(seededSubjects)
        val baselineSelectedTab = MutableStateFlow(ScheduleTab.MONDAY)
        val baselineHours = MutableStateFlow(ScheduleHours(LocalTime.of(8, 30), LocalTime.of(21, 30)))
        var baselineRecomputations = 0
        var baselineLastSubjects: List<SubjectWithSlots> = emptyList()

        val baselineJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            combine(
                baselineDao.getAllSubjectsWithSlots(),
                baselineSelectedTab,
                baselineHours
            ) { allSubjects, _, hours ->
                baselineRecomputations++
                val semesterSubjects = allSubjects.filter { it.subject.semester == 1 && it.subject.isActive }
                val filteredSubjects = semesterSubjects.map { sWithSlots ->
                    val filteredSlots = sWithSlots.slots.filter { slot ->
                        slot.entryType == EntryType.THEORY ||
                            sWithSlots.subject.selectedLabGroup == null ||
                            slot.labGroupName == sWithSlots.subject.selectedLabGroup
                    }
                    sWithSlots.copy(slots = filteredSlots)
                }
                detectAnyOverlapPairwiseReference(filteredSubjects)
                hours.accommodating(filteredSubjects.flatMap { it.slots })
                filteredSubjects
            }.collect { baselineLastSubjects = it }
        }
        advanceUntilIdle()

        val baselineStartNanos = System.nanoTime()
        for (i in 1..swipeCount) {
            baselineSelectedTab.value = tabs[i % tabs.size]
            advanceUntilIdle()
        }
        val baselineElapsedMs = (System.nanoTime() - baselineStartNanos) / 1_000_000.0
        baselineJob.cancel()

        // Optimized: ScheduleViewModel with active-semester DAO query + split flow + O(N log N) sweep-line.
        val optimizedDao = FakeScheduleDao(seededSubjects)
        val optimizedSettings = ScheduleSettingsFake().apply {
            currentSemesterFlow.value = 1
            periodConfigFlow.value = PeriodConfig.normalized(PeriodType.SEMESTERS, 4)
        }
        val viewModel = ScheduleViewModel(optimizedDao, optimizedSettings)
        val optimizedJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect {}
        }
        advanceUntilIdle()
        val initialSubjectsRef = viewModel.uiState.value.subjectsWithSlots

        val optimizedStartNanos = System.nanoTime()
        for (i in 1..swipeCount) {
            viewModel.changeTab(tabs[i % tabs.size])
            advanceUntilIdle()
            assertSame(initialSubjectsRef, viewModel.uiState.value.subjectsWithSlots)
        }
        val optimizedElapsedMs = (System.nanoTime() - optimizedStartNanos) / 1_000_000.0
        optimizedJob.cancel()

        println(
            "ScheduleViewModel tab-swipe benchmark ($swipeCount swipes, 4x10x8 slots): " +
                "baseline=${baselineRecomputations} recomputations (${String.format("%.2f", baselineElapsedMs)} ms), " +
                "optimized=${viewModel.scheduleComputationCount} recomputation " +
                "(${String.format("%.2f", optimizedElapsedMs)} ms)"
        )

        assertEquals(baselineLastSubjects, initialSubjectsRef)
        assertEquals(swipeCount + 1, baselineRecomputations)
        assertEquals(1, viewModel.scheduleComputationCount)
        assertEquals(1, viewModel.hoursComputationCount)
        assertEquals(0, optimizedDao.getAllSubjectsWithSlotsCalls)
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
                    if (!sub1.isDummy && !sub2.isDummy && !s1.isIgnored && !s2.isIgnored &&
                        s1.startTime < s2.endTime && s2.startTime < s1.endTime
                    ) {
                        return true
                    }
                }
            }
        }
        return false
    }

    private fun seedMultiSemesterSchedule(
        semesterCount: Int,
        subjectsPerSemester: Int,
        slotsPerSubject: Int
    ): List<SubjectWithSlots> {
        val days = listOf(
            DayOfWeek.MONDAY,
            DayOfWeek.TUESDAY,
            DayOfWeek.WEDNESDAY,
            DayOfWeek.THURSDAY,
            DayOfWeek.FRIDAY
        )
        var nextSubjectId = 1L
        var nextSlotId = 1L
        val result = mutableListOf<SubjectWithSlots>()
        for (semester in 1..semesterCount) {
            for (subjectIdx in 0 until subjectsPerSemester) {
                val subjectId = nextSubjectId++
                val subject = Subject(
                    id = subjectId,
                    code = "S${semester}_$subjectIdx",
                    name = "Subject $semester-$subjectIdx",
                    color = subjectIdx,
                    isActive = true,
                    semester = semester,
                    selectedLabGroup = "G1"
                )
                val slots = (0 until slotsPerSubject).map { slotIdx ->
                    val day = days[(subjectIdx + slotIdx) % days.size]
                    val startHour = 8 + ((subjectIdx + slotIdx) % 10)
                    ClassSlot(
                        id = nextSlotId++,
                        subjectId = subjectId,
                        dayOfWeek = day,
                        startTime = LocalTime.of(startHour, 0),
                        endTime = LocalTime.of(startHour + 1, 0),
                        entryType = if (slotIdx % 2 == 0) EntryType.THEORY else EntryType.LAB,
                        labGroupName = if (slotIdx % 2 == 0) null else if (slotIdx % 4 == 1) "G1" else "G2"
                    )
                }
                result.add(SubjectWithSlots(subject, slots))
            }
        }
        return result
    }
}

private class ScheduleSettingsFake : SettingsRepository(context = null) {
    override val currentSemesterFlow = MutableStateFlow(8)
    override val periodConfigFlow = MutableStateFlow(PeriodConfig.normalized(PeriodType.TRIMESTERS, 3))
    override val hasManuallyChangedSemesterFlow = MutableStateFlow(false)
    override val wasSemesterAutoChangedFlow = MutableStateFlow(true)
    override val scrollableTabsFlow = MutableStateFlow(true)
    override val showNowLineFlow = MutableStateFlow(false)
    override val nowLineStyleFlow = MutableStateFlow("obvious")
    override val highContrastFlow = MutableStateFlow(true)
    override val onboardingTooltipsEnabledFlow = MutableStateFlow(false)
    override val hasSeenOptimizerTooltipFlow = MutableStateFlow(true)
    override val dayStartHourFlow = MutableStateFlow(7)
    override val dayStartMinuteFlow = MutableStateFlow(15)
    override val dayEndHourFlow = MutableStateFlow(20)
    override val dayEndMinuteFlow = MutableStateFlow(45)

    override suspend fun setCurrentSemester(semester: Int) {
        currentSemesterFlow.value = semester
    }

    override suspend fun setHasManuallyChangedSemester(hasChanged: Boolean) {
        hasManuallyChangedSemesterFlow.value = hasChanged
    }

    override suspend fun setWasSemesterAutoChanged(autoChanged: Boolean) {
        wasSemesterAutoChangedFlow.value = autoChanged
    }

    override suspend fun setDayStartTime(hour: Int, minute: Int) {
        dayStartHourFlow.value = hour
        dayStartMinuteFlow.value = minute
    }

    override suspend fun setDayEndTime(hour: Int, minute: Int) {
        dayEndHourFlow.value = hour
        dayEndMinuteFlow.value = minute
    }
}

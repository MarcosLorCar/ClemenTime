package com.marcoslorcar.clementime.ui.screens.subject

import com.marcoslorcar.clementime.data.Exam
import com.marcoslorcar.clementime.data.ScheduleDao
import com.marcoslorcar.clementime.data.Subject
import com.marcoslorcar.clementime.data.SubjectWithSlots
import com.marcoslorcar.clementime.testing.FakeScheduleDao
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class FakeSettingsRepository : com.marcoslorcar.clementime.data.SettingsRepository(context = null) {
    val highContrastSubject = MutableStateFlow(false)
    override val highContrastFlow: Flow<Boolean> = highContrastSubject
    val startHourFlow = MutableStateFlow(9)
    val startMinuteFlow = MutableStateFlow(0)
    val endHourFlow = MutableStateFlow(20)
    val endMinuteFlow = MutableStateFlow(0)
    override val dayStartHourFlow: Flow<Int> = startHourFlow
    override val dayStartMinuteFlow: Flow<Int> = startMinuteFlow
    override val dayEndHourFlow: Flow<Int> = endHourFlow
    override val dayEndMinuteFlow: Flow<Int> = endMinuteFlow
    val currentSemesterSubject = MutableStateFlow(1)
    override val currentSemesterFlow: Flow<Int> = currentSemesterSubject

    override suspend fun setCurrentSemester(semester: Int) {
        currentSemesterSubject.value = semester
    }

    val selectedFacultyIdSubject = MutableStateFlow("")
    override val selectedFacultyIdFlow: Flow<String> = selectedFacultyIdSubject
    val lastKnownExamsHashSubject = MutableStateFlow("")
    override val lastKnownExamsHashFlow: Flow<String> = lastKnownExamsHashSubject
    val selectedExamConvocatoriaSubject = MutableStateFlow<String?>(null)
    override val selectedExamConvocatoriaFlow: Flow<String?> = selectedExamConvocatoriaSubject

    override suspend fun setSelectedExamConvocatoria(convocatoria: String) {
        selectedExamConvocatoriaSubject.value = convocatoria
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class SubjectsViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var fakeDao: FakeScheduleDao
    private lateinit var fakeSettingsRepository: FakeSettingsRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        fakeDao = FakeScheduleDao()
        fakeSettingsRepository = FakeSettingsRepository()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun TestScope.createViewModel(dao: ScheduleDao = fakeDao): SubjectsViewModel {
        val viewModel = SubjectsViewModel(dao, fakeSettingsRepository, null)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect {} }
        return viewModel
    }

    @Test
    fun searchQueryFiltering_filtersByNameAndCode() = runTest {
        val subjects =
            listOf(
                SubjectWithSlots(
                    subject = Subject(id = 1L, name = "Sistemas Operativos", code = "SO", color = 0, isActive = true),
                    slots = emptyList(),
                ),
                SubjectWithSlots(
                    subject =
                        Subject(id = 2L, name = "Redes de Computadores", code = "RED", color = 0, isActive = true),
                    slots = emptyList(),
                ),
            )
        fakeDao.subjectsFlow.value = subjects

        val viewModel = createViewModel()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(2, viewModel.uiState.value.filteredSubjects.size)

        // Filter by code "SO"
        viewModel.onEvent(SubjectsUiEvent.SearchQueryChanged("SO"))
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(1, viewModel.uiState.value.filteredSubjects.size)
        assertEquals("SO", viewModel.uiState.value.filteredSubjects.first().subject.code)

        // Filter by name "redes" (case-insensitive)
        viewModel.onEvent(SubjectsUiEvent.SearchQueryChanged("redes"))
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(1, viewModel.uiState.value.filteredSubjects.size)
        assertEquals("RED", viewModel.uiState.value.filteredSubjects.first().subject.code)

        // Filter non-matching string
        viewModel.onEvent(SubjectsUiEvent.SearchQueryChanged("Math"))
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(0, viewModel.uiState.value.filteredSubjects.size)
    }

    @Test
    fun toggleSubjectActive_invokesDaoUpdate() = runTest {
        val viewModel = createViewModel()
        viewModel.onEvent(SubjectsUiEvent.ToggleSubjectActive(10L, false))
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(false, fakeDao.updatedActiveStatus[10L])
    }

    @Test
    fun deleteSubject_invokesDaoDelete() = runTest {
        val viewModel = createViewModel()
        viewModel.onEvent(SubjectsUiEvent.DeleteSubject(5L))
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(listOf(5L), fakeDao.deletedSubjectIds)
    }

    @Test
    fun nukeAllSubjects_invokesDaoDeleteAll() = runTest {
        val viewModel = createViewModel()
        viewModel.onEvent(SubjectsUiEvent.NukeAllSubjects)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(true, fakeDao.deleteAllSubjectsCalled)
    }

    @Test
    fun toggleSubjectSelection_updatesState() = runTest {
        val viewModel = createViewModel()
        viewModel.onEvent(SubjectsUiEvent.ToggleSubjectSelection(42L))
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(setOf(42L), viewModel.uiState.value.selectedSubjectIds)
        assertEquals(true, viewModel.uiState.value.isInSelectionMode)

        // Toggle again to remove
        viewModel.onEvent(SubjectsUiEvent.ToggleSubjectSelection(42L))
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(emptySet<Long>(), viewModel.uiState.value.selectedSubjectIds)
        assertEquals(false, viewModel.uiState.value.isInSelectionMode)
    }

    @Test
    fun deleteSelectedSubjects_invokesDaoDeleteSelected() = runTest {
        val viewModel = createViewModel()
        viewModel.onEvent(SubjectsUiEvent.ToggleSubjectSelection(10L))
        viewModel.onEvent(SubjectsUiEvent.ToggleSubjectSelection(20L))
        viewModel.onEvent(SubjectsUiEvent.DeleteSelectedSubjects)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(listOf(10L, 20L), fakeDao.deleteSubjectsByIdsCalledWith)
        assertEquals(emptySet<Long>(), viewModel.uiState.value.selectedSubjectIds)
    }

    @Test
    fun enterSelectionMode_forcesSelectionMode() = runTest {
        val viewModel = createViewModel()
        viewModel.onEvent(SubjectsUiEvent.EnterSelectionMode)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(true, viewModel.uiState.value.isSelectionModeForced)
        assertEquals(true, viewModel.uiState.value.isInSelectionMode)
    }

    @Test
    fun toggleGroupSelection_updatesSelectedIds() = runTest {
        val viewModel = createViewModel()
        val ids = listOf(1L, 2L, 3L)

        // Select all
        viewModel.onEvent(SubjectsUiEvent.ToggleGroupSelection(ids))
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(setOf(1L, 2L, 3L), viewModel.uiState.value.selectedSubjectIds)

        // Toggle again (deselect all, since all are selected)
        viewModel.onEvent(SubjectsUiEvent.ToggleGroupSelection(ids))
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(emptySet<Long>(), viewModel.uiState.value.selectedSubjectIds)
    }

    @Test
    fun disableSelectedSubjects_updatesDaoAndClearsSelection() = runTest {
        val viewModel = createViewModel()
        viewModel.onEvent(SubjectsUiEvent.ToggleSubjectSelection(10L))
        viewModel.onEvent(SubjectsUiEvent.ToggleSubjectSelection(20L))
        viewModel.onEvent(SubjectsUiEvent.DisableSelectedSubjects)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(true, fakeDao.bulkUpdatedActiveStatus[listOf(10L, 20L)] == false)
        assertEquals(emptySet<Long>(), viewModel.uiState.value.selectedSubjectIds)
        assertEquals(false, viewModel.uiState.value.isSelectionModeForced)
    }

    @Test
    fun dayStartAndEndTime_observedFromSettings() = runTest {
        val viewModel = createViewModel()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(LocalTime.of(9, 0), viewModel.uiState.value.dayStartTime)
        assertEquals(LocalTime.of(20, 0), viewModel.uiState.value.dayEndTime)
    }

    @Test
    fun announcementOpensCalendarAfterLoadingAndDoesNotToggleItOff() = runTest {
        val subject = Subject(id = 1L, name = "Álgebra", code = "ALG", color = 1, isActive = true)
        fakeDao.subjectsFlow.value = listOf(SubjectWithSlots(subject, emptyList()))
        val viewModel = createViewModel()
        viewModel.onEvent(SubjectsUiEvent.OpenExamCalendar)
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(viewModel.uiState.value.isExamsMode)
        viewModel.onEvent(SubjectsUiEvent.SelectExamViewMode(ExamViewMode.LIST))
        viewModel.onEvent(SubjectsUiEvent.OpenExamCalendar)
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(viewModel.uiState.value.isExamsMode)
        assertEquals(ExamViewMode.CALENDAR, viewModel.uiState.value.examViewMode)
    }

    @Test
    fun announcementLeavesEmptyInstallOnSubjectSetup() = runTest {
        val viewModel = createViewModel()
        viewModel.onEvent(SubjectsUiEvent.OpenExamCalendar)
        testDispatcher.scheduler.advanceUntilIdle()
        assertFalse(viewModel.uiState.value.isExamsMode)
    }

    @Test
    fun toggleExamsMode_requiresSubjectsAndClearsSelection() = runTest {
        val viewModel = createViewModel()
        testDispatcher.scheduler.advanceUntilIdle()

        // No subjects yet -> Exams mode stays unavailable
        viewModel.onEvent(SubjectsUiEvent.ToggleExamsMode)
        testDispatcher.scheduler.advanceUntilIdle()
        assertFalse(viewModel.uiState.value.isExamsMode)

        // Once a subject exists, Exams mode toggles normally and clears selection
        val subject = Subject(id = 1L, name = "Sistemas Operativos", code = "SO", color = 1, isActive = true)
        fakeDao.subjectsFlow.value = listOf(SubjectWithSlots(subject, emptyList()))
        testDispatcher.scheduler.advanceUntilIdle()

        viewModel.onEvent(SubjectsUiEvent.EnterSelectionMode)
        viewModel.onEvent(SubjectsUiEvent.ToggleSubjectSelection(1L))
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(viewModel.uiState.value.isInSelectionMode)

        viewModel.onEvent(SubjectsUiEvent.ToggleExamsMode)
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(viewModel.uiState.value.isExamsMode)
        assertFalse(viewModel.uiState.value.isInSelectionMode)
        assertEquals(emptySet<Long>(), viewModel.uiState.value.selectedSubjectIds)

        // Deleting all subjects auto-exits Exams mode
        fakeDao.subjectsFlow.value = emptyList()
        testDispatcher.scheduler.advanceUntilIdle()
        assertFalse(viewModel.uiState.value.isExamsMode)
    }

    @Test
    fun examsFiltering_scopedBySemesterAndAutoResetsConvocatoriaFilter() = runTest {
        val s1Active =
            Subject(id = 1L, name = "Sistemas Operativos", code = "SO", color = 1, isActive = true, semester = 1)
        val s1Inactive = Subject(id = 2L, name = "Inactive", code = "IN", color = 2, isActive = false, semester = 1)
        val s2Active = Subject(id = 3L, name = "Redes", code = "RED", color = 3, isActive = true, semester = 2)
        val exams =
            listOf(
                Exam(
                    id = 10L,
                    subjectId = 1L,
                    convocatoria = "Ordinaria",
                    date = LocalDate.of(2026, 12, 17),
                    startTime = LocalTime.of(9, 0),
                    rooms = "Aula 1",
                ),
                Exam(
                    id = 11L,
                    subjectId = 1L,
                    convocatoria = "Parcial",
                    date = LocalDate.of(2026, 11, 10),
                    startTime = LocalTime.of(10, 0),
                    rooms = "Aula 2",
                ),
                Exam(
                    id = 12L,
                    subjectId = 2L,
                    convocatoria = "Ordinaria",
                    date = LocalDate.of(2026, 12, 18),
                    startTime = LocalTime.of(9, 0),
                    rooms = "Aula 3",
                ),
                Exam(
                    id = 13L,
                    subjectId = 3L,
                    convocatoria = "Ordinaria",
                    date = LocalDate.of(2027, 5, 20),
                    startTime = LocalTime.of(12, 0),
                    rooms = "Aula 4",
                ),
            )
        fakeDao =
            FakeScheduleDao(
                initialSubjects = listOf(s1Active, s1Inactive, s2Active).map { SubjectWithSlots(it, emptyList()) },
                initialExams = exams,
            )

        val viewModel = createViewModel()
        testDispatcher.scheduler.advanceUntilIdle()

        // Semester 1 shows only active subject's exams (excludes inactive subject #2) and defaults to Ordinaria
        assertEquals(listOf(11L, 10L), viewModel.uiState.value.exams.map { it.exam.id })
        assertEquals(listOf("Parcial", "Ordinaria"), viewModel.uiState.value.examConvocatorias)
        assertEquals("Ordinaria", viewModel.uiState.value.examConvocatoriaFilter)
        assertEquals(listOf(10L), viewModel.uiState.value.filteredExams.map { it.exam.id })

        viewModel.onEvent(SubjectsUiEvent.SelectExamConvocatoria("Parcial"))
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals("Parcial", viewModel.uiState.value.examConvocatoriaFilter)
        assertEquals("Parcial", fakeSettingsRepository.selectedExamConvocatoriaSubject.value)
        assertEquals(listOf(11L), viewModel.uiState.value.filteredExams.map { it.exam.id })

        // Switch to Semester 2 where "Parcial" does not exist -> falls back to default (Ordinaria) without losing saved
        // pref
        viewModel.onEvent(SubjectsUiEvent.SemesterChanged(2))
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(2, viewModel.uiState.value.selectedSemester)
        assertEquals("Ordinaria", viewModel.uiState.value.examConvocatoriaFilter)
        assertEquals(listOf(13L), viewModel.uiState.value.filteredExams.map { it.exam.id })

        // Switching back to Semester 1 restores the remembered "Parcial" selection
        viewModel.onEvent(SubjectsUiEvent.SemesterChanged(1))
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals("Parcial", viewModel.uiState.value.examConvocatoriaFilter)
        assertEquals(listOf(11L), viewModel.uiState.value.filteredExams.map { it.exam.id })
    }

    @Test
    fun examConvocatoriaSelection_persistsAllAndSpecificAcrossRecreatedViewModel() = runTest {
        val subject =
            Subject(id = 1L, name = "Sistemas Operativos", code = "SO", color = 1, isActive = true, semester = 1)
        val exams =
            listOf(
                Exam(
                    id = 10L,
                    subjectId = 1L,
                    convocatoria = "Ordinaria",
                    date = LocalDate.of(2026, 12, 17),
                    startTime = LocalTime.of(9, 0),
                    rooms = "Aula 1",
                ),
                Exam(
                    id = 11L,
                    subjectId = 1L,
                    convocatoria = "Extraordinaria",
                    date = LocalDate.of(2027, 6, 10),
                    startTime = LocalTime.of(9, 0),
                    rooms = "Aula 2",
                ),
            )
        fakeDao =
            FakeScheduleDao(
                initialSubjects = listOf(SubjectWithSlots(subject, emptyList())),
                initialExams = exams,
            )

        val firstVm = createViewModel()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals("Ordinaria", firstVm.uiState.value.examConvocatoriaFilter)

        // Explicitly selecting All persists the sentinel so a recreated ViewModel stays on All
        firstVm.onEvent(SubjectsUiEvent.SelectExamConvocatoria(null))
        testDispatcher.scheduler.advanceUntilIdle()
        assertNull(firstVm.uiState.value.examConvocatoriaFilter)
        assertEquals(EXAM_CONVOCATORIA_ALL, fakeSettingsRepository.selectedExamConvocatoriaSubject.value)

        val secondVm = createViewModel()
        testDispatcher.scheduler.advanceUntilIdle()
        assertNull(secondVm.uiState.value.examConvocatoriaFilter)
        assertEquals(listOf(10L, 11L), secondVm.uiState.value.filteredExams.map { it.exam.id })

        // Selecting Extraordinaria persists across recreation as well
        secondVm.onEvent(SubjectsUiEvent.SelectExamConvocatoria("Extraordinaria"))
        testDispatcher.scheduler.advanceUntilIdle()
        val thirdVm = createViewModel()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals("Extraordinaria", thirdVm.uiState.value.examConvocatoriaFilter)
        assertEquals(listOf(11L), thirdVm.uiState.value.filteredExams.map { it.exam.id })
    }

    @Test
    fun manualAndRemoteExamActions_updateDaoAndVisibleState() = runTest {
        val subject =
            Subject(id = 1L, name = "Sistemas Operativos", code = "SO", color = 1, isActive = true, semester = 1)
        val remoteExam =
            Exam(
                id = 50L,
                subjectId = 1L,
                convocatoria = "Ordinaria",
                date = LocalDate.of(2026, 12, 20),
                startTime = LocalTime.of(9, 0),
                rooms = "Charles Babbage",
                isFromRemote = true,
                remoteKey = "ord-1c:SO",
            )
        fakeDao =
            FakeScheduleDao(
                initialSubjects = listOf(SubjectWithSlots(subject, emptyList())),
                initialExams = listOf(remoteExam),
            )

        val viewModel = createViewModel()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(1, viewModel.uiState.value.exams.size)

        // Create manual exam
        viewModel.onEvent(
            SubjectsUiEvent.SaveManualExam(
                ExamDraft(
                    subjectId = 1L,
                    convocatoria = "Parcial",
                    date = LocalDate.of(2026, 11, 5),
                    startTime = LocalTime.of(11, 0),
                    rooms = "Lab 1, Lab 2",
                    notes = "Topics 1-3",
                )
            )
        )
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(2, viewModel.uiState.value.exams.size)
        val manual = viewModel.uiState.value.exams.first { !it.exam.isFromRemote }.exam

        // Edit manual exam
        viewModel.onEvent(
            SubjectsUiEvent.SaveManualExam(manual.toDraft().copy(convocatoria = "Parcial 1", rooms = "Lab 3"))
        )
        testDispatcher.scheduler.advanceUntilIdle()
        val edited = fakeDao.observeExamsForSubject(1L).first().first { it.id == manual.id }
        assertEquals("Parcial 1", edited.convocatoria)
        assertEquals("Lab 3", edited.rooms)

        // Hide remote exam
        viewModel.onEvent(SubjectsUiEvent.HideRemoteExam(50L))
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf(manual.id), viewModel.uiState.value.exams.map { it.exam.id })
        assertTrue(fakeDao.observeExamsForSubject(1L).first().first { it.id == 50L }.isHidden)

        // Delete manual exam
        viewModel.onEvent(SubjectsUiEvent.DeleteManualExam(manual.id))
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(emptyList<Long>(), viewModel.uiState.value.exams.map { it.exam.id })
    }

    @Test
    fun facultyLinkedAndExamFeedFlags_observedFromSettings() = runTest {
        val viewModel = createViewModel()
        testDispatcher.scheduler.advanceUntilIdle()

        assertFalse(viewModel.uiState.value.isFacultyLinked)
        assertFalse(viewModel.uiState.value.hasExamFeed)

        fakeSettingsRepository.selectedFacultyIdSubject.value = "esi"
        fakeSettingsRepository.lastKnownExamsHashSubject.value = "abc123"
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue(viewModel.uiState.value.isFacultyLinked)
        assertTrue(viewModel.uiState.value.hasExamFeed)
    }

    @Test
    fun examViewMode_defaultsToCalendarAndUpdatesOnSelectEvent() = runTest {
        val viewModel = createViewModel()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(ExamViewMode.CALENDAR, viewModel.uiState.value.examViewMode)

        viewModel.onEvent(SubjectsUiEvent.SelectExamViewMode(ExamViewMode.LIST))
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(ExamViewMode.LIST, viewModel.uiState.value.examViewMode)

        viewModel.onEvent(SubjectsUiEvent.SelectExamViewMode(ExamViewMode.CALENDAR))
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(ExamViewMode.CALENDAR, viewModel.uiState.value.examViewMode)
    }

    @Test
    fun startupEmitsSingleConsolidatedReadyStateAndUsesSemesterScopedQueries() = runTest {
        val sem1Subject =
            Subject(id = 1L, name = "Sistemas Operativos", code = "SO", color = 1, isActive = true, semester = 1)
        val sem2Subject = Subject(id = 2L, name = "Redes", code = "RED", color = 2, isActive = true, semester = 2)
        fakeDao =
            FakeScheduleDao(
                initialSubjects =
                    listOf(
                        SubjectWithSlots(sem1Subject, emptyList()),
                        SubjectWithSlots(sem2Subject, emptyList()),
                    )
            )

        val viewModel = SubjectsViewModel(fakeDao, fakeSettingsRepository, null)
        val observedStates = mutableListOf<SubjectsUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect { observedStates.add(it) }
        }

        testDispatcher.scheduler.advanceUntilIdle()

        val readyStates = observedStates.filterNot { it.isLoading }
        assertEquals(1, readyStates.size)
        assertEquals(0, fakeDao.getAllSubjectsWithSlotsCalls)
        assertEquals(listOf(1), fakeDao.allSubjectsBySemesterCalls)
        assertEquals(1, fakeDao.observeSubjectSemestersCalls)

        val state = viewModel.uiState.value
        assertEquals(listOf(sem1Subject), state.subjects.map { it.subject })
        assertTrue(state.hasAnySubjects)
        assertTrue(state.hasMultipleSubjects)
    }

    @Test
    fun semesterSwitchQueriesTargetSemesterDropsMismatchedIntermediateStatesAndClearsSelection() = runTest {
        val sem1Subject =
            Subject(id = 1L, name = "Sistemas Operativos", code = "SO", color = 1, isActive = true, semester = 1)
        val sem2Subject = Subject(id = 2L, name = "Redes", code = "RED", color = 2, isActive = true, semester = 2)
        val sem1Exam =
            Exam(
                id = 10L,
                subjectId = 1L,
                convocatoria = "Ordinaria",
                date = LocalDate.of(2026, 12, 17),
                startTime = LocalTime.of(9, 0),
                rooms = "Aula 1",
            )
        val sem2Exam =
            Exam(
                id = 20L,
                subjectId = 2L,
                convocatoria = "Ordinaria",
                date = LocalDate.of(2027, 5, 20),
                startTime = LocalTime.of(12, 0),
                rooms = "Aula 2",
            )
        val delegateDao =
            FakeScheduleDao(
                initialSubjects =
                    listOf(
                        SubjectWithSlots(sem1Subject, emptyList()),
                        SubjectWithSlots(sem2Subject, emptyList()),
                    ),
                initialExams = listOf(sem1Exam, sem2Exam),
            )
        val releaseSem2Subjects = CompletableDeferred<Unit>()
        val releaseSem2Exams = CompletableDeferred<Unit>()
        val delayedDao =
            object : ScheduleDao by delegateDao {
                override fun getAllSubjectsWithSlotsBySemester(semester: Int): Flow<List<SubjectWithSlots>> {
                    val base = delegateDao.getAllSubjectsWithSlotsBySemester(semester)
                    return if (semester == 2) base.onStart { releaseSem2Subjects.await() } else base
                }

                override fun observeVisibleExamsBySemester(semester: Int) =
                    delegateDao.observeVisibleExamsBySemester(semester).let { base ->
                        if (semester == 2) base.onStart { releaseSem2Exams.await() } else base
                    }
            }

        val viewModel = SubjectsViewModel(delayedDao, fakeSettingsRepository, null)
        val observedStates = mutableListOf<SubjectsUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect { observedStates.add(it) }
        }

        testDispatcher.scheduler.advanceUntilIdle()
        viewModel.onEvent(SubjectsUiEvent.ToggleSubjectSelection(1L))
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(setOf(1L), viewModel.uiState.value.selectedSubjectIds)

        viewModel.onEvent(SubjectsUiEvent.SemesterChanged(2))
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(emptySet<Long>(), viewModel.uiState.value.selectedSubjectIds)

        // Release subjects first while exams for semester 2 are still pending: no mismatched state may be emitted.
        releaseSem2Subjects.complete(Unit)
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(
            observedStates
                .filterNot { it.isLoading }
                .all { state ->
                    state.subjects.all { it.subject.semester == state.selectedSemester } &&
                        state.exams.all { exam ->
                            (state.selectedSemester == 1 && exam.exam.subjectId == 1L) ||
                                (state.selectedSemester == 2 && exam.exam.subjectId == 2L)
                        }
                }
        )

        releaseSem2Exams.complete(Unit)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(2, viewModel.uiState.value.selectedSemester)
        assertEquals(listOf(sem2Subject), viewModel.uiState.value.subjects.map { it.subject })
        assertEquals(listOf(20L), viewModel.uiState.value.exams.map { it.exam.id })
        assertEquals(0, delegateDao.getAllSubjectsWithSlotsCalls)
        assertEquals(listOf(1, 2), delegateDao.allSubjectsBySemesterCalls)
    }

    @Test
    fun unrelatedUiTogglesPreserveFilteredSubjectsAndExamsListReferences() = runTest {
        val s1 = Subject(id = 1L, name = "Sistemas Operativos", code = "SO", color = 1, isActive = true, semester = 1)
        val s2 = Subject(id = 2L, name = "Bases de Datos", code = "BD", color = 2, isActive = false, semester = 1)
        val exams =
            listOf(
                Exam(
                    id = 10L,
                    subjectId = 1L,
                    convocatoria = "Ordinaria",
                    date = LocalDate.of(2026, 12, 17),
                    startTime = LocalTime.of(9, 0),
                    rooms = "Aula 1",
                ),
                Exam(
                    id = 11L,
                    subjectId = 1L,
                    convocatoria = "Parcial",
                    date = LocalDate.of(2026, 11, 10),
                    startTime = LocalTime.of(10, 0),
                    rooms = "Aula 2",
                ),
            )
        fakeDao =
            FakeScheduleDao(
                initialSubjects = listOf(SubjectWithSlots(s1, emptyList()), SubjectWithSlots(s2, emptyList())),
                initialExams = exams,
            )

        val viewModel = createViewModel()
        testDispatcher.scheduler.advanceUntilIdle()

        val initialState = viewModel.uiState.value
        val initialFilteredSubjects = initialState.filteredSubjects
        val initialActiveSubjects = initialState.activeSubjectsInSelectedSemester
        val initialConvocatorias = initialState.examConvocatorias
        val initialFilteredExams = initialState.filteredExams

        val unrelatedEvents =
            listOf(
                SubjectsUiEvent.ToggleTools,
                SubjectsUiEvent.ToggleSemesterSwitcher,
                SubjectsUiEvent.CloseSemesterSwitcher,
                SubjectsUiEvent.EnterSelectionMode,
                SubjectsUiEvent.ToggleSubjectSelection(1L),
                SubjectsUiEvent.ClearSelection,
                SubjectsUiEvent.ToggleExamsMode,
                SubjectsUiEvent.SelectExamViewMode(ExamViewMode.LIST),
                SubjectsUiEvent.SelectExamViewMode(ExamViewMode.CALENDAR),
                SubjectsUiEvent.ToggleExamsMode,
                SubjectsUiEvent.ToggleTools,
            )

        for (event in unrelatedEvents) {
            viewModel.onEvent(event)
            testDispatcher.scheduler.advanceUntilIdle()
            val state = viewModel.uiState.value
            assertSame(initialFilteredSubjects, state.filteredSubjects)
            assertSame(initialActiveSubjects, state.activeSubjectsInSelectedSemester)
            assertSame(initialConvocatorias, state.examConvocatorias)
            assertSame(initialFilteredExams, state.filteredExams)
        }

        fakeSettingsRepository.highContrastSubject.value = true
        testDispatcher.scheduler.advanceUntilIdle()
        assertSame(initialFilteredSubjects, viewModel.uiState.value.filteredSubjects)
        assertSame(initialFilteredExams, viewModel.uiState.value.filteredExams)

        assertEquals(0, fakeDao.getAllSubjectsWithSlotsCalls)
        assertEquals(listOf(1), fakeDao.allSubjectsBySemesterCalls)
    }

    @Test
    fun globalPresenceReflectsOtherSemestersAndToggleSelectedActiveGuardsLoadedSubjects() = runTest {
        val sem2First = Subject(id = 21L, name = "Redes", code = "RED", color = 1, isActive = true, semester = 2)
        val sem2Second =
            Subject(id = 22L, name = "Compiladores", code = "CMP", color = 2, isActive = false, semester = 2)
        fakeDao =
            FakeScheduleDao(
                initialSubjects =
                    listOf(
                        SubjectWithSlots(sem2First, emptyList()),
                        SubjectWithSlots(sem2Second, emptyList()),
                    )
            )

        val viewModel = createViewModel()
        testDispatcher.scheduler.advanceUntilIdle()

        // Semester 1 is empty, but global presence reflects subjects in semester 2
        assertTrue(viewModel.uiState.value.subjects.isEmpty())
        assertTrue(viewModel.uiState.value.hasAnySubjects)
        assertFalse(viewModel.uiState.value.hasMultipleSubjects)

        // ToggleSelectedSubjectsActive ignores stale IDs not present in loaded semester subjects
        viewModel.onEvent(SubjectsUiEvent.ToggleSubjectSelection(999L))
        viewModel.onEvent(SubjectsUiEvent.ToggleSelectedSubjectsActive)
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(fakeDao.bulkUpdatedActiveStatus.isEmpty())
        assertEquals(emptySet<Long>(), viewModel.uiState.value.selectedSubjectIds)

        // Switching to semester 2 and toggling active operates on loaded subjects
        viewModel.onEvent(SubjectsUiEvent.SemesterChanged(2))
        testDispatcher.scheduler.advanceUntilIdle()
        viewModel.onEvent(SubjectsUiEvent.ToggleSubjectSelection(21L))
        viewModel.onEvent(SubjectsUiEvent.ToggleSubjectSelection(22L))
        viewModel.onEvent(SubjectsUiEvent.ToggleSelectedSubjectsActive)
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(true, fakeDao.bulkUpdatedActiveStatus[listOf(21L, 22L)])
    }
}

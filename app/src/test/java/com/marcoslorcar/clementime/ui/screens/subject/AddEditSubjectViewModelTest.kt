package com.marcoslorcar.clementime.ui.screens.subject

import androidx.lifecycle.SavedStateHandle
import com.marcoslorcar.clementime.data.ClassSlot
import com.marcoslorcar.clementime.data.EntryType
import com.marcoslorcar.clementime.data.Exam
import com.marcoslorcar.clementime.data.Subject
import com.marcoslorcar.clementime.data.SubjectWithSlots
import com.marcoslorcar.clementime.testing.FakeScheduleDao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

@OptIn(ExperimentalCoroutinesApi::class)
class AddEditSubjectViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var fakeDao: FakeScheduleDao
    private lateinit var fakeSettingsRepository: com.marcoslorcar.clementime.data.SettingsRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        fakeDao = FakeScheduleDao()
        fakeSettingsRepository = com.marcoslorcar.clementime.data.SettingsRepository(context = null)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun addSlot_initializesUnsetTimesAndAutofillsDetails() {
        val savedStateHandle = SavedStateHandle()
        val viewModel = AddEditSubjectViewModel(savedStateHandle, fakeDao, fakeSettingsRepository)

        viewModel.addSlot()
        val slot1 = viewModel.uiState.value.slots.first()
        assertNull(slot1.startTime)
        assertNull(slot1.endTime)
    }

    @Test
    fun addSlot_autofillsFromPreviousSlot() {
        val savedStateHandle = SavedStateHandle()
        val viewModel = AddEditSubjectViewModel(savedStateHandle, fakeDao, fakeSettingsRepository)

        viewModel.addSlot()
        val slot1 = viewModel.uiState.value.slots.first()
        viewModel.updateSlot(
            0,
            slot1.copy(
                professor = "Dr. Turing",
                classroom = "Room A",
                entryType = EntryType.LAB,
                labGroupName = "Lab-1"
            )
        )

        viewModel.addSlot()
        val slots = viewModel.uiState.value.slots
        assertEquals(2, slots.size)
        assertEquals("Dr. Turing", slots[1].professor)
        assertEquals("Room A", slots[1].classroom)
        assertEquals("Lab-1", slots[1].labGroupName)
        assertEquals(EntryType.LAB, slots[1].entryType)
        assertNull(slots[1].startTime)
        assertNull(slots[1].endTime)
    }

    @Test
    fun duplicateSlot_clonesExactDetails() {
        val savedStateHandle = SavedStateHandle()
        val viewModel = AddEditSubjectViewModel(savedStateHandle, fakeDao, fakeSettingsRepository)

        viewModel.addSlot()
        val slot1 = viewModel.uiState.value.slots.first().copy(
            professor = "Prof. Hopper",
            classroom = "B202"
        )
        viewModel.updateSlot(0, slot1)

        viewModel.duplicateSlot(0)

        val slots = viewModel.uiState.value.slots
        assertEquals(2, slots.size)
        assertEquals("Prof. Hopper", slots[1].professor)
        assertEquals("B202", slots[1].classroom)
    }

    @Test
    fun saveSubject_persistsIgnoredStatus() {
        val savedStateHandle = SavedStateHandle()
        val viewModel = AddEditSubjectViewModel(savedStateHandle, fakeDao, fakeSettingsRepository)
        
        viewModel.updateCode("TEST")
        viewModel.updateName("Test Subject")
        viewModel.addSlot()
        
        val slot = viewModel.uiState.value.slots.first().copy(
            startTime = LocalTime.of(9, 0),
            endTime = LocalTime.of(10, 0),
            isIgnored = true
        )
        viewModel.updateSlot(0, slot)
        
        viewModel.saveSubject()
        testDispatcher.scheduler.advanceUntilIdle()
        
        assertEquals(true, fakeDao.slots.first().isIgnored)
    }

    @Test
    fun updateActive_inViewMode_autoSaves() {
        val subject = Subject(id = 1L, code = "TEST", name = "Test Subject", color = 0, isActive = true)
        fakeDao.subjects.add(subject)

        val savedStateHandle = SavedStateHandle(mapOf("subjectId" to 1L))
        val viewModel = AddEditSubjectViewModel(savedStateHandle, fakeDao, fakeSettingsRepository)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(false, viewModel.uiState.value.isEditMode)

        viewModel.updateActive(false)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(false, fakeDao.subjects.first().isActive)
        assertEquals(false, viewModel.uiState.value.isSaved)
    }

    @Test
    fun saveSubjectWithoutExit_savesSubjectWithoutSettingIsSaved() {
        val subject = Subject(id = 1L, code = "TEST", name = "Test Subject", color = 0, isActive = true)
        fakeDao.subjects.add(subject)

        val savedStateHandle = SavedStateHandle(mapOf("subjectId" to 1L))
        val viewModel = AddEditSubjectViewModel(savedStateHandle, fakeDao, fakeSettingsRepository)
        testDispatcher.scheduler.advanceUntilIdle()

        viewModel.updateNotesText("New note from sheet")
        viewModel.saveSubjectWithoutExit()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals("New note from sheet", fakeDao.subjects.first().notes)
        assertEquals(false, viewModel.uiState.value.isSaved)
    }

    @Test
    fun addAttachedFile_addsFileToUiState() {
        val savedStateHandle = SavedStateHandle()
        val viewModel = AddEditSubjectViewModel(savedStateHandle, fakeDao, fakeSettingsRepository)

        viewModel.addAttachedFile(
            name = "notes.pdf",
            fileType = "PDF",
            uriString = "/path/to/notes.pdf",
            fileSizeBytes = 1024L
        )

        val files = viewModel.uiState.value.attachedFiles
        assertEquals(1, files.size)
        assertEquals("notes.pdf", files.first().name)
        assertEquals("PDF", files.first().fileType)
        assertEquals(1024L, files.first().fileSizeBytes)
    }

    @Test
    fun removeAttachedFile_removesFileFromUiState() {
        val savedStateHandle = SavedStateHandle()
        val viewModel = AddEditSubjectViewModel(savedStateHandle, fakeDao, fakeSettingsRepository)

        viewModel.addAttachedFile("notes.pdf", "PDF", "/path/to/notes.pdf")
        val fileId = viewModel.uiState.value.attachedFiles.first().id

        viewModel.removeAttachedFile(fileId)
        assertEquals(0, viewModel.uiState.value.attachedFiles.size)
    }

    @Test
    fun renameAttachedFile_updatesFileNameInUiState() {
        val savedStateHandle = SavedStateHandle()
        val viewModel = AddEditSubjectViewModel(savedStateHandle, fakeDao, fakeSettingsRepository)

        viewModel.addAttachedFile("old_name.pdf", "PDF", "/path/to/old_name.pdf")
        val fileId = viewModel.uiState.value.attachedFiles.first().id

        viewModel.renameAttachedFile(fileId, "new_renamed.pdf")
        assertEquals("new_renamed.pdf", viewModel.uiState.value.attachedFiles.first().name)
    }

    @Test
    fun dismissDeleteOriginalPrompt_clearsPromptState() {
        val savedStateHandle = SavedStateHandle()
        val viewModel = AddEditSubjectViewModel(savedStateHandle, fakeDao, fakeSettingsRepository)

        viewModel.dismissDeleteOriginalPrompt()
        assertNull(viewModel.uiState.value.deleteOriginalPrompt)
    }

    @Test
    fun confirmDeleteOriginal_whenPromptNull_doesNothing() {
        val savedStateHandle = SavedStateHandle()
        val viewModel = AddEditSubjectViewModel(savedStateHandle, fakeDao, fakeSettingsRepository)

        viewModel.confirmDeleteOriginal()
        assertNull(viewModel.uiState.value.deleteOriginalPrompt)
    }

    @Test
    fun existingSubject_observesAndManagesManualAndRemoteExams() {
        val subject = Subject(id = 7L, code = "SO", name = "Sistemas Operativos", color = 1, isActive = true)
        val remoteExam = Exam(
            id = 100L,
            subjectId = 7L,
            convocatoria = "Ordinaria",
            date = LocalDate.of(2026, 12, 17),
            startTime = LocalTime.of(9, 0),
            rooms = "Charles Babbage",
            isFromRemote = true,
            remoteKey = "ord-1c:SO",
            isHidden = false
        )
        fakeDao = FakeScheduleDao(
            initialSubjects = listOf(SubjectWithSlots(subject, emptyList())),
            initialExams = listOf(remoteExam)
        )

        val viewModel = AddEditSubjectViewModel(
            SavedStateHandle(mapOf("subjectId" to 7L)),
            fakeDao,
            fakeSettingsRepository
        )
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(listOf(100L), viewModel.uiState.value.exams.map { it.id })

        // Save manual exam (bound automatically to subject 7 even if draft has another subjectId)
        viewModel.saveManualExam(
            ExamDraft(
                subjectId = 999L,
                convocatoria = "Parcial",
                date = LocalDate.of(2026, 11, 2),
                startTime = LocalTime.of(12, 0),
                rooms = "Aula 2.1",
                notes = "Unit 1"
            )
        )
        testDispatcher.scheduler.advanceUntilIdle()

        val manual = viewModel.uiState.value.exams.first { !it.isFromRemote }
        assertEquals(7L, manual.subjectId)
        assertEquals("Parcial", manual.convocatoria)

        // Edit manual exam
        viewModel.saveManualExam(manual.toDraft().copy(convocatoria = "Parcial 1", notes = "Units 1-2"))
        testDispatcher.scheduler.advanceUntilIdle()
        val edited = viewModel.uiState.value.exams.first { it.id == manual.id }
        assertEquals("Parcial 1", edited.convocatoria)
        assertEquals("Units 1-2", edited.notes)

        // Hide and restore remote exam
        viewModel.setRemoteExamHidden(100L, true)
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(viewModel.uiState.value.exams.first { it.id == 100L }.isHidden)

        viewModel.setRemoteExamHidden(100L, false)
        testDispatcher.scheduler.advanceUntilIdle()
        assertFalse(viewModel.uiState.value.exams.first { it.id == 100L }.isHidden)

        // Delete manual exam
        viewModel.deleteManualExam(manual.id)
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf(100L), viewModel.uiState.value.exams.map { it.id })
    }

    @Test
    fun newSubject_ignoresSaveManualExam() {
        val viewModel = AddEditSubjectViewModel(SavedStateHandle(), fakeDao, fakeSettingsRepository)
        viewModel.saveManualExam(
            ExamDraft(
                subjectId = 1L,
                convocatoria = "Parcial",
                date = LocalDate.of(2026, 11, 2)
            )
        )
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(viewModel.uiState.value.exams.isEmpty())
    }

    @Test
    fun dayStartAndEndTime_observedFromSettings() = runTest {
        val settings = FakeSettingsRepository()
        val viewModel = AddEditSubjectViewModel(SavedStateHandle(), fakeDao, settings)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(LocalTime.of(9, 0), viewModel.uiState.value.dayStartTime)
        assertEquals(LocalTime.of(20, 0), viewModel.uiState.value.dayEndTime)

        settings.startHourFlow.value = 8
        settings.startMinuteFlow.value = 15
        settings.endHourFlow.value = 21
        settings.endMinuteFlow.value = 45
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(LocalTime.of(8, 15), viewModel.uiState.value.dayStartTime)
        assertEquals(LocalTime.of(21, 45), viewModel.uiState.value.dayEndTime)
    }

    @Test
    fun loadSubject_existingSubject_populatesUiStateAndHighlightSlot() {
        val subject = Subject(
            id = 42L,
            code = "ALG",
            name = "Algorithms",
            color = Subject.PRESET_COLORS[1],
            semester = 2,
            isActive = false,
            defaultDurationMinutes = 120,
            notes = "Bring textbook",
            selectedLabGroup = "Lab-A"
        )
        val slot = ClassSlot(
            id = 99L,
            subjectId = 42L,
            dayOfWeek = DayOfWeek.WEDNESDAY,
            startTime = LocalTime.of(10, 0),
            endTime = LocalTime.of(12, 0),
            classroom = "A101",
            labGroupName = "Lab-A",
            entryType = EntryType.LAB,
            professor = "Dr. Knuth"
        )
        fakeDao = FakeScheduleDao(initialSubjects = listOf(SubjectWithSlots(subject, listOf(slot))))

        val viewModel = AddEditSubjectViewModel(
            SavedStateHandle(mapOf("subjectId" to 42L, "highlightSlotId" to 99L)),
            fakeDao,
            fakeSettingsRepository
        )
        testDispatcher.scheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(42L, state.subjectId)
        assertEquals(99L, state.highlightSlotId)
        assertFalse(state.isEditMode)
        assertFalse(state.isNewSubject)
        assertTrue(state.canSave)
        assertEquals("ALG", state.code)
        assertEquals("Algorithms", state.name)
        assertEquals(Subject.PRESET_COLORS[1], state.color)
        assertEquals(2, state.semester)
        assertFalse(state.isActive)
        assertEquals(120, state.defaultDurationMinutes)
        assertEquals("Bring textbook", state.notesText)
        assertEquals("Lab-A", state.selectedLabGroup)
        assertEquals(1, state.slots.size)
        assertEquals(99L, state.slots.first().id)
        assertEquals("Dr. Knuth", state.slots.first().professor)
    }

    @Test
    fun loadSubject_missingSubjectId_retainsIdsAndLeavesDefaults() {
        val viewModel = AddEditSubjectViewModel(
            SavedStateHandle(mapOf("subjectId" to 404L, "highlightSlotId" to 55L)),
            fakeDao,
            fakeSettingsRepository
        )
        testDispatcher.scheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(404L, state.subjectId)
        assertEquals(55L, state.highlightSlotId)
        assertFalse(state.isEditMode)
        assertFalse(state.isNewSubject)
        assertFalse(state.canSave)
        assertEquals("", state.code)
        assertEquals("", state.name)
        assertTrue(state.slots.isEmpty())
    }
}

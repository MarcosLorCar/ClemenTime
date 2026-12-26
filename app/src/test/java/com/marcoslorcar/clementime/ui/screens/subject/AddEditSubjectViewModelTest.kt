package com.marcoslorcar.clementime.ui.screens.subject

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.lifecycle.SavedStateHandle
import com.marcoslorcar.clementime.data.AttachedFileItem
import com.marcoslorcar.clementime.data.ClassSlot
import com.marcoslorcar.clementime.data.EntryType
import com.marcoslorcar.clementime.data.Exam
import com.marcoslorcar.clementime.data.SettingsRepository
import com.marcoslorcar.clementime.data.Subject
import com.marcoslorcar.clementime.data.SubjectWithSlots
import com.marcoslorcar.clementime.testing.FakeScheduleDao
import com.marcoslorcar.clementime.testing.InMemoryPreferences
import com.marcoslorcar.clementime.testing.inMemorySettingsRepository
import com.marcoslorcar.clementime.utils.AttachmentInspector
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AddEditSubjectViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var fakeDao: FakeScheduleDao
    private lateinit var fakeSettingsRepository: SettingsRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        fakeDao = FakeScheduleDao()
        fakeSettingsRepository = inMemorySettingsRepository()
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
                labGroupName = "Lab-1",
            ),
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
        val slot1 =
            viewModel.uiState.value.slots
                .first()
                .copy(
                    professor = "Prof. Hopper",
                    classroom = "B202",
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

        val slot =
            viewModel.uiState.value.slots
                .first()
                .copy(
                    startTime = LocalTime.of(9, 0),
                    endTime = LocalTime.of(10, 0),
                    isIgnored = true,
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
    fun addAttachedFile_addsFileToUiState() {
        val savedStateHandle = SavedStateHandle()
        val viewModel = AddEditSubjectViewModel(savedStateHandle, fakeDao, fakeSettingsRepository)

        viewModel.addAttachedFile(
            name = "notes.pdf",
            fileType = "PDF",
            uriString = "/path/to/notes.pdf",
            fileSizeBytes = 1024L,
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
        val remoteExam =
            Exam(
                id = 100L,
                subjectId = 7L,
                convocatoria = "Ordinaria",
                date = LocalDate.of(2026, 12, 17),
                startTime = LocalTime.of(9, 0),
                rooms = "Charles Babbage",
                isFromRemote = true,
                remoteKey = "ord-1c:SO",
                isHidden = false,
            )
        fakeDao =
            FakeScheduleDao(
                initialSubjects = listOf(SubjectWithSlots(subject, emptyList())),
                initialExams = listOf(remoteExam),
            )

        val viewModel =
            AddEditSubjectViewModel(
                SavedStateHandle(mapOf("subjectId" to 7L)),
                fakeDao,
                fakeSettingsRepository,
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
                notes = "Unit 1",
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
                date = LocalDate.of(2026, 11, 2),
            )
        )
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(viewModel.uiState.value.exams.isEmpty())
    }

    @Test
    fun dayStartAndEndTime_observedFromSettings() = runTest {
        val settings = inMemorySettingsRepository {
            setDayStartTime(9, 0)
            setDayEndTime(20, 0)
        }
        val viewModel = AddEditSubjectViewModel(SavedStateHandle(), fakeDao, settings)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(LocalTime.of(9, 0), viewModel.uiState.value.dayStartTime)
        assertEquals(LocalTime.of(20, 0), viewModel.uiState.value.dayEndTime)

        settings.setDayStartTime(8, 15)
        settings.setDayEndTime(21, 45)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(LocalTime.of(8, 15), viewModel.uiState.value.dayStartTime)
        assertEquals(LocalTime.of(21, 45), viewModel.uiState.value.dayEndTime)
    }

    @Test
    fun selectLabGroup_inViewMode_updatesOnlySelectedLabGroupAndRefreshesHoursAndWidget() = runTest {
        val subject =
            Subject(
                id = 1L,
                code = "SO",
                name = "Sistemas Operativos",
                color = 1,
                isActive = true,
                selectedLabGroup = "L2",
            )
        val slots =
            listOf(
                ClassSlot(
                    id = 10L,
                    subjectId = 1L,
                    dayOfWeek = DayOfWeek.MONDAY,
                    startTime = LocalTime.of(9, 0),
                    endTime = LocalTime.of(11, 0),
                    entryType = EntryType.THEORY,
                ),
                ClassSlot(
                    id = 11L,
                    subjectId = 1L,
                    dayOfWeek = DayOfWeek.TUESDAY,
                    startTime = LocalTime.of(11, 0),
                    endTime = LocalTime.of(13, 0),
                    entryType = EntryType.LAB,
                    labGroupName = "L1",
                ),
                ClassSlot(
                    id = 12L,
                    subjectId = 1L,
                    dayOfWeek = DayOfWeek.WEDNESDAY,
                    startTime = LocalTime.of(16, 0),
                    endTime = LocalTime.of(18, 0),
                    entryType = EntryType.LAB,
                    labGroupName = "L2",
                ),
            )
        fakeDao = FakeScheduleDao(listOf(SubjectWithSlots(subject, slots)))
        val settings = inMemorySettingsRepository {
            setDayStartTime(8, 30)
            setDayEndTime(21, 30)
        }
        var widgetUpdateCalls = 0

        val viewModel =
            AddEditSubjectViewModel(
                    SavedStateHandle(mapOf("subjectId" to 1L)),
                    fakeDao,
                    settings,
                )
                .apply { widgetUpdater = { widgetUpdateCalls++ } }
        testDispatcher.scheduler.advanceUntilIdle()

        viewModel.selectLabGroup("L1")
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals("L1", fakeDao.subjects.first().selectedLabGroup)
        assertEquals(1, fakeDao.updateSelectedLabGroupCallCount)
        assertEquals(0, fakeDao.upsertSubjectWithSlotsCallCount)
        assertEquals(0, fakeDao.deleteSlotsForSubjectCallCount)
        assertEquals(0, fakeDao.insertSlotsCallCount)
        assertEquals(0, fakeDao.getAllSubjectsWithSlotsCalls)
        assertEquals(0, fakeDao.getAllActiveSubjectsWithSlotsCallCount)
        assertEquals(1, fakeDao.getActiveVisibleSlotTimeBoundsCalls)
        assertEquals(1, widgetUpdateCalls)
        assertEquals(13, settings.dayEndHourFlow.first())
        assertEquals(0, settings.dayEndMinuteFlow.first())
    }

    @Test
    fun updateActive_inViewMode_updatesOnlyActiveStatusAndRefreshesHoursAndWidget() = runTest {
        val subject1 = Subject(id = 1L, code = "SO", name = "Sistemas", color = 1, isActive = true)
        val subject2 = Subject(id = 2L, code = "BD", name = "Bases", color = 2, isActive = true)
        val slot1 =
            ClassSlot(
                id = 10L,
                subjectId = 1L,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(17, 0),
                endTime = LocalTime.of(19, 0),
                entryType = EntryType.THEORY,
            )
        val slot2 =
            ClassSlot(
                id = 20L,
                subjectId = 2L,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(10, 0),
                endTime = LocalTime.of(14, 0),
                entryType = EntryType.THEORY,
            )
        fakeDao =
            FakeScheduleDao(
                listOf(
                    SubjectWithSlots(subject1, listOf(slot1)),
                    SubjectWithSlots(subject2, listOf(slot2)),
                )
            )
        val settings = inMemorySettingsRepository {
            setDayStartTime(8, 30)
            setDayEndTime(21, 30)
        }
        var widgetUpdateCalls = 0

        val viewModel =
            AddEditSubjectViewModel(
                    SavedStateHandle(mapOf("subjectId" to 1L)),
                    fakeDao,
                    settings,
                )
                .apply { widgetUpdater = { widgetUpdateCalls++ } }
        testDispatcher.scheduler.advanceUntilIdle()

        viewModel.updateActive(false)
        testDispatcher.scheduler.advanceUntilIdle()

        assertFalse(fakeDao.subjects.first { it.id == 1L }.isActive)
        assertEquals(1, fakeDao.updateSubjectActiveStatusCallCount)
        assertEquals(0, fakeDao.upsertSubjectWithSlotsCallCount)
        assertEquals(0, fakeDao.deleteSlotsForSubjectCallCount)
        assertEquals(0, fakeDao.insertSlotsCallCount)
        assertEquals(0, fakeDao.getAllSubjectsWithSlotsCalls)
        assertEquals(0, fakeDao.getAllActiveSubjectsWithSlotsCallCount)
        assertEquals(1, fakeDao.getActiveVisibleSlotTimeBoundsCalls)
        assertEquals(1, widgetUpdateCalls)
        assertEquals(10, settings.dayStartHourFlow.first())
        assertEquals(14, settings.dayEndHourFlow.first())
    }

    @Test
    fun attachmentEdits_inViewMode_useTargetedQueryWithoutHourFitOrWidgetRefresh() = runTest {
        val subject = Subject(id = 1L, code = "SO", name = "Sistemas", color = 1, isActive = true)
        fakeDao = FakeScheduleDao(listOf(SubjectWithSlots(subject, emptyList())))
        val store = CountingPreferencesForAddEdit()
        val settings =
            SettingsRepository(store).apply {
                setDayStartTime(8, 30)
                setDayEndTime(21, 30)
            }
        store.writeCalls = 0
        var widgetUpdateCalls = 0

        val viewModel =
            AddEditSubjectViewModel(
                    SavedStateHandle(mapOf("subjectId" to 1L)),
                    fakeDao,
                    settings,
                )
                .apply { widgetUpdater = { widgetUpdateCalls++ } }
        testDispatcher.scheduler.advanceUntilIdle()

        viewModel.addAttachedFile("syllabus.pdf", "PDF", "/files/syllabus.pdf", 2048L)
        testDispatcher.scheduler.advanceUntilIdle()

        val addedId = viewModel.uiState.value.attachedFiles.single().id
        assertEquals(1, fakeDao.updateSubjectAttachedFilesCallCount)
        assertEquals("syllabus.pdf", fakeDao.subjects.first().attachedFiles.single().name)

        viewModel.renameAttachedFile(addedId, "guide.pdf")
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(2, fakeDao.updateSubjectAttachedFilesCallCount)
        assertEquals("guide.pdf", fakeDao.subjects.first().attachedFiles.single().name)

        viewModel.removeAttachedFile(addedId)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(3, fakeDao.updateSubjectAttachedFilesCallCount)
        assertTrue(fakeDao.subjects.first().attachedFiles.isEmpty())
        assertEquals(0, fakeDao.upsertSubjectWithSlotsCallCount)
        assertEquals(0, fakeDao.deleteSlotsForSubjectCallCount)
        assertEquals(0, fakeDao.insertSlotsCallCount)
        assertEquals(0, fakeDao.getAllSubjectsWithSlotsCalls)
        assertEquals(0, fakeDao.getAllActiveSubjectsWithSlotsCallCount)
        assertEquals(0, fakeDao.getActiveVisibleSlotTimeBoundsCalls)
        assertEquals(0, store.writeCalls)
        assertEquals(0, widgetUpdateCalls)
    }

    @Test
    fun saveNotesIfChanged_inViewMode_skipsUnchangedAndTargetsNotesColumnWhenEdited() {
        val subject =
            Subject(
                id = 1L,
                code = "SO",
                name = "Sistemas",
                color = 1,
                isActive = true,
                notes = "Initial notes",
            )
        fakeDao = FakeScheduleDao(listOf(SubjectWithSlots(subject, emptyList())))
        var widgetUpdateCalls = 0

        val viewModel =
            AddEditSubjectViewModel(
                    SavedStateHandle(mapOf("subjectId" to 1L)),
                    fakeDao,
                    fakeSettingsRepository,
                )
                .apply { widgetUpdater = { widgetUpdateCalls++ } }
        testDispatcher.scheduler.advanceUntilIdle()

        // Dismiss without editing notes: zero DAO writes
        viewModel.saveNotesIfChanged()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(0, fakeDao.updateSubjectNotesCallCount)
        assertEquals(0, fakeDao.upsertSubjectWithSlotsCallCount)

        // Edit notes and dismiss: targeted notes update only
        viewModel.updateNotesText("Updated notes")
        viewModel.saveNotesIfChanged()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(1, fakeDao.updateSubjectNotesCallCount)
        assertEquals("Updated notes", fakeDao.subjects.first().notes)
        assertFalse(viewModel.uiState.value.isSaved)

        // Dismiss again without further edits: still zero additional writes
        viewModel.saveNotesIfChanged()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(1, fakeDao.updateSubjectNotesCallCount)
        assertEquals(0, fakeDao.upsertSubjectWithSlotsCallCount)
        assertEquals(0, fakeDao.deleteSlotsForSubjectCallCount)
        assertEquals(0, fakeDao.insertSlotsCallCount)
        assertEquals(0, fakeDao.getAllSubjectsWithSlotsCalls)
        assertEquals(0, fakeDao.getAllActiveSubjectsWithSlotsCallCount)
        assertEquals(0, fakeDao.getActiveVisibleSlotTimeBoundsCalls)
        assertEquals(0, widgetUpdateCalls)
    }

    @Test
    fun viewModeUpdates_withoutPersistedSubjectId_doNotWriteToDao() {
        var widgetUpdateCalls = 0
        val viewModel =
            AddEditSubjectViewModel(
                    SavedStateHandle(),
                    fakeDao,
                    fakeSettingsRepository,
                )
                .apply { widgetUpdater = { widgetUpdateCalls++ } }
        testDispatcher.scheduler.advanceUntilIdle()

        viewModel.toggleEditMode()
        assertFalse(viewModel.uiState.value.isEditMode)
        assertNull(viewModel.uiState.value.subjectId)

        viewModel.selectLabGroup("L1")
        viewModel.updateActive(false)
        viewModel.addAttachedFile("draft.pdf", "PDF", "/draft.pdf")
        viewModel.updateNotesText("Unsaved note")
        viewModel.saveNotesIfChanged()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(0, fakeDao.updateSelectedLabGroupCallCount)
        assertEquals(0, fakeDao.updateSubjectActiveStatusCallCount)
        assertEquals(0, fakeDao.updateSubjectAttachedFilesCallCount)
        assertEquals(0, fakeDao.updateSubjectNotesCallCount)
        assertEquals(0, fakeDao.upsertSubjectWithSlotsCallCount)
        assertEquals(0, widgetUpdateCalls)
    }

    @Test
    fun saveSubject_inEditMode_preservesCourseGroupWithoutReloadingSubject() {
        val subject =
            Subject(
                id = 5L,
                code = "ALG",
                name = "Algebra",
                color = 3,
                courseGroup = "2º B",
                isActive = true,
            )
        fakeDao = FakeScheduleDao(listOf(SubjectWithSlots(subject, emptyList())))
        var widgetUpdateCalls = 0

        val viewModel =
            AddEditSubjectViewModel(
                    SavedStateHandle(mapOf("subjectId" to 5L)),
                    fakeDao,
                    fakeSettingsRepository,
                )
                .apply { widgetUpdater = { widgetUpdateCalls++ } }
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(1, fakeDao.getSubjectWithSlotsByIdCallCount)
        assertEquals("2º B", viewModel.uiState.value.courseGroup)

        viewModel.toggleEditMode()
        viewModel.updateName("Linear Algebra")
        viewModel.saveSubject()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(1, fakeDao.getSubjectWithSlotsByIdCallCount)
        assertEquals(1, fakeDao.upsertSubjectWithSlotsCallCount)
        assertEquals("2º B", fakeDao.subjects.first().courseGroup)
        assertEquals("Linear Algebra", fakeDao.subjects.first().name)
        assertEquals(0, fakeDao.getAllSubjectsWithSlotsCalls)
        assertEquals(0, fakeDao.getAllActiveSubjectsWithSlotsCallCount)
        assertEquals(1, fakeDao.getActiveVisibleSlotTimeBoundsCalls)
        assertEquals(1, widgetUpdateCalls)
        assertTrue(viewModel.uiState.value.isSaved)
    }

    @Test
    fun saveSubject_fitsScheduleHoursUsingTimeBoundsQuery() = runTest {
        val settings = inMemorySettingsRepository {
            setDayStartTime(8, 30)
            setDayEndTime(21, 30)
        }
        val viewModel = AddEditSubjectViewModel(SavedStateHandle(), fakeDao, settings)

        viewModel.updateCode("ALG")
        viewModel.updateName("Algorithms")
        viewModel.addSlot()
        val slot =
            viewModel.uiState.value.slots
                .first()
                .copy(
                    startTime = LocalTime.of(8, 0),
                    endTime = LocalTime.of(13, 30),
                )
        viewModel.updateSlot(0, slot)

        viewModel.saveSubject()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(0, fakeDao.getAllSubjectsWithSlotsCalls)
        assertEquals(1, fakeDao.getActiveVisibleSlotTimeBoundsCalls)
        assertEquals(8, settings.dayStartHourFlow.first())
        assertEquals(0, settings.dayStartMinuteFlow.first())
        assertEquals(13, settings.dayEndHourFlow.first())
        assertEquals(30, settings.dayEndMinuteFlow.first())
    }

    @Test
    fun loadSubject_resolvesAttachmentMetadataOffMainThread_forImageNonImageAndInaccessible() {
        val ioDispatcher = QueueingDispatcher()
        val imageFile =
            AttachedFileItem(
                id = "img-1",
                name = "diagram.png",
                fileType = "Image",
                uriString = "/attachments/diagram.png",
                fileSizeBytes = 2048L,
            )
        val pdfFile =
            AttachedFileItem(
                id = "pdf-1",
                name = "syllabus.pdf",
                fileType = "PDF",
                uriString = "/attachments/syllabus.pdf",
                fileSizeBytes = 4096L,
            )
        val missingFile =
            AttachedFileItem(
                id = "missing-1",
                name = "deleted.pdf",
                fileType = "PDF",
                uriString = "/attachments/deleted.pdf",
                fileSizeBytes = 1024L,
            )
        val subject =
            Subject(
                id = 42L,
                code = "ALG",
                name = "Algorithms",
                color = 1,
                isActive = true,
                attachedFiles = listOf(imageFile, pdfFile, missingFile),
            )
        fakeDao = FakeScheduleDao(initialSubjects = listOf(SubjectWithSlots(subject, emptyList())))

        val fakeInspector =
            RecordingAttachmentInspector(
                ioDispatcher = ioDispatcher,
                metadataById =
                    mutableMapOf(
                        "img-1" to
                            AttachmentMetadata(isAccessible = true, isImage = true, resolvedMimeType = "image/png"),
                        "pdf-1" to
                            AttachmentMetadata(
                                isAccessible = true,
                                isImage = false,
                                resolvedMimeType = "application/pdf",
                            ),
                        "missing-1" to
                            AttachmentMetadata(isAccessible = false, isImage = false, resolvedMimeType = null),
                    ),
            )

        val viewModel =
            AddEditSubjectViewModel(
                savedStateHandle = SavedStateHandle(mapOf("subjectId" to 42L)),
                scheduleDao = fakeDao,
                settingsRepository = fakeSettingsRepository,
                attachmentInspector = fakeInspector,
            )

        // Advance only Main dispatcher; IO work must NOT have executed synchronously on Main.
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(3, viewModel.uiState.value.attachedFiles.size)
        assertEquals(0, fakeInspector.inspectionCount)
        assertTrue(viewModel.uiState.value.attachmentMetadata.isEmpty())

        // Now run queued IO work and deliver results back to Main.
        ioDispatcher.runPending()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(3, fakeInspector.inspectionCount)
        val metadata = viewModel.uiState.value.attachmentMetadata
        assertEquals(
            AttachmentMetadata(isAccessible = true, isImage = true, resolvedMimeType = "image/png"),
            metadata["img-1"],
        )
        assertEquals(
            AttachmentMetadata(isAccessible = true, isImage = false, resolvedMimeType = "application/pdf"),
            metadata["pdf-1"],
        )
        assertEquals(
            AttachmentMetadata(isAccessible = false, isImage = false, resolvedMimeType = null),
            metadata["missing-1"],
        )
    }

    @Test
    fun addRenameAndRemoveAttachedFile_managesMetadataOffThreadWithoutRedundantInspection() {
        val ioDispatcher = QueueingDispatcher()
        val fakeInspector =
            RecordingAttachmentInspector(
                ioDispatcher = ioDispatcher,
                defaultProvider = { file ->
                    AttachmentMetadata(
                        isAccessible = true,
                        isImage = file.uriString.endsWith(".jpg"),
                        resolvedMimeType = if (file.uriString.endsWith(".jpg")) "image/jpeg" else "application/pdf",
                    )
                },
            )
        val viewModel =
            AddEditSubjectViewModel(
                savedStateHandle = SavedStateHandle(),
                scheduleDao = fakeDao,
                settingsRepository = fakeSettingsRepository,
                attachmentInspector = fakeInspector,
            )

        viewModel.addAttachedFile("photo.jpg", "Image", "/attachments/photo.jpg", 512L)
        val fileId = viewModel.uiState.value.attachedFiles.single().id

        // Advance Main only: inspection must remain pending on IO dispatcher.
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(0, fakeInspector.inspectionCount)
        assertNull(viewModel.uiState.value.attachmentMetadata[fileId])

        // Advance IO then Main: metadata is populated.
        ioDispatcher.runPending()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(1, fakeInspector.inspectionCount)
        assertEquals(
            AttachmentMetadata(isAccessible = true, isImage = true, resolvedMimeType = "image/jpeg"),
            viewModel.uiState.value.attachmentMetadata[fileId],
        )

        // Rename preserves existing metadata without triggering another inspection.
        viewModel.renameAttachedFile(fileId, "lecture_board.jpg")
        ioDispatcher.runPending()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(1, fakeInspector.inspectionCount)
        assertEquals("lecture_board.jpg", viewModel.uiState.value.attachedFiles.single().name)
        assertEquals(
            AttachmentMetadata(isAccessible = true, isImage = true, resolvedMimeType = "image/jpeg"),
            viewModel.uiState.value.attachmentMetadata[fileId],
        )

        // Remove cleans up metadata entry.
        viewModel.removeAttachedFile(fileId)
        assertTrue(viewModel.uiState.value.attachedFiles.isEmpty())
        assertTrue(viewModel.uiState.value.attachmentMetadata.isEmpty())
    }

    @Test
    fun refreshAttachmentMetadata_rechecksAccessibilityOffThread() {
        val ioDispatcher = QueueingDispatcher()
        val file =
            AttachedFileItem(
                id = "doc-1",
                name = "lab.pdf",
                fileType = "PDF",
                uriString = "/attachments/lab.pdf",
            )
        val subject =
            Subject(
                id = 9L,
                code = "OS",
                name = "Operating Systems",
                color = 2,
                isActive = true,
                attachedFiles = listOf(file),
            )
        fakeDao = FakeScheduleDao(initialSubjects = listOf(SubjectWithSlots(subject, emptyList())))

        val metadataMap =
            mutableMapOf(
                "doc-1" to
                    AttachmentMetadata(isAccessible = true, isImage = false, resolvedMimeType = "application/pdf")
            )
        val fakeInspector = RecordingAttachmentInspector(ioDispatcher = ioDispatcher, metadataById = metadataMap)

        val viewModel =
            AddEditSubjectViewModel(
                savedStateHandle = SavedStateHandle(mapOf("subjectId" to 9L)),
                scheduleDao = fakeDao,
                settingsRepository = fakeSettingsRepository,
                attachmentInspector = fakeInspector,
            )
        testDispatcher.scheduler.advanceUntilIdle()
        ioDispatcher.runPending()
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(viewModel.uiState.value.attachmentMetadata["doc-1"]?.isAccessible == true)

        // Simulate external deletion of the underlying file, then reopen sheet -> refresh.
        metadataMap["doc-1"] = AttachmentMetadata(isAccessible = false, isImage = false, resolvedMimeType = null)
        viewModel.refreshAttachmentMetadata()

        // Must not have executed synchronously on Main before IO runs.
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(viewModel.uiState.value.attachmentMetadata["doc-1"]?.isAccessible == true)

        ioDispatcher.runPending()
        testDispatcher.scheduler.advanceUntilIdle()
        assertFalse(viewModel.uiState.value.attachmentMetadata["doc-1"]?.isAccessible == true)
    }

    private class QueueingDispatcher : CoroutineDispatcher() {
        private val queue = ArrayDeque<Runnable>()

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            queue.addLast(block)
        }

        fun runPending() {
            while (queue.isNotEmpty()) {
                queue.removeFirst().run()
            }
        }
    }

    private class RecordingAttachmentInspector(
        private val ioDispatcher: CoroutineDispatcher,
        private val metadataById: MutableMap<String, AttachmentMetadata> = mutableMapOf(),
        private val defaultProvider: (AttachedFileItem) -> AttachmentMetadata = { AttachmentMetadata() },
    ) : AttachmentInspector {
        var inspectionCount: Int = 0
            private set

        override suspend fun inspect(fileItem: AttachedFileItem): AttachmentMetadata =
            withContext(ioDispatcher) {
                inspectionCount += 1
                metadataById[fileItem.id] ?: defaultProvider(fileItem)
            }

        override suspend fun inspectAll(files: List<AttachedFileItem>): Map<String, AttachmentMetadata> =
            withContext(ioDispatcher) {
                files.associate { file ->
                    inspectionCount += 1
                    file.id to (metadataById[file.id] ?: defaultProvider(file))
                }
            }
    }
}

private class CountingPreferencesForAddEdit(private val delegate: InMemoryPreferences = InMemoryPreferences()) :
    DataStore<Preferences> by delegate {
    var writeCalls = 0

    override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
        writeCalls++
        return delegate.updateData(transform)
    }
}

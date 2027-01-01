package com.marcoslorcar.clementime.ui.screens.scheduleimport

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import com.marcoslorcar.clementime.data.PeriodConfig
import com.marcoslorcar.clementime.data.PeriodType
import com.marcoslorcar.clementime.data.SettingsRepository
import com.marcoslorcar.clementime.data.importing.model.ExamsCatalogEntry
import com.marcoslorcar.clementime.data.importing.model.FacultyCatalogEntry
import com.marcoslorcar.clementime.data.importing.model.ImportFile
import com.marcoslorcar.clementime.data.importing.model.ImportSourceType
import com.marcoslorcar.clementime.data.importing.model.JsonFlatSlot
import com.marcoslorcar.clementime.data.importing.model.JsonGroup
import com.marcoslorcar.clementime.data.importing.model.JsonSubject
import com.marcoslorcar.clementime.data.importing.model.JsonYear
import com.marcoslorcar.clementime.data.importing.model.ScheduleCatalog
import com.marcoslorcar.clementime.data.importing.model.ScheduleJsonSchema
import com.marcoslorcar.clementime.data.importing.model.SelectedSubject
import com.marcoslorcar.clementime.data.importing.model.TermCatalogEntry
import com.marcoslorcar.clementime.data.importing.model.UniversityCatalogEntry
import com.marcoslorcar.clementime.data.importing.parser.JsonScheduleParser
import com.marcoslorcar.clementime.data.importing.repository.CacheMetadata
import com.marcoslorcar.clementime.data.importing.repository.ImportRepository
import com.marcoslorcar.clementime.data.importing.repository.RemoteCacheSnapshot
import com.marcoslorcar.clementime.data.importing.repository.withRemoteFaculty
import com.marcoslorcar.clementime.testing.ExamFeed
import com.marcoslorcar.clementime.testing.FakeGitHubScheduleApiService
import com.marcoslorcar.clementime.testing.FakeScheduleDao
import com.marcoslorcar.clementime.testing.InMemoryPreferences
import com.marcoslorcar.clementime.testing.QueueingDispatcher
import com.marcoslorcar.clementime.testing.TrackingDispatcher
import com.marcoslorcar.clementime.testing.catalogExam
import com.marcoslorcar.clementime.testing.inMemorySettingsRepository
import com.marcoslorcar.clementime.testing.newNamedSingleThreadDispatcher
import com.marcoslorcar.clementime.ui.screens.scheduleimport.model.ConflictStatus
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Response

@OptIn(ExperimentalCoroutinesApi::class)
class ImportViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var mockRepository: ImportRepository

    private val subject1 = JsonSubject(code = "SO", name = "Sistemas Operativos")
    private val subject2 = JsonSubject(code = "RED", name = "Redes de Computadores")
    private val subject3 = JsonSubject(code = "ALGB", name = "Álgebra Lineal")

    private val selected1 = SelectedSubject(subject1, "1º A")
    private val selected2 = SelectedSubject(subject2, "1º A")
    private val selected3 = SelectedSubject(subject3, "1º B")

    private val subjectRoot = JsonSubject(code = "ROOT", name = "Common Subject")
    private val selectedRoot = SelectedSubject(subjectRoot, "General")

    private val subjectYearCommon = JsonSubject(code = "YCOM", name = "Year Common")
    private val selectedYearCommon = SelectedSubject(subjectYearCommon, "1º Common")

    private val sampleSchema =
        ScheduleJsonSchema(
            title = "Test Schema",
            subjects = listOf(subjectRoot),
            years =
                listOf(
                    JsonYear(
                        name = "1º",
                        subjects = listOf(subjectYearCommon),
                        groups =
                            listOf(
                                JsonGroup(name = "A", subjects = listOf(subject1, subject2)),
                                JsonGroup(name = "B", subjects = listOf(subject3)),
                            ),
                    )
                ),
        )

    private val fakeSettingsRepository = inMemorySettingsRepository()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        mockRepository = ImportRepository(dao = FakeScheduleDao())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun toggleAllSubjects_selectsAllLevelsWhenUnselected() {
        val viewModel = ImportViewModel(mockRepository, JsonScheduleParser(), null, fakeSettingsRepository)

        val stateField = ImportViewModel::class.java.getDeclaredField("_uiState")
        stateField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val stateFlow = stateField.get(viewModel) as kotlinx.coroutines.flow.MutableStateFlow<ImportUiState>
        stateFlow.value =
            ImportUiState.Selection(
                schema = sampleSchema,
                selectedSubjects = emptySet(),
                selectedFile = ImportFile("test_file", "Test Schedule"),
            )

        val allLevels = listOf(selectedRoot, selectedYearCommon, selected1, selected2, selected3)
        viewModel.toggleAllSubjects(allLevels)
        val currentSelection = (viewModel.uiState.value as ImportUiState.Selection).selectedSubjects

        assertEquals(5, currentSelection.size)
        assertTrue(currentSelection.contains(selectedRoot))
        assertTrue(currentSelection.contains(selectedYearCommon))
        assertTrue(currentSelection.contains(selected1))
        assertTrue(currentSelection.contains(selected2))
        assertTrue(currentSelection.contains(selected3))
    }

    @Test
    fun toggleSubjectSelection_togglesIndividualSelection() {
        val viewModel = ImportViewModel(mockRepository, JsonScheduleParser(), null, fakeSettingsRepository)

        val stateField = ImportViewModel::class.java.getDeclaredField("_uiState")
        stateField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val stateFlow = stateField.get(viewModel) as kotlinx.coroutines.flow.MutableStateFlow<ImportUiState>
        stateFlow.value =
            ImportUiState.Selection(
                schema = sampleSchema,
                selectedSubjects = setOf(selected1, selected2, selected3),
                selectedFile = ImportFile("test_file", "Test Schedule"),
            )

        // Deselect subject1
        viewModel.toggleSubjectSelection(subject1, "1º A")
        var currentSelection = (viewModel.uiState.value as ImportUiState.Selection).selectedSubjects
        assertFalse(currentSelection.contains(selected1))
        assertTrue(currentSelection.contains(selected2))

        // Re-select subject1
        viewModel.toggleSubjectSelection(subject1, "1º A")
        currentSelection = (viewModel.uiState.value as ImportUiState.Selection).selectedSubjects
        assertTrue(currentSelection.contains(selected1))
    }

    @Test
    fun toggleSectionSubjects_togglesAllSubjectsInSection() {
        val viewModel = ImportViewModel(mockRepository, JsonScheduleParser(), null, fakeSettingsRepository)

        val stateField = ImportViewModel::class.java.getDeclaredField("_uiState")
        stateField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val stateFlow = stateField.get(viewModel) as kotlinx.coroutines.flow.MutableStateFlow<ImportUiState>
        stateFlow.value =
            ImportUiState.Selection(
                schema = sampleSchema,
                selectedSubjects = setOf(selected1, selected2, selected3),
                selectedFile = ImportFile("test_file", "Test Schedule"),
            )

        val sectionA = listOf(selected1, selected2)

        // All in section A selected -> toggling deselects section A
        viewModel.toggleSectionSubjects(sectionA)
        var currentSelection = (viewModel.uiState.value as ImportUiState.Selection).selectedSubjects
        assertFalse(currentSelection.contains(selected1))
        assertFalse(currentSelection.contains(selected2))
        assertTrue(currentSelection.contains(selected3))

        // Toggling section A again selects all in section A
        viewModel.toggleSectionSubjects(sectionA)
        currentSelection = (viewModel.uiState.value as ImportUiState.Selection).selectedSubjects
        assertTrue(currentSelection.contains(selected1))
        assertTrue(currentSelection.contains(selected2))
    }

    @Test
    fun toggleAllSubjects_togglesEntireTargetCollection() {
        val viewModel = ImportViewModel(mockRepository, JsonScheduleParser(), null, fakeSettingsRepository)

        val stateField = ImportViewModel::class.java.getDeclaredField("_uiState")
        stateField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val stateFlow = stateField.get(viewModel) as kotlinx.coroutines.flow.MutableStateFlow<ImportUiState>
        stateFlow.value =
            ImportUiState.Selection(
                schema = sampleSchema,
                selectedSubjects = setOf(selected1, selected2, selected3),
                selectedFile = ImportFile("test_file", "Test Schedule"),
            )

        val allFlattened = listOf(selected1, selected2, selected3)

        // All selected -> toggle all deselects all
        viewModel.toggleAllSubjects(allFlattened)
        var currentSelection = (viewModel.uiState.value as ImportUiState.Selection).selectedSubjects
        assertTrue(currentSelection.isEmpty())

        // All deselected -> toggle all selects all
        viewModel.toggleAllSubjects(allFlattened)
        currentSelection = (viewModel.uiState.value as ImportUiState.Selection).selectedSubjects
        assertEquals(3, currentSelection.size)
    }

    @Test
    fun conflictCheck_detectsTheoryOverlap() =
        runTest(testDispatcher) {
            val theorySlot =
                com.marcoslorcar.clementime.data.importing.model.JsonTimeSlot(
                    dayOfWeek = "MONDAY",
                    startTime = "09:00",
                    endTime = "11:00",
                    entryType = "THEORY",
                )
            val s1 = JsonSubject(code = "S1", name = "Sub 1", theorySlots = listOf(theorySlot))
            val s2 = JsonSubject(code = "S2", name = "Sub 2", theorySlots = listOf(theorySlot))

            val viewModel =
                ImportViewModel(
                    repository = mockRepository,
                    parser = JsonScheduleParser(),
                    context = null,
                    settingsRepository = fakeSettingsRepository,
                    defaultDispatcher = testDispatcher,
                )
            val stateField = ImportViewModel::class.java.getDeclaredField("_uiState")
            stateField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val stateFlow = stateField.get(viewModel) as kotlinx.coroutines.flow.MutableStateFlow<ImportUiState>
            stateFlow.value =
                ImportUiState.Selection(
                    schema = ScheduleJsonSchema(subjects = listOf(s1, s2)),
                    selectedSubjects = emptySet(),
                    selectedFile = ImportFile("test_file", "Test"),
                    conflictStatus = ConflictStatus.None,
                )

            viewModel.toggleSubjectSelection(s1, "General")
            advanceUntilIdle()
            assertTrue(viewModel.uiState.value is ImportUiState.Selection)
            assertEquals(ConflictStatus.Valid, (viewModel.uiState.value as ImportUiState.Selection).conflictStatus)

            viewModel.toggleSubjectSelection(s2, "General")
            advanceUntilIdle()
            val state = viewModel.uiState.value as ImportUiState.Selection
            assertTrue(state.conflictStatus is ConflictStatus.Conflict)
            val conflict = state.conflictStatus as ConflictStatus.Conflict
            assertTrue(conflict.detail.theoryOverlaps.isNotEmpty())
            assertTrue(conflict.detail.theoryOverlappingSlots.isNotEmpty())
            conflict.detail.theoryOverlappingSlots.forEach { (subject, _) ->
                assertTrue(
                    "Expected valid ARGB preset color, got ${subject.color}",
                    subject.color in com.marcoslorcar.clementime.data.Subject.PRESET_COLORS,
                )
            }
        }

    @Test
    fun conflictCheck_detectsConflictWithExistingActiveSubject() =
        runTest(testDispatcher) {
            val theorySlot =
                com.marcoslorcar.clementime.data.importing.model.JsonTimeSlot(
                    dayOfWeek = "MONDAY",
                    startTime = "09:00",
                    endTime = "11:00",
                    entryType = "THEORY",
                )
            val s1 = JsonSubject(code = "S1", name = "Sub 1", theorySlots = listOf(theorySlot))

            val existingSubject =
                com.marcoslorcar.clementime.data.Subject(
                    id = 100L,
                    code = "S2",
                    name = "Existing Active Sub",
                    color = 0,
                    isActive = true,
                )
            val existingSlot =
                com.marcoslorcar.clementime.data.ClassSlot(
                    id = 200L,
                    subjectId = 100L,
                    dayOfWeek = java.time.DayOfWeek.MONDAY,
                    startTime = java.time.LocalTime.of(9, 0),
                    endTime = java.time.LocalTime.of(11, 0),
                    entryType = com.marcoslorcar.clementime.data.EntryType.THEORY,
                )
            val existing =
                listOf(com.marcoslorcar.clementime.data.SubjectWithSlots(existingSubject, listOf(existingSlot)))

            val viewModel =
                ImportViewModel(
                    repository = mockRepository,
                    parser = JsonScheduleParser(),
                    context = null,
                    settingsRepository = fakeSettingsRepository,
                    defaultDispatcher = testDispatcher,
                )
            val stateField = ImportViewModel::class.java.getDeclaredField("_uiState")
            stateField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val stateFlow = stateField.get(viewModel) as kotlinx.coroutines.flow.MutableStateFlow<ImportUiState>
            stateFlow.value =
                ImportUiState.Selection(
                    schema = ScheduleJsonSchema(subjects = listOf(s1)),
                    selectedSubjects = emptySet(),
                    selectedFile = ImportFile("test_file", "Test"),
                    conflictStatus = ConflictStatus.None,
                    existingSubjects = existing,
                )

            viewModel.toggleSubjectSelection(s1, "General")
            advanceUntilIdle()
            val state = viewModel.uiState.value as ImportUiState.Selection
            assertTrue(state.conflictStatus is ConflictStatus.Conflict)
            val conflict = state.conflictStatus as ConflictStatus.Conflict
            assertTrue(conflict.detail.theoryOverlaps.isNotEmpty())
            assertEquals("S1", conflict.detail.theoryOverlaps[0].subject1Code)
            assertEquals("S2", conflict.detail.theoryOverlaps[0].subject2Code)
        }

    @Test
    fun confirmImport_remoteFileLinksFacultyInSettings() =
        runTest(testDispatcher) {
            val recordingSettings = RecordingSettingsRepositoryForImport()
            val viewModel = ImportViewModel(mockRepository, JsonScheduleParser(), null, recordingSettings)

            val stateField = ImportViewModel::class.java.getDeclaredField("_uiState")
            stateField.isAccessible = true
            @Suppress("UNCHECKED_CAST") val stateFlow = stateField.get(viewModel) as MutableStateFlow<ImportUiState>
            stateFlow.value =
                ImportUiState.Selection(
                    schema = sampleSchema.copy(semester = 1),
                    selectedSubjects = setOf(selected1),
                    selectedFile =
                        ImportFile(
                            id = "uclm_esi_1C",
                            title = "1er Cuatrimestre",
                            sourceType = ImportSourceType.REMOTE,
                            remotePath = "https://example.com/1C.json",
                            remoteHash = "hash_1c",
                            universityId = "uclm",
                            universityName = "UCLM",
                            facultyId = "esi",
                            facultyName = "Escuela Superior de Informática (ESI)",
                            fcmTopicPrefix = "uclm_esi",
                            termId = "1C",
                        ),
                )

            viewModel.confirmImport()
            advanceUntilIdle()

            assertTrue(viewModel.uiState.value is ImportUiState.Success)
            assertEquals(0, recordingSettings.resetHashesCount)
            assertEquals(1, recordingSettings.setFacultyCalls.size)
            val call = recordingSettings.setFacultyCalls.single()
            assertEquals("uclm", call.universityId)
            assertEquals("esi", call.facultyId)
            assertEquals("UCLM", call.universityName)
            assertEquals("Escuela Superior de Informática (ESI)", call.facultyName)
            assertEquals("uclm_esi", call.fcmTopicPrefix)
        }

    @Test
    fun confirmImport_switchingFacultyClearsOldSubjectsAndResetsHashesBeforeSavingNewFaculty() =
        runTest(testDispatcher) {
            val oldEsiSubject =
                com.marcoslorcar.clementime.data.Subject(
                    id = 50L,
                    code = "IPO1",
                    name = "Interacción Persona-Ordenador I",
                    color = 0,
                    isActive = true,
                    semester = 1,
                )
            val dao =
                FakeScheduleDao(
                    initialSubjects =
                        listOf(com.marcoslorcar.clementime.data.SubjectWithSlots(oldEsiSubject, emptyList()))
                )
            val recordingSettings =
                recordingSettingsForImport(
                    initialUniversityId = "uclm",
                    initialFacultyId = "esi",
                )
            val viewModel = ImportViewModel(ImportRepository(dao = dao), JsonScheduleParser(), null, recordingSettings)

            val stateField = ImportViewModel::class.java.getDeclaredField("_uiState")
            stateField.isAccessible = true
            @Suppress("UNCHECKED_CAST") val stateFlow = stateField.get(viewModel) as MutableStateFlow<ImportUiState>
            stateFlow.value =
                ImportUiState.Selection(
                    schema = sampleSchema.copy(semester = 2),
                    selectedSubjects = setOf(selected1),
                    selectedFile =
                        ImportFile(
                            id = "uclm_esii_2C",
                            title = "Segundo Cuatrimestre",
                            sourceType = ImportSourceType.REMOTE,
                            remotePath = "https://example.com/esii/2C.json",
                            remoteHash = "hash_esii_2c",
                            universityId = "uclm",
                            universityName = "UCLM",
                            facultyId = "esii",
                            facultyName = "ESII Albacete",
                            fcmTopicPrefix = "uclm_esii",
                            termId = "2C",
                        ),
                )

            viewModel.confirmImport()
            advanceUntilIdle()

            assertTrue(viewModel.uiState.value is ImportUiState.Success)
            assertTrue(dao.deleteAllSubjectsCalled)
            assertEquals(listOf("SO"), dao.subjects.map { it.code })
            assertEquals(1, recordingSettings.resetHashesCount)
            val resetIdx = recordingSettings.events.indexOf("resetHashes")
            val setFacultyIdx = recordingSettings.events.indexOf("setFaculty:uclm:esii")
            val setHashIdx = recordingSettings.events.indexOf("setHash:2:hash_esii_2c")
            assertTrue(resetIdx >= 0)
            assertTrue(resetIdx < setFacultyIdx)
            assertTrue(resetIdx < setHashIdx)
            // 1 initial seed edit + 1 batched faculty-switch/reset edit + 1 batched post-import commit edit.
            assertEquals(3, recordingSettings.store.updateCount)
        }

    @Test
    fun confirmImport_sameFacultyDoesNotClearExistingSubjects() =
        runTest(testDispatcher) {
            val existingEsi =
                com.marcoslorcar.clementime.data.Subject(
                    id = 50L,
                    code = "FP1",
                    name = "Fundamentos de Programación I",
                    color = 0,
                    isActive = true,
                    semester = 1,
                )
            val dao =
                FakeScheduleDao(
                    initialSubjects =
                        listOf(com.marcoslorcar.clementime.data.SubjectWithSlots(existingEsi, emptyList()))
                )
            val recordingSettings =
                recordingSettingsForImport(
                    initialUniversityId = "uclm",
                    initialFacultyId = "esi",
                )
            val viewModel = ImportViewModel(ImportRepository(dao = dao), JsonScheduleParser(), null, recordingSettings)

            val stateField = ImportViewModel::class.java.getDeclaredField("_uiState")
            stateField.isAccessible = true
            @Suppress("UNCHECKED_CAST") val stateFlow = stateField.get(viewModel) as MutableStateFlow<ImportUiState>
            stateFlow.value =
                ImportUiState.Selection(
                    schema = sampleSchema.copy(semester = 2),
                    selectedSubjects = setOf(selected1),
                    selectedFile =
                        ImportFile(
                            id = "uclm_esi_2C",
                            title = "Segundo Cuatrimestre",
                            sourceType = ImportSourceType.REMOTE,
                            remotePath = "https://example.com/2C.json",
                            remoteHash = "hash_esi_2c",
                            universityId = "uclm",
                            universityName = "UCLM",
                            facultyId = "esi",
                            facultyName = "ESI Ciudad Real",
                            fcmTopicPrefix = "uclm_esi",
                            termId = "2C",
                        ),
                )

            viewModel.confirmImport()
            advanceUntilIdle()

            assertTrue(viewModel.uiState.value is ImportUiState.Success)
            assertFalse(dao.deleteAllSubjectsCalled)
            assertEquals(0, recordingSettings.resetHashesCount)
            assertEquals(setOf("FP1", "SO"), dao.subjects.map { it.code }.toSet())
        }

    @Test
    fun confirmImport_remoteTrimesterFaculty_adoptsPeriodConfigBeforeSwitchingSemester() =
        runTest(testDispatcher) {
            val recordingSettings = RecordingSettingsRepositoryForImport()
            val viewModel = ImportViewModel(mockRepository, JsonScheduleParser(), null, recordingSettings)

            val trimesterSubject = JsonSubject(code = "TR3", name = "Trimester 3", semester = 3)
            val stateField = ImportViewModel::class.java.getDeclaredField("_uiState")
            stateField.isAccessible = true
            @Suppress("UNCHECKED_CAST") val stateFlow = stateField.get(viewModel) as MutableStateFlow<ImportUiState>
            stateFlow.value =
                ImportUiState.Selection(
                    schema =
                        ScheduleJsonSchema(title = "3º Trimestre", semester = 3, subjects = listOf(trimesterSubject)),
                    selectedSubjects = setOf(SelectedSubject(trimesterSubject, "General")),
                    selectedFile =
                        ImportFile(
                            id = "uni_fac_3T",
                            title = "3º Trimestre",
                            sourceType = ImportSourceType.REMOTE,
                            remotePath = "https://example.com/fac/3T.json",
                            remoteHash = "hash_3t",
                            universityId = "uni",
                            facultyId = "fac",
                            termId = "3T",
                            facultyPeriodConfig = PeriodConfig(PeriodType.TRIMESTERS, 3),
                        ),
                )

            viewModel.confirmImport()
            advanceUntilIdle()

            assertTrue(viewModel.uiState.value is ImportUiState.Success)
            assertEquals(PeriodConfig(PeriodType.TRIMESTERS, 3), recordingSettings.periodConfigFlow.first())
            assertEquals(3, recordingSettings.currentSemesterFlow.first())
            assertTrue(recordingSettings.wasSemesterAutoChangedFlow.first())
            val periodIdx = recordingSettings.events.indexOf("setPeriodConfig:TRIMESTERS:3")
            val semIdx = recordingSettings.events.indexOf("setCurrentSemester:3")
            assertTrue(periodIdx >= 0)
            assertTrue(periodIdx < semIdx)
            assertTrue(recordingSettings.events.contains("setHash:3:hash_3t"))
            // 1 faculty link edit + 1 batched post-import commit edit (period + semester + auto-change + hash).
            assertEquals(2, recordingSettings.store.updateCount)
        }

    @Test
    fun confirmImport_customImportWithHigherPeriod_autoExpandsPeriodConfig() =
        runTest(testDispatcher) {
            val recordingSettings = RecordingSettingsRepositoryForImport()
            val viewModel = ImportViewModel(mockRepository, JsonScheduleParser(), null, recordingSettings)

            val period5Subject = JsonSubject(code = "P5", name = "Period 5 Subject", semester = 5)
            val stateField = ImportViewModel::class.java.getDeclaredField("_uiState")
            stateField.isAccessible = true
            @Suppress("UNCHECKED_CAST") val stateFlow = stateField.get(viewModel) as MutableStateFlow<ImportUiState>
            stateFlow.value =
                ImportUiState.Selection(
                    schema = ScheduleJsonSchema(title = "Periodo 5", semester = 5, subjects = listOf(period5Subject)),
                    selectedSubjects = setOf(SelectedSubject(period5Subject, "General")),
                    selectedFile =
                        ImportFile(
                            id = "custom_p5.json",
                            title = "Periodo 5",
                            sourceType = ImportSourceType.CUSTOM,
                        ),
                )

            viewModel.confirmImport()
            advanceUntilIdle()

            assertTrue(viewModel.uiState.value is ImportUiState.Success)
            assertEquals(PeriodConfig(PeriodType.CUSTOM, 5), recordingSettings.periodConfigFlow.first())
            assertEquals(5, recordingSettings.currentSemesterFlow.first())
        }

    @Test
    fun conflictCheck_runsOffMainThreadOnComputationDispatcher() {
        val queuedDispatcher = QueueingDispatcher()
        val theorySlot =
            com.marcoslorcar.clementime.data.importing.model.JsonTimeSlot(
                dayOfWeek = "MONDAY",
                startTime = "09:00",
                endTime = "11:00",
                entryType = "THEORY",
            )
        val s1 = JsonSubject(code = "S1", name = "Sub 1", theorySlots = listOf(theorySlot))
        val viewModel =
            ImportViewModel(
                repository = mockRepository,
                parser = JsonScheduleParser(),
                context = null,
                settingsRepository = fakeSettingsRepository,
                defaultDispatcher = queuedDispatcher,
            )
        val stateFlow = getUiStateFlow(viewModel)
        stateFlow.value =
            ImportUiState.Selection(
                schema = ScheduleJsonSchema(subjects = listOf(s1)),
                selectedSubjects = emptySet(),
                selectedFile = ImportFile("test_file", "Test"),
                conflictStatus = ConflictStatus.None,
            )

        viewModel.toggleSubjectSelection(s1, "General")

        // Selection updates immediately on caller thread; conflict check has NOT run yet.
        val beforeCompute = viewModel.uiState.value as ImportUiState.Selection
        assertEquals(setOf(SelectedSubject(s1, "General")), beforeCompute.selectedSubjects)
        assertEquals(ConflictStatus.None, beforeCompute.conflictStatus)
        assertEquals(1, queuedDispatcher.pendingCount)

        // Running computationDispatcher publishes the result.
        queuedDispatcher.runPending()
        val afterCompute = viewModel.uiState.value as ImportUiState.Selection
        assertEquals(ConflictStatus.Valid, afterCompute.conflictStatus)
    }

    @Test
    fun rapidConsecutiveToggles_cancelsSupersededJobsAndDiscardsStaleResults() {
        val queuedDispatcher = QueueingDispatcher()
        val mondaySlot =
            com.marcoslorcar.clementime.data.importing.model.JsonTimeSlot(
                dayOfWeek = "MONDAY",
                startTime = "09:00",
                endTime = "11:00",
                entryType = "THEORY",
            )
        val tuesdaySlot =
            com.marcoslorcar.clementime.data.importing.model.JsonTimeSlot(
                dayOfWeek = "TUESDAY",
                startTime = "09:00",
                endTime = "11:00",
                entryType = "THEORY",
            )
        val s1 = JsonSubject(code = "S1", name = "Sub 1", theorySlots = listOf(mondaySlot))
        val s2 = JsonSubject(code = "S2", name = "Sub 2", theorySlots = listOf(mondaySlot))
        val s3 = JsonSubject(code = "S3", name = "Sub 3", theorySlots = listOf(tuesdaySlot))

        val viewModel =
            ImportViewModel(
                repository = mockRepository,
                parser = JsonScheduleParser(),
                context = null,
                settingsRepository = fakeSettingsRepository,
                defaultDispatcher = queuedDispatcher,
            )
        val stateFlow = getUiStateFlow(viewModel)
        stateFlow.value =
            ImportUiState.Selection(
                schema = ScheduleJsonSchema(subjects = listOf(s1, s2, s3)),
                selectedSubjects = emptySet(),
                selectedFile = ImportFile("test_file", "Test"),
                conflictStatus = ConflictStatus.None,
            )

        // Tap 1: {s1} (Valid)
        viewModel.toggleSubjectSelection(s1, "General")
        val job1 = getConflictJob(viewModel)
        // Tap 2: {s1, s2} (Conflict) -> cancels job 1
        viewModel.toggleSubjectSelection(s2, "General")
        val job2 = getConflictJob(viewModel)
        assertTrue(job1?.isCancelled == true)
        // Tap 3: {s1} (Valid) -> cancels job 2
        viewModel.toggleSubjectSelection(s2, "General")
        val job3 = getConflictJob(viewModel)
        assertTrue(job2?.isCancelled == true)
        // Tap 4: {s1, s3} (Valid) -> cancels job 3
        viewModel.toggleSubjectSelection(s3, "General")
        val job4 = getConflictJob(viewModel)
        assertTrue(job3?.isCancelled == true)
        assertTrue(job4?.isActive == true)

        // Execute queued tasks in reverse order (latest first, then stale tasks) to ensure stale jobs never overwrite.
        queuedDispatcher.runAllReversed()

        val finalState = viewModel.uiState.value as ImportUiState.Selection
        assertEquals(setOf(SelectedSubject(s1, "General"), SelectedSubject(s3, "General")), finalState.selectedSubjects)
        assertEquals(ConflictStatus.Valid, finalState.conflictStatus)

        // Now verify stale snapshot rejection even if state changes without going through toggle:
        viewModel.toggleSubjectSelection(s2, "General") // {s1, s3, s2} -> would produce Conflict
        assertEquals(1, queuedDispatcher.pendingCount)
        // Mutate existingSubjects (simulating state change before job publishes)
        stateFlow.value =
            (stateFlow.value as ImportUiState.Selection).copy(
                selectedSubjects = setOf(SelectedSubject(s1, "General")),
                conflictStatus = ConflictStatus.Valid,
            )
        queuedDispatcher.runPending()
        val afterStaleAttempt = viewModel.uiState.value as ImportUiState.Selection
        assertEquals(ConflictStatus.Valid, afterStaleAttempt.conflictStatus)
    }

    @Test
    fun emptySelectionAndDeselectAll_clearConflictStatusImmediatelyAndCancelActiveJob() {
        val queuedDispatcher = QueueingDispatcher()
        val theorySlot =
            com.marcoslorcar.clementime.data.importing.model.JsonTimeSlot(
                dayOfWeek = "MONDAY",
                startTime = "09:00",
                endTime = "11:00",
                entryType = "THEORY",
            )
        val s1 = JsonSubject(code = "S1", name = "Sub 1", theorySlots = listOf(theorySlot))
        val s2 = JsonSubject(code = "S2", name = "Sub 2", theorySlots = listOf(theorySlot))

        val viewModel =
            ImportViewModel(
                repository = mockRepository,
                parser = JsonScheduleParser(),
                context = null,
                settingsRepository = fakeSettingsRepository,
                defaultDispatcher = queuedDispatcher,
            )
        val stateFlow = getUiStateFlow(viewModel)
        stateFlow.value =
            ImportUiState.Selection(
                schema = ScheduleJsonSchema(subjects = listOf(s1, s2)),
                selectedSubjects = emptySet(),
                selectedFile = ImportFile("test_file", "Test"),
                conflictStatus = ConflictStatus.None,
            )

        // Select s1 + s2 -> Conflict
        viewModel.toggleAllSubjects(listOf(SelectedSubject(s1, "General"), SelectedSubject(s2, "General")))
        queuedDispatcher.runPending()
        assertTrue((viewModel.uiState.value as ImportUiState.Selection).conflictStatus is ConflictStatus.Conflict)

        // Toggle s1 off (non-empty {s2} queued), then toggle s2 off (empty) -> immediate ConflictStatus.None and job
        // cancelled
        viewModel.toggleSubjectSelection(s1, "General")
        val pendingJob = getConflictJob(viewModel)
        assertTrue(pendingJob?.isActive == true)

        viewModel.toggleSubjectSelection(s2, "General")
        assertTrue(pendingJob?.isCancelled == true)
        assertEquals(ConflictStatus.None, (viewModel.uiState.value as ImportUiState.Selection).conflictStatus)
        queuedDispatcher.runPending()
        assertEquals(ConflictStatus.None, (viewModel.uiState.value as ImportUiState.Selection).conflictStatus)

        // Select s1 -> pending job, then deselectAll -> immediate ConflictStatus.None and job cancelled
        viewModel.toggleSubjectSelection(s1, "General")
        val jobBeforeDeselect = getConflictJob(viewModel)
        assertTrue(jobBeforeDeselect?.isActive == true)

        viewModel.deselectAll()
        assertTrue(jobBeforeDeselect?.isCancelled == true)
        val afterDeselect = viewModel.uiState.value as ImportUiState.Selection
        assertTrue(afterDeselect.selectedSubjects.isEmpty())
        assertEquals(ConflictStatus.None, afterDeselect.conflictStatus)
        queuedDispatcher.runPending()
        assertEquals(ConflictStatus.None, (viewModel.uiState.value as ImportUiState.Selection).conflictStatus)
    }

    @Test
    fun toggleSelection_inNonSelectionState_isNoOpAndDoesNotScheduleConflictJob() {
        val queuedDispatcher = QueueingDispatcher()
        val viewModel =
            ImportViewModel(
                repository = mockRepository,
                parser = JsonScheduleParser(),
                context = null,
                settingsRepository = fakeSettingsRepository,
                defaultDispatcher = queuedDispatcher,
            )
        val stateFlow = getUiStateFlow(viewModel)
        val libraryState = ImportUiState.Library(files = listOf(ImportFile("test_file", "Test")))
        stateFlow.value = libraryState

        viewModel.toggleSubjectSelection(subject1, "1º A")
        assertEquals(libraryState, viewModel.uiState.value)
        assertEquals(0, queuedDispatcher.pendingCount)
        assertTrue(getConflictJob(viewModel) == null)

        viewModel.toggleAllSubjects(listOf(selected1, selected2))
        assertEquals(libraryState, viewModel.uiState.value)
        assertEquals(0, queuedDispatcher.pendingCount)
        assertTrue(getConflictJob(viewModel) == null)
    }

    @Test
    fun toggleAllSubjects_toEmpty_clearsConflictStatusImmediatelyAndCancelsActiveJob() {
        val queuedDispatcher = QueueingDispatcher()
        val theorySlot =
            com.marcoslorcar.clementime.data.importing.model.JsonTimeSlot(
                dayOfWeek = "MONDAY",
                startTime = "09:00",
                endTime = "11:00",
                entryType = "THEORY",
            )
        val s1 = JsonSubject(code = "S1", name = "Sub 1", theorySlots = listOf(theorySlot))
        val s2 = JsonSubject(code = "S2", name = "Sub 2", theorySlots = listOf(theorySlot))
        val targets = listOf(SelectedSubject(s1, "General"), SelectedSubject(s2, "General"))

        val viewModel =
            ImportViewModel(
                repository = mockRepository,
                parser = JsonScheduleParser(),
                context = null,
                settingsRepository = fakeSettingsRepository,
                defaultDispatcher = queuedDispatcher,
            )
        val stateFlow = getUiStateFlow(viewModel)
        stateFlow.value =
            ImportUiState.Selection(
                schema = ScheduleJsonSchema(subjects = listOf(s1, s2)),
                selectedSubjects = targets.toSet(),
                selectedFile = ImportFile("test_file", "Test"),
                conflictStatus = ConflictStatus.Valid,
            )

        // Start a pending conflict calculation job via empty-target no-op or toggle, then bulk-deselect to empty
        viewModel.toggleAllSubjects(emptyList())
        assertEquals(targets.toSet(), (viewModel.uiState.value as ImportUiState.Selection).selectedSubjects)
        val activeJob = getConflictJob(viewModel)
        assertTrue(activeJob?.isActive == true)

        viewModel.toggleAllSubjects(targets)
        assertTrue(activeJob?.isCancelled == true)
        val afterBulkClear = viewModel.uiState.value as ImportUiState.Selection
        assertTrue(afterBulkClear.selectedSubjects.isEmpty())
        assertEquals(ConflictStatus.None, afterBulkClear.conflictStatus)

        queuedDispatcher.runPending()
        assertEquals(ConflictStatus.None, (viewModel.uiState.value as ImportUiState.Selection).conflictStatus)
    }

    @Test
    fun confirmImport_cancelsActiveConflictCalculationJob() =
        runTest(testDispatcher) {
            val queuedDispatcher = QueueingDispatcher()
            val recordingSettings = RecordingSettingsRepositoryForImport()
            val viewModel =
                ImportViewModel(
                    repository = mockRepository,
                    parser = JsonScheduleParser(),
                    context = null,
                    settingsRepository = recordingSettings,
                    defaultDispatcher = queuedDispatcher,
                )
            val stateFlow = getUiStateFlow(viewModel)
            stateFlow.value =
                ImportUiState.Selection(
                    schema = sampleSchema.copy(semester = 1),
                    selectedSubjects = emptySet(),
                    selectedFile =
                        ImportFile(
                            id = "custom_import.json",
                            title = "Custom",
                            sourceType = ImportSourceType.CUSTOM,
                        ),
                )

            viewModel.toggleSubjectSelection(subject1, "1º A")
            val pendingJob = getConflictJob(viewModel)
            assertTrue(pendingJob?.isActive == true)

            viewModel.confirmImport()
            assertTrue(pendingJob?.isCancelled == true)

            advanceUntilIdle()
            queuedDispatcher.runPending()
            assertTrue(viewModel.uiState.value is ImportUiState.Success)
        }

    @Test
    fun conflictCheck_detectsLabOnlyConflict() =
        runTest(testDispatcher) {
            val labOverlapSlot =
                com.marcoslorcar.clementime.data.importing.model.JsonTimeSlot(
                    dayOfWeek = "WEDNESDAY",
                    startTime = "15:00",
                    endTime = "17:00",
                    groupName = "L1",
                    entryType = "LAB",
                )
            val s1 =
                JsonSubject(
                    code = "LAB1",
                    name = "Lab Subject 1",
                    labVariants = mapOf("L1" to listOf(labOverlapSlot)),
                )
            val s2 =
                JsonSubject(
                    code = "LAB2",
                    name = "Lab Subject 2",
                    labVariants = mapOf("L1" to listOf(labOverlapSlot)),
                )
            val viewModel =
                ImportViewModel(
                    repository = mockRepository,
                    parser = JsonScheduleParser(),
                    context = null,
                    settingsRepository = fakeSettingsRepository,
                    defaultDispatcher = testDispatcher,
                )
            val stateFlow = getUiStateFlow(viewModel)
            stateFlow.value =
                ImportUiState.Selection(
                    schema = ScheduleJsonSchema(subjects = listOf(s1, s2)),
                    selectedSubjects = emptySet(),
                    selectedFile = ImportFile("test_file", "Test"),
                )

            viewModel.toggleAllSubjects(listOf(SelectedSubject(s1, "General"), SelectedSubject(s2, "General")))
            advanceUntilIdle()

            val state = viewModel.uiState.value as ImportUiState.Selection
            assertTrue(state.conflictStatus is ConflictStatus.Conflict)
            val conflict = state.conflictStatus as ConflictStatus.Conflict
            assertTrue(conflict.detail.theoryOverlaps.isEmpty())
            assertFalse(conflict.detail.hasLabCombinationWithZeroOverlaps)
            assertTrue(conflict.detail.labOverlappingSlotIds.isNotEmpty())
        }

    @Test
    fun benchmark_toggleLatencyAt1000CombinationCap() {
        val days = listOf("MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY")
        val heavySubjects =
            (0 until 6).map { subjectIndex ->
                val theoryDay = days[subjectIndex % days.size]
                val theoryStartHour = 8 + (subjectIndex % 2) * 2
                val labVariants =
                    (1..4).associate { variantIndex ->
                        val labDay = days[(subjectIndex + variantIndex) % days.size]
                        val labStartHour = 12 + variantIndex * 2
                        "L$variantIndex" to
                            listOf(
                                com.marcoslorcar.clementime.data.importing.model.JsonTimeSlot(
                                    dayOfWeek = labDay,
                                    startTime = "%02d:00".format(java.util.Locale.US, labStartHour),
                                    endTime = "%02d:30".format(java.util.Locale.US, labStartHour + 1),
                                    groupName = "L$variantIndex",
                                    entryType = "LAB",
                                )
                            )
                    }
                JsonSubject(
                    code = "SUB$subjectIndex",
                    name = "Subject $subjectIndex",
                    theorySlots =
                        listOf(
                            com.marcoslorcar.clementime.data.importing.model.JsonTimeSlot(
                                dayOfWeek = theoryDay,
                                startTime = "%02d:00".format(java.util.Locale.US, theoryStartHour),
                                endTime = "%02d:30".format(java.util.Locale.US, theoryStartHour + 1),
                                entryType = "THEORY",
                            )
                        ),
                    labVariants = labVariants,
                )
            }
        val selectedHeavy = heavySubjects.map { SelectedSubject(it, "1º A") }

        val computationDispatcher = StandardTestDispatcher()
        val viewModel =
            ImportViewModel(
                repository = mockRepository,
                parser = JsonScheduleParser(),
                context = null,
                settingsRepository = fakeSettingsRepository,
                defaultDispatcher = computationDispatcher,
            )
        val stateFlow = getUiStateFlow(viewModel)
        stateFlow.value =
            ImportUiState.Selection(
                schema = ScheduleJsonSchema(subjects = heavySubjects),
                selectedSubjects = selectedHeavy.dropLast(1).toSet(),
                selectedFile = ImportFile("bench_file", "Benchmark"),
            )

        val calcMethod =
            ImportViewModel::class
                .java
                .getDeclaredMethod(
                    "calculateConflictStatus",
                    Set::class.java,
                    List::class.java,
                )
        calcMethod.isAccessible = true

        // Warmup
        repeat(3) {
            calcMethod.invoke(
                viewModel,
                selectedHeavy.toSet(),
                emptyList<com.marcoslorcar.clementime.data.SubjectWithSlots>(),
            )
            viewModel.toggleSubjectSelection(heavySubjects.last(), "1º A")
            viewModel.toggleSubjectSelection(heavySubjects.last(), "1º A")
        }
        computationDispatcher.scheduler.advanceUntilIdle()

        // Measure synchronous calculateConflictStatus baseline
        val syncBaselineTimesNs = LongArray(10)
        var expectedStatus: ConflictStatus = ConflictStatus.None
        for (i in syncBaselineTimesNs.indices) {
            val start = System.nanoTime()
            expectedStatus =
                calcMethod.invoke(
                    viewModel,
                    selectedHeavy.toSet(),
                    emptyList<com.marcoslorcar.clementime.data.SubjectWithSlots>(),
                ) as ConflictStatus
            syncBaselineTimesNs[i] = System.nanoTime() - start
        }

        // Measure post-fix main-thread toggleSubjectSelection
        val toggleSingleTimesNs = LongArray(10)
        for (i in toggleSingleTimesNs.indices) {
            stateFlow.value =
                (stateFlow.value as ImportUiState.Selection).copy(
                    selectedSubjects = selectedHeavy.dropLast(1).toSet(),
                    conflictStatus = ConflictStatus.None,
                )
            val start = System.nanoTime()
            viewModel.toggleSubjectSelection(heavySubjects.last(), "1º A")
            toggleSingleTimesNs[i] = System.nanoTime() - start
            assertEquals(ConflictStatus.None, (viewModel.uiState.value as ImportUiState.Selection).conflictStatus)
        }

        // Measure post-fix main-thread toggleAllSubjects
        val toggleAllTimesNs = LongArray(10)
        for (i in toggleAllTimesNs.indices) {
            stateFlow.value =
                (stateFlow.value as ImportUiState.Selection).copy(
                    selectedSubjects = emptySet(),
                    conflictStatus = ConflictStatus.None,
                )
            val start = System.nanoTime()
            viewModel.toggleAllSubjects(selectedHeavy)
            toggleAllTimesNs[i] = System.nanoTime() - start
            assertEquals(ConflictStatus.None, (viewModel.uiState.value as ImportUiState.Selection).conflictStatus)
        }

        // Advance background dispatcher and verify exact parity with synchronous baseline
        computationDispatcher.scheduler.advanceUntilIdle()
        assertEquals(expectedStatus, (viewModel.uiState.value as ImportUiState.Selection).conflictStatus)

        syncBaselineTimesNs.sort()
        toggleSingleTimesNs.sort()
        toggleAllTimesNs.sort()
        val medianSyncMs = syncBaselineTimesNs[syncBaselineTimesNs.size / 2] / 1_000_000.0
        val medianSingleMs = toggleSingleTimesNs[toggleSingleTimesNs.size / 2] / 1_000_000.0
        val medianAllMs = toggleAllTimesNs[toggleAllTimesNs.size / 2] / 1_000_000.0
        println(
            "BENCHMARK_POSTFIX syncBaseline=%.3f ms, toggleSubjectSelection=%.3f ms, toggleAllSubjects=%.3f ms"
                .format(java.util.Locale.US, medianSyncMs, medianSingleMs, medianAllMs)
        )
        assertTrue(
            "Expected main-thread toggleSubjectSelection ($medianSingleMs ms) to be much faster than sync baseline ($medianSyncMs ms)",
            medianSingleMs < medianSyncMs,
        )
        assertTrue(
            "Expected main-thread toggleAllSubjects ($medianAllMs ms) to be much faster than sync baseline ($medianSyncMs ms)",
            medianAllMs < medianSyncMs,
        )
    }

    @Test
    fun calculateConflictStatus_usesSingleSolutionLimitAndAbortsWhenCancelled() {
        val days = listOf("MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY")
        // 6 subjects x 5 non-overlapping lab variants = 15,625 conflict-free combinations.
        // maxSolutions = 1 exits after 7 DFS nodes + 1 materialization, whereas maxSolutions = 1000
        // collects and materializes 1,000 full ScheduleSolutions.
        val multiVariantSubjects =
            (0 until 6).map { subjectIndex ->
                val day = days[subjectIndex % days.size]
                val baseHour = if (subjectIndex < 5) 8 else 14
                val labVariants =
                    (0 until 5).associate { variantIndex ->
                        "L${variantIndex + 1}" to
                            listOf(
                                com.marcoslorcar.clementime.data.importing.model.JsonTimeSlot(
                                    dayOfWeek = day,
                                    startTime = "%02d:00".format(java.util.Locale.US, baseHour + variantIndex),
                                    endTime = "%02d:45".format(java.util.Locale.US, baseHour + variantIndex),
                                    groupName = "L${variantIndex + 1}",
                                    entryType = "LAB",
                                )
                            )
                    }
                JsonSubject(
                    code = "MV$subjectIndex",
                    name = "MultiVariant $subjectIndex",
                    labVariants = labVariants,
                )
            }
        val selected = multiVariantSubjects.map { SelectedSubject(it, "1º A") }.toSet()
        val parser = JsonScheduleParser()
        val viewModel =
            ImportViewModel(
                repository = mockRepository,
                parser = parser,
                context = null,
                settingsRepository = fakeSettingsRepository,
                defaultDispatcher = testDispatcher,
            )

        // Cooperative cancellation returns ConflictStatus.None immediately.
        assertEquals(
            ConflictStatus.None,
            viewModel.calculateConflictStatus(selected, emptyList()) { true },
        )

        // Build equivalent SubjectWithSlots for direct 1,000-solution baseline comparison.
        var slotId = 1L
        val subjectsWithSlots = selected.mapIndexed { index, selectedSubject ->
            val jsonSubject = selectedSubject.subject
            val semester = jsonSubject.semester ?: 1
            val subjectId = (jsonSubject.code + semester).hashCode().toLong()
            val subject =
                com.marcoslorcar.clementime.data.Subject(
                    id = subjectId,
                    code = jsonSubject.code,
                    name = jsonSubject.name,
                    color = index,
                    isActive = true,
                    semester = semester,
                )
            val slots = with(parser) { jsonSubject.toClassSlots(subjectId) { slotId++ } }
            com.marcoslorcar.clementime.data.SubjectWithSlots(subject, slots)
        }

        var checksImport = 0
        val importStatus =
            viewModel.calculateConflictStatus(selected, emptyList()) {
                checksImport++
                false
            }
        var checksFull1000 = 0
        val fullSolutions =
            com.marcoslorcar.clementime.utils.ConflictSolver.findSolutions(
                subjects = subjectsWithSlots,
                maxSolutions = com.marcoslorcar.clementime.utils.ConflictSolver.DEFAULT_MAX_SOLUTIONS,
                isCancelled = {
                    checksFull1000++
                    false
                },
            )

        assertEquals(1000, fullSolutions.size)
        assertEquals(0, fullSolutions.first().overlapsCount)
        assertEquals(ConflictStatus.Valid, importStatus)
        assertTrue(
            "Expected ImportViewModel.calculateConflictStatus ($checksImport checks) to visit at least 20x fewer DFS checks than 1000-solution solve ($checksFull1000 checks)",
            checksImport * 20 < checksFull1000,
        )
    }

    @Test
    fun parseCustomScheduleFile_readsOnIoDispatcherAndParsesOnDefaultDispatcher() {
        val tempFile = Files.createTempFile("clementime_custom_import", ".json").toFile()
        val mainDispatcher = newNamedSingleThreadDispatcher("test-main-import")
        val ioDelegate = newNamedSingleThreadDispatcher("test-io-import")
        val defaultDelegate = newNamedSingleThreadDispatcher("test-default-import")
        val ioTracker = TrackingDispatcher(ioDelegate)
        val defaultTracker = TrackingDispatcher(defaultDelegate)
        try {
            tempFile.writeText("""{"title":"Custom File","subjects":[{"code":"SO","name":"Sistemas"}]}""")
            runBlocking(mainDispatcher) {
                val repo =
                    ImportRepository(
                        dao = FakeScheduleDao(),
                        ioDispatcher = ioTracker,
                        defaultDispatcher = defaultTracker,
                    )
                val viewModel =
                    ImportViewModel(
                        repository = repo,
                        parser = JsonScheduleParser(),
                        context = null,
                        settingsRepository = fakeSettingsRepository,
                        ioDispatcher = ioTracker,
                        defaultDispatcher = defaultTracker,
                    )

                val result = viewModel.parseCustomScheduleFile(tempFile.absolutePath)

                assertTrue(result.isSuccess)
                assertEquals("Custom File", result.getOrThrow().title)
                assertEquals(1, ioTracker.dispatchCount.get())
                assertEquals(1, defaultTracker.dispatchCount.get())
                assertEquals(listOf("test-io-import"), ioTracker.executedThreadNames)
                assertEquals(listOf("test-default-import"), defaultTracker.executedThreadNames)
                assertTrue(Thread.currentThread().name.startsWith("test-main-import"))
            }
        } finally {
            mainDispatcher.close()
            ioDelegate.close()
            defaultDelegate.close()
            tempFile.delete()
        }
    }

    @Test
    fun computeRemoteSubjectHashesForSemester_dispatchesHashingOffMainThread() {
        val mainDispatcher = newNamedSingleThreadDispatcher("test-main-hash")
        val ioDelegate = newNamedSingleThreadDispatcher("test-io-hash")
        val defaultDelegate = newNamedSingleThreadDispatcher("test-default-hash")
        val ioTracker = TrackingDispatcher(ioDelegate)
        val defaultTracker = TrackingDispatcher(defaultDelegate)
        try {
            runBlocking(mainDispatcher) {
                val activeSubject =
                    com.marcoslorcar.clementime.data.Subject(
                        id = 1L,
                        code = "SO",
                        name = "Sistemas Operativos",
                        color = 0,
                        courseGroup = "1A",
                        isActive = true,
                        semester = 1,
                    )
                val activeSubjects =
                    listOf(com.marcoslorcar.clementime.data.SubjectWithSlots(activeSubject, emptyList()))
                val dao = FakeScheduleDao(initialSubjects = activeSubjects)
                val repo =
                    ImportRepository(
                        dao = dao,
                        ioDispatcher = ioTracker,
                        defaultDispatcher = defaultTracker,
                    )
                val viewModel =
                    ImportViewModel(
                        repository = repo,
                        parser = JsonScheduleParser(),
                        context = null,
                        settingsRepository = fakeSettingsRepository,
                        ioDispatcher = ioTracker,
                        defaultDispatcher = defaultTracker,
                    )
                val cachedSlots =
                    listOf(
                        JsonFlatSlot(
                            grupo = "1A",
                            cuatrimestre = "1C",
                            dia = "Lunes",
                            horaInicio = "09:00",
                            horaFin = "11:00",
                            asignatura = "Sistemas Operativos",
                            codigo = "SO",
                            tipo = "teoría",
                        )
                    )

                val hashes =
                    viewModel.computeRemoteSubjectHashesForSemester(
                        semester = 1,
                        cachedSlots = cachedSlots,
                        activeSubjects = activeSubjects,
                    )

                assertTrue(hashes.isNotEmpty())
                assertEquals(0, ioTracker.dispatchCount.get())
                assertEquals(1, defaultTracker.dispatchCount.get())
                assertEquals(listOf("test-default-hash"), defaultTracker.executedThreadNames)
                assertTrue(Thread.currentThread().name.startsWith("test-main-hash"))
            }
        } finally {
            mainDispatcher.close()
            ioDelegate.close()
            defaultDelegate.close()
        }
    }

    @Test
    fun mapCatalogToImportFiles_preservesExamEntryAndEffectiveBaseUrl() {
        val viewModel = ImportViewModel(mockRepository, JsonScheduleParser(), null, fakeSettingsRepository)
        val examsEntry = ExamsCatalogEntry("university/faculty/exams.json", "abc123", "2099-12-01")
        val catalog =
            ScheduleCatalog(
                universities =
                    listOf(
                        UniversityCatalogEntry(
                            id = "university",
                            name = "University",
                            faculties =
                                listOf(
                                    FacultyCatalogEntry(
                                        id = "faculty",
                                        name = "Faculty",
                                        terms =
                                            listOf(
                                                TermCatalogEntry(
                                                    id = "1C",
                                                    name = "Semester 1",
                                                    path = "university/faculty/1C.json",
                                                    hash = "term-hash",
                                                )
                                            ),
                                        exams = examsEntry,
                                    )
                                ),
                        )
                    )
            )

        val mapped =
            viewModel.mapCatalogToImportFiles(
                effectiveBaseUrl = "https://example.test/dist",
                catalog = catalog,
                cacheMetadata = emptyList(),
                cachedScheduleIds = emptySet(),
            )

        val file = mapped.single()
        assertEquals(examsEntry, file.examsEntry)
        assertEquals("https://example.test/dist", file.effectiveBaseUrl)
        assertFalse(file.isOfflineFallback)
        assertFalse(file.isLegacyFallback)

        val legacyMapped =
            viewModel.mapCatalogToImportFiles(
                effectiveBaseUrl = "https://example.test/dist",
                catalog = catalog,
                cacheMetadata = emptyList(),
                cachedScheduleIds = emptySet(),
                isLegacyFallback = true,
            )
        assertTrue(legacyMapped.single().isLegacyFallback)
    }

    @Test
    fun mapOfflineCacheToImportFiles_setsOfflineFallbackAndClearsExamMetadata() {
        val viewModel = ImportViewModel(mockRepository, JsonScheduleParser(), null, fakeSettingsRepository)
        val metadata =
            listOf(
                CacheMetadata(
                    id = "university_faculty_1C",
                    title = "Semester 1",
                    description = null,
                    remotePath = "https://example.test/dist/university/faculty/1C.json",
                    lastUsed = 1_000L,
                    hash = "term-hash",
                    universityId = "university",
                    universityName = "University",
                    facultyId = "faculty",
                    facultyName = "Faculty",
                    termId = "1C",
                )
            )

        val mapped =
            viewModel.mapOfflineCacheToImportFiles(
                cacheMetadata = metadata,
                cachedScheduleIds = setOf("university_faculty_1C"),
                activeUniId = "university",
                activeFacId = "faculty",
            )

        val file = mapped.single()
        assertTrue(file.isOfflineFallback)
        assertEquals(null, file.examsEntry)
        assertEquals(null, file.effectiveBaseUrl)
    }

    @Test
    fun confirmImport_reusesCatalogExamsMetadataAndExamCacheAcrossColdWarmAndOfflineImports() =
        runTest(testDispatcher) {
            val cacheDir = Files.createTempDirectory("import_vm_exam_cache").toFile()
            try {
                val dao = FakeScheduleDao()
                val settings = SettingsRepository(InMemoryPreferences())
                val secondExam =
                    catalogExam.copy(
                        id = "ord-1c:CS102",
                        codigo = "CS102",
                        codigos = listOf("CS102"),
                        asignatura = "Algorithms",
                    )
                val api = ExamFeed(listOf(catalogExam, secondExam))
                val repository =
                    ImportRepository(
                        dao = dao,
                        apiService = api,
                        settingsRepository = settings,
                        ioDispatcher = testDispatcher,
                        defaultDispatcher = testDispatcher,
                        cacheDirOverride = cacheDir,
                    )
                val viewModel =
                    ImportViewModel(
                        repository = repository,
                        parser = JsonScheduleParser(),
                        context = null,
                        settingsRepository = settings,
                        ioDispatcher = testDispatcher,
                        defaultDispatcher = testDispatcher,
                    )
                val onlineFile =
                    ImportFile(
                        id = "university_faculty_1C",
                        title = "Semester 1",
                        sourceType = ImportSourceType.REMOTE,
                        universityId = "university",
                        universityName = "University",
                        facultyId = "faculty",
                        facultyName = "Faculty",
                        termId = "1C",
                        examsEntry = api.entry,
                        effectiveBaseUrl = "https://example.test/dist",
                        isOfflineFallback = false,
                    )

                fun remoteSelection(code: String, name: String): SelectedSubject {
                    val schema =
                        ScheduleJsonSchema(
                                semester = 1,
                                subjects = listOf(JsonSubject(code = code, name = name, semester = 1)),
                            )
                            .withRemoteFaculty(onlineFile)
                    return SelectedSubject(schema.subjects.single(), "1º A")
                }

                // 1. Cold online import: 0 catalog requests + 1 exams.json download.
                val stateFlow = getUiStateFlow(viewModel)
                stateFlow.value =
                    ImportUiState.Selection(
                        schema = ScheduleJsonSchema(semester = 1),
                        selectedSubjects = setOf(remoteSelection("CS101-ALT", "Programming")),
                        selectedFile = onlineFile,
                    )
                viewModel.confirmImport()
                advanceUntilIdle()
                assertTrue(viewModel.uiState.value is ImportUiState.Success)
                assertEquals(0, api.requestedCatalogUrls.size)
                assertEquals(1, api.requestedFiles.size)
                assertEquals(1, dao.getRemoteExams().size)

                // 2. Warm repeat import: 0 catalog requests + 0 exams.json downloads.
                stateFlow.value =
                    ImportUiState.Selection(
                        schema = ScheduleJsonSchema(semester = 1),
                        selectedSubjects = setOf(remoteSelection("CS102", "Algorithms")),
                        selectedFile = onlineFile,
                    )
                viewModel.confirmImport()
                advanceUntilIdle()
                assertTrue(viewModel.uiState.value is ImportUiState.Success)
                assertEquals(0, api.requestedCatalogUrls.size)
                assertEquals(1, api.requestedFiles.size)
                assertEquals(2, dao.getRemoteExams().size)

                // 3. Offline cached import without cached exams: 0 requests and marks needsSync.
                cacheDir.listFiles()?.forEach { it.delete() }
                api.catalogAvailable = false
                api.body = null
                val offlineFile =
                    onlineFile.copy(
                        isCached = true,
                        examsEntry = null,
                        effectiveBaseUrl = null,
                        isOfflineFallback = true,
                    )
                stateFlow.value =
                    ImportUiState.Selection(
                        schema = ScheduleJsonSchema(semester = 1),
                        selectedSubjects = setOf(remoteSelection("CS101-ALT", "Programming")),
                        selectedFile = offlineFile,
                    )
                viewModel.confirmImport()
                advanceUntilIdle()
                assertTrue(viewModel.uiState.value is ImportUiState.Success)
                assertEquals(0, api.requestedCatalogUrls.size)
                assertEquals(1, api.requestedFiles.size)
                assertTrue(settings.examsImportNeedsSyncFlow.first())
            } finally {
                cacheDir.deleteRecursively()
            }
        }

    @Test
    fun loadExistingActiveSubjects_batchesSingleRoomQueryAndPreservesCandidateOrder() =
        runTest(testDispatcher) {
            val s1B = com.marcoslorcar.clementime.data.Subject(1L, "Z1", "Zeta", 0, isActive = true, semester = 1)
            val s1A = com.marcoslorcar.clementime.data.Subject(2L, "A1", "Alpha", 0, isActive = true, semester = 1)
            val s1Off = com.marcoslorcar.clementime.data.Subject(3L, "O1", "Off", 0, isActive = false, semester = 1)
            val s2 = com.marcoslorcar.clementime.data.Subject(4L, "S2", "Sub 2", 0, isActive = true, semester = 2)
            val s3 = com.marcoslorcar.clementime.data.Subject(5L, "S3", "Sub 3", 0, isActive = true, semester = 3)
            val dao =
                FakeScheduleDao(
                    initialSubjects =
                        listOf(s1B, s1A, s1Off, s2, s3).map {
                            com.marcoslorcar.clementime.data.SubjectWithSlots(it, emptyList())
                        }
                )
            val viewModel =
                ImportViewModel(
                    repository = ImportRepository(dao = dao, ioDispatcher = testDispatcher),
                    parser = JsonScheduleParser(),
                    context = null,
                    settingsRepository = fakeSettingsRepository,
                    ioDispatcher = testDispatcher,
                    defaultDispatcher = testDispatcher,
                )

            val loaded =
                viewModel.loadExistingActiveSubjects(candidateSemesters = listOf(3, 1), isSwitchingFaculty = false)

            assertEquals(1, dao.getAllActiveSubjectsWithSlotsCallCount)
            assertEquals(0, dao.getActiveSubjectsWithSlotsBySemesterCallCount)
            assertEquals(listOf("Sub 3", "Alpha", "Zeta"), loaded.map { it.subject.name })

            assertTrue(
                viewModel
                    .loadExistingActiveSubjects(candidateSemesters = listOf(1, 2), isSwitchingFaculty = true)
                    .isEmpty()
            )
            assertTrue(
                viewModel
                    .loadExistingActiveSubjects(candidateSemesters = emptyList(), isSwitchingFaculty = false)
                    .isEmpty()
            )
            assertEquals(1, dao.getAllActiveSubjectsWithSlotsCallCount)
            assertEquals(0, dao.getActiveSubjectsWithSlotsBySemesterCallCount)
        }

    @Test
    fun persistRemoteImportHashes_hoistsCacheReadBatchesRoomAndWritesOnce() =
        runTest(testDispatcher) {
            val s1 =
                com.marcoslorcar.clementime.data.Subject(
                    1L,
                    "SO",
                    "Sistemas Operativos",
                    0,
                    courseGroup = "1A",
                    isActive = true,
                    semester = 1,
                )
            val s2 =
                com.marcoslorcar.clementime.data.Subject(
                    2L,
                    "RED",
                    "Redes",
                    0,
                    courseGroup = "1A",
                    isActive = true,
                    semester = 2,
                )
            val dao =
                FakeScheduleDao(
                    initialSubjects =
                        listOf(
                            com.marcoslorcar.clementime.data.SubjectWithSlots(s1, emptyList()),
                            com.marcoslorcar.clementime.data.SubjectWithSlots(s2, emptyList()),
                        )
                )
            val store = InMemoryPreferences()
            val settings = SettingsRepository(store)
            settings.setLastRemoteSubjectHashes(1, mapOf("EXISTING" to "keep-me"))
            val updatesBefore = store.updateCount

            val viewModel =
                ImportViewModel(
                    repository = ImportRepository(dao = dao, ioDispatcher = testDispatcher),
                    parser = JsonScheduleParser(),
                    context = null,
                    settingsRepository = settings,
                    ioDispatcher = testDispatcher,
                    defaultDispatcher = testDispatcher,
                )
            val sharedSlots =
                listOf(
                    JsonFlatSlot(
                        grupo = "1A",
                        cuatrimestre = "1C",
                        dia = "Lunes",
                        horaInicio = "09:00",
                        horaFin = "11:00",
                        asignatura = "Sistemas Operativos",
                        codigo = "SO",
                        tipo = "teoría",
                    ),
                    JsonFlatSlot(
                        grupo = "1A",
                        cuatrimestre = "2C",
                        dia = "Martes",
                        horaInicio = "10:00",
                        horaFin = "12:00",
                        asignatura = "Redes",
                        codigo = "RED",
                        tipo = "teoría",
                    ),
                )

            var byIdCalls = 0
            var fallbackCalls = 0
            val (scheduleHashes, subjectHashes) =
                viewModel.collectRemoteImportHashes(
                    targetSemesters = listOf(1, 2, 3),
                    remoteHash = "remote-hash-multi",
                    includeSubjectHashes = true,
                    loadCachedSlotsById = {
                        byIdCalls++
                        sharedSlots
                    },
                    loadCachedSlotsForSemester = {
                        fallbackCalls++
                        emptyList()
                    },
                )
            settings.commitImportSettings(
                scheduleHashesBySemester = scheduleHashes,
                subjectHashesBySemester = subjectHashes,
            )

            assertEquals(1, byIdCalls)
            assertEquals(0, fallbackCalls)
            assertEquals(1, dao.getAllActiveSubjectsWithSlotsCallCount)
            assertEquals(0, dao.getActiveSubjectsWithSlotsBySemesterCallCount)
            assertEquals(1, store.updateCount - updatesBefore)

            assertEquals("remote-hash-multi", settings.getLastKnownScheduleHashFlow(1).first())
            assertEquals("remote-hash-multi", settings.getLastKnownScheduleHashFlow(2).first())
            assertEquals("remote-hash-multi", settings.getLastKnownScheduleHashFlow(3).first())
            val sem1Hashes = settings.getLastRemoteSubjectHashesFlow(1).first()
            assertEquals("keep-me", sem1Hashes["EXISTING"])
            assertTrue(sem1Hashes.size > 1)
            assertTrue(settings.getLastRemoteSubjectHashesFlow(2).first().isNotEmpty())
            assertTrue(settings.getLastRemoteSubjectHashesFlow(3).first().isEmpty())
        }

    @Test
    fun persistRemoteImportHashes_fallsBackPerSemesterWhenByIdEmptyAndStillBatchesRoomAndDataStore() =
        runTest(testDispatcher) {
            val s1 =
                com.marcoslorcar.clementime.data.Subject(
                    1L,
                    "SO",
                    "Sistemas Operativos",
                    0,
                    courseGroup = "1A",
                    isActive = true,
                    semester = 1,
                )
            val s2 =
                com.marcoslorcar.clementime.data.Subject(
                    2L,
                    "RED",
                    "Redes",
                    0,
                    courseGroup = "1A",
                    isActive = true,
                    semester = 2,
                )
            val dao =
                FakeScheduleDao(
                    initialSubjects =
                        listOf(
                            com.marcoslorcar.clementime.data.SubjectWithSlots(s1, emptyList()),
                            com.marcoslorcar.clementime.data.SubjectWithSlots(s2, emptyList()),
                        )
                )
            val store = InMemoryPreferences()
            val settings = SettingsRepository(store)
            val viewModel =
                ImportViewModel(
                    repository = ImportRepository(dao = dao, ioDispatcher = testDispatcher),
                    parser = JsonScheduleParser(),
                    context = null,
                    settingsRepository = settings,
                    ioDispatcher = testDispatcher,
                    defaultDispatcher = testDispatcher,
                )

            var byIdCalls = 0
            val fallbackSemesters = mutableListOf<Int>()
            val (scheduleHashes, subjectHashes) =
                viewModel.collectRemoteImportHashes(
                    targetSemesters = listOf(1, 2),
                    remoteHash = "hash-fallback",
                    includeSubjectHashes = true,
                    loadCachedSlotsById = {
                        byIdCalls++
                        emptyList()
                    },
                    loadCachedSlotsForSemester = { sem ->
                        fallbackSemesters.add(sem)
                        if (sem == 1) {
                            listOf(
                                JsonFlatSlot(
                                    grupo = "1A",
                                    cuatrimestre = "1C",
                                    dia = "Lunes",
                                    horaInicio = "09:00",
                                    horaFin = "11:00",
                                    asignatura = "Sistemas Operativos",
                                    codigo = "SO",
                                    tipo = "teoría",
                                )
                            )
                        } else {
                            listOf(
                                JsonFlatSlot(
                                    grupo = "1A",
                                    cuatrimestre = "2C",
                                    dia = "Martes",
                                    horaInicio = "10:00",
                                    horaFin = "12:00",
                                    asignatura = "Redes",
                                    codigo = "RED",
                                    tipo = "teoría",
                                )
                            )
                        }
                    },
                )
            settings.commitImportSettings(
                scheduleHashesBySemester = scheduleHashes,
                subjectHashesBySemester = subjectHashes,
            )

            assertEquals(1, byIdCalls)
            assertEquals(listOf(1, 2), fallbackSemesters)
            assertEquals(1, dao.getAllActiveSubjectsWithSlotsCallCount)
            assertEquals(0, dao.getActiveSubjectsWithSlotsBySemesterCallCount)
            assertEquals(1, store.updateCount)
            assertTrue(settings.getLastRemoteSubjectHashesFlow(1).first().isNotEmpty())
            assertTrue(settings.getLastRemoteSubjectHashesFlow(2).first().isNotEmpty())
        }

    @Test
    fun persistRemoteImportHashes_skipsCacheRoomAndDataStoreWhenContextNullOrNoUpdates() =
        runTest(testDispatcher) {
            val dao = FakeScheduleDao()
            val store = InMemoryPreferences()
            val settings = SettingsRepository(store)
            val viewModel =
                ImportViewModel(
                    repository = ImportRepository(dao = dao, ioDispatcher = testDispatcher),
                    parser = JsonScheduleParser(),
                    context = null,
                    settingsRepository = settings,
                    ioDispatcher = testDispatcher,
                    defaultDispatcher = testDispatcher,
                )

            var cacheCalls = 0
            val (emptySched, emptySubj) =
                viewModel.collectRemoteImportHashes(
                    targetSemesters = listOf(1, 2),
                    remoteHash = "   ",
                    includeSubjectHashes = false,
                    loadCachedSlotsById = {
                        cacheCalls++
                        emptyList()
                    },
                    loadCachedSlotsForSemester = {
                        cacheCalls++
                        emptyList()
                    },
                )
            settings.commitImportSettings(
                scheduleHashesBySemester = emptySched,
                subjectHashesBySemester = emptySubj,
            )

            assertEquals(0, cacheCalls)
            assertEquals(0, dao.getAllActiveSubjectsWithSlotsCallCount)
            assertEquals(0, store.updateCount)

            val (hashOnlySched, hashOnlySubj) =
                viewModel.collectRemoteImportHashes(
                    targetSemesters = listOf(1, 2),
                    remoteHash = "hash-only",
                    includeSubjectHashes = false,
                    loadCachedSlotsById = {
                        cacheCalls++
                        emptyList()
                    },
                    loadCachedSlotsForSemester = {
                        cacheCalls++
                        emptyList()
                    },
                )
            settings.commitImportSettings(
                scheduleHashesBySemester = hashOnlySched,
                subjectHashesBySemester = hashOnlySubj,
            )

            assertEquals(0, cacheCalls)
            assertEquals(0, dao.getAllActiveSubjectsWithSlotsCallCount)
            assertEquals(1, store.updateCount)
            assertEquals("hash-only", settings.getLastKnownScheduleHashFlow(1).first())
            assertEquals("hash-only", settings.getLastKnownScheduleHashFlow(2).first())
        }

    @Test
    fun confirmImport_multiSemesterRemoteImportPersistsAllScheduleHashesInSingleEdit() =
        runTest(testDispatcher) {
            val store = InMemoryPreferences()
            val recordingSettings = RecordingSettingsRepositoryForImport(store)
            val viewModel = ImportViewModel(mockRepository, JsonScheduleParser(), null, recordingSettings)

            val sub1 = JsonSubject(code = "P1", name = "Period 1", semester = 1)
            val sub2 = JsonSubject(code = "P2", name = "Period 2", semester = 2)
            val sub3 = JsonSubject(code = "P3", name = "Period 3", semester = 3)
            val stateFlow = getUiStateFlow(viewModel)
            stateFlow.value =
                ImportUiState.Selection(
                    schema = ScheduleJsonSchema(title = "Full Year", subjects = listOf(sub1, sub2, sub3)),
                    selectedSubjects =
                        setOf(
                            SelectedSubject(sub1, "General"),
                            SelectedSubject(sub2, "General"),
                            SelectedSubject(sub3, "General"),
                        ),
                    selectedFile =
                        ImportFile(
                            id = "uni_fac_all",
                            title = "Full Year",
                            sourceType = ImportSourceType.REMOTE,
                            remotePath = "https://example.com/fac/all.json",
                            remoteHash = "hash_all",
                            universityId = "uni",
                            facultyId = "fac",
                            facultyPeriodConfig = PeriodConfig(PeriodType.TRIMESTERS, 3),
                        ),
                )

            viewModel.confirmImport()
            advanceUntilIdle()

            assertTrue(viewModel.uiState.value is ImportUiState.Success)
            assertEquals(1, recordingSettings.saveRemoteImportHashesCount)
            assertEquals(2, store.updateCount)
            assertEquals("hash_all", recordingSettings.getLastKnownScheduleHashFlow(1).first())
            assertEquals("hash_all", recordingSettings.getLastKnownScheduleHashFlow(2).first())
            assertEquals("hash_all", recordingSettings.getLastKnownScheduleHashFlow(3).first())
        }

    private fun getUiStateFlow(viewModel: ImportViewModel): MutableStateFlow<ImportUiState> {
        val stateField = ImportViewModel::class.java.getDeclaredField("_uiState")
        stateField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return stateField.get(viewModel) as MutableStateFlow<ImportUiState>
    }

    private fun getConflictJob(viewModel: ImportViewModel): Job? {
        val jobField = ImportViewModel::class.java.getDeclaredField("conflictCalculationJob")
        jobField.isAccessible = true
        return jobField.get(viewModel) as Job?
    }

    @Test
    fun loadLibrary_readsDataStoreOnceAndStartsCatalogFetchConcurrentlyWithLocalAndCacheReads() =
        runTest(testDispatcher) {
            val backingStore = InMemoryPreferences()
            val dataStoreReads = AtomicInteger(0)
            val countingStore =
                object : DataStore<Preferences> by backingStore {
                    override val data: Flow<Preferences>
                        get() = backingStore.data.onStart { dataStoreReads.incrementAndGet() }
                }
            val settings = SettingsRepository(countingStore)
            settings.setGithubRepoBaseUrl("https://example.test/schedules/dist/")
            settings.setSelectedFaculty("uclm", "esi")

            val catalogStarted = CompletableDeferred<Unit>()
            val catalogGate = CompletableDeferred<Unit>()
            val localFilesGate = CompletableDeferred<Unit>()
            val cacheSnapshotGate = CompletableDeferred<Unit>()

            val sampleCatalog =
                ScheduleCatalog(
                    universities =
                        listOf(
                            UniversityCatalogEntry(
                                id = "uclm",
                                name = "UCLM",
                                faculties =
                                    listOf(
                                        FacultyCatalogEntry(
                                            id = "esi",
                                            name = "ESI",
                                            terms =
                                                listOf(
                                                    TermCatalogEntry(
                                                        id = "1C",
                                                        name = "Primer Cuatrimestre",
                                                        path = "uclm/esi/1C.json",
                                                        hash = "hash-1c",
                                                    )
                                                ),
                                        )
                                    ),
                            )
                        )
                )

            val api =
                FakeGitHubScheduleApiService(
                    onCatalog = {
                        catalogStarted.complete(Unit)
                        catalogGate.await()
                        Response.success(sampleCatalog)
                    }
                )
            val repository =
                ImportRepository(
                    dao = FakeScheduleDao(),
                    apiService = api,
                    ioDispatcher = testDispatcher,
                    defaultDispatcher = testDispatcher,
                )
            val viewModel =
                ImportViewModel(
                    repository = repository,
                    parser = JsonScheduleParser(),
                    context = null,
                    settingsRepository = settings,
                    ioDispatcher = testDispatcher,
                    defaultDispatcher = testDispatcher,
                )

            // Let init tooltip collector subscribe first, then reset read counter for loadLibrary().
            testDispatcher.scheduler.runCurrent()
            dataStoreReads.set(0)

            viewModel.loadLibraryInternal(
                loadLocalFiles = {
                    localFilesGate.await()
                    listOf(ImportFile(id = "custom.json", title = "My Custom Schedule", fileUri = "/tmp/custom.json"))
                },
                loadCacheSnapshot = {
                    cacheSnapshotGate.await()
                    RemoteCacheSnapshot(
                        metadata =
                            listOf(
                                CacheMetadata(
                                    id = "uclm_esi_1C",
                                    title = "Primer Cuatrimestre",
                                    description = null,
                                    remotePath = "https://example.test/schedules/dist/uclm/esi/1C.json",
                                    lastUsed = 1L,
                                    hash = "hash-1c",
                                    universityId = "uclm",
                                    facultyId = "esi",
                                    termId = "1C",
                                )
                            ),
                        cachedScheduleIds = setOf("uclm_esi_1C"),
                    )
                },
            )

            testDispatcher.scheduler.runCurrent()

            // fetchRemoteCatalog() MUST start without waiting for local file listing or cache snapshot reads.
            assertTrue(
                "Expected fetchRemoteCatalog() to start before local/cache reads finish",
                catalogStarted.isCompleted,
            )
            assertEquals("Expected loadLibrary() to perform exactly 1 DataStore read", 1, dataStoreReads.get())
            assertTrue(viewModel.uiState.value is ImportUiState.LoadingLibrary)

            catalogGate.complete(Unit)
            localFilesGate.complete(Unit)
            cacheSnapshotGate.complete(Unit)
            advanceUntilIdle()

            val state = viewModel.uiState.value as ImportUiState.Library
            assertEquals(null, state.error)
            assertEquals(2, state.files.size)
            assertEquals(ImportSourceType.REMOTE, state.files[0].sourceType)
            assertTrue(state.files[0].isCached)
            assertTrue(state.files[0].isLinkedFaculty)
            assertEquals(ImportSourceType.CUSTOM, state.files[1].sourceType)
            assertEquals("My Custom Schedule", state.files[1].title)
        }

    @Test
    fun loadLibrary_offlineFallback_preservesCachedRemoteAndLocalFilesOrderAndMessage() =
        runTest(testDispatcher) {
            val settings = inMemorySettingsRepository {
                setGithubRepoBaseUrl("https://example.test/schedules/dist/")
                setSelectedFaculty("uclm", "esi")
            }
            val api = FakeGitHubScheduleApiService(onCatalog = { throw IOException("offline") })
            val repository =
                ImportRepository(
                    dao = FakeScheduleDao(),
                    apiService = api,
                    ioDispatcher = testDispatcher,
                    defaultDispatcher = testDispatcher,
                )
            val viewModel =
                ImportViewModel(
                    repository = repository,
                    parser = JsonScheduleParser(),
                    context = null,
                    settingsRepository = settings,
                    ioDispatcher = testDispatcher,
                    defaultDispatcher = testDispatcher,
                )

            viewModel.loadLibraryInternal(
                loadLocalFiles = {
                    listOf(ImportFile(id = "local.json", title = "Local Custom", fileUri = "/tmp/local.json"))
                },
                loadCacheSnapshot = {
                    RemoteCacheSnapshot(
                        metadata =
                            listOf(
                                CacheMetadata(
                                    id = "uclm_esi_1C",
                                    title = "Cached 1C",
                                    description = null,
                                    remotePath = "https://example.test/1C.json",
                                    lastUsed = 1L,
                                    hash = "h1",
                                    universityId = "uclm",
                                    facultyId = "esi",
                                    termId = "1C",
                                )
                            ),
                        cachedScheduleIds = setOf("uclm_esi_1C"),
                    )
                },
                offlineCachedMessage = { "Offline: showing cached schedules" },
            )
            advanceUntilIdle()

            val state = viewModel.uiState.value as ImportUiState.Library
            assertEquals("Offline: showing cached schedules", state.error)
            assertEquals(listOf("uclm_esi_1C", "local.json"), state.files.map { it.id })
            assertTrue(state.files.first().isOfflineFallback)
        }

    @Test
    fun benchmark_parallelLoadLibraryWithCachedMetadata_overlapsNetworkLatencyWithLocalIo() =
        runTest(testDispatcher) {
            val distDir =
                listOf(File("schedules/dist"), File("../schedules/dist")).firstOrNull { it.isDirectory }
                    ?: error("Could not locate schedules/dist from ${File(".").absolutePath}")
            val sourceFiles =
                listOf(
                    File(distDir, "1C.json"),
                    File(distDir, "2C.json"),
                    File(distDir, "uclm/esii/1C.json"),
                    File(distDir, "uclm/esii/2C.json"),
                )
            val importsDir = Files.createTempDirectory("clementime_vm_benchmark_imports").toFile()
            val cacheDir = Files.createTempDirectory("clementime_vm_benchmark_cache").toFile()
            try {
                val repository =
                    ImportRepository(
                        dao = FakeScheduleDao(),
                        apiService =
                            FakeGitHubScheduleApiService(
                                onCatalog = {
                                    delay(150L)
                                    Response.success(ScheduleCatalog())
                                }
                            ),
                        ioDispatcher = testDispatcher,
                        defaultDispatcher = testDispatcher,
                    )

                // Seed 6 real 70-100 KB custom schedule files and warm up the metadata index.
                for (i in 0 until 6) {
                    val src = sourceFiles[i % sourceFiles.size]
                    File(importsDir, "custom_$i.json").writeText(src.readText())
                }
                assertEquals(6, repository.customImportStore.listAvailableImportFilesInDir(importsDir).size)

                val viewModel =
                    ImportViewModel(
                        repository = repository,
                        parser = JsonScheduleParser(),
                        context = null,
                        settingsRepository = fakeSettingsRepository,
                        ioDispatcher = testDispatcher,
                        defaultDispatcher = testDispatcher,
                    )

                // Simulate 100ms local disk latency + 60ms cache disk latency overlapping with 150ms network latency.
                // Sequential baseline would take 100 + 60 + 150 = 310ms; parallel load should complete in max = 150ms.
                val startVirtualMs = currentTime
                viewModel.loadLibraryInternal(
                    loadLocalFiles = {
                        delay(100L)
                        repository.customImportStore.listAvailableImportFilesInDir(importsDir)
                    },
                    loadCacheSnapshot = {
                        delay(60L)
                        repository.readRemoteCacheSnapshotInDir(cacheDir)
                    },
                )
                advanceUntilIdle()
                val elapsedVirtualMs = currentTime - startVirtualMs

                val state = viewModel.uiState.value as ImportUiState.Library
                assertEquals(6, state.files.size)
                assertEquals(150L, elapsedVirtualMs)
            } finally {
                importsDir.deleteRecursively()
                cacheDir.deleteRecursively()
            }
        }
}

private suspend fun recordingSettingsForImport(
    initialUniversityId: String = "",
    initialFacultyId: String = "",
): RecordingSettingsRepositoryForImport {
    val store = InMemoryPreferences()
    if (initialUniversityId.isNotEmpty() || initialFacultyId.isNotEmpty()) {
        SettingsRepository(store).setSelectedFaculty(initialUniversityId, initialFacultyId)
    }
    return RecordingSettingsRepositoryForImport(store)
}

private class RecordingSettingsRepositoryForImport(val store: InMemoryPreferences = InMemoryPreferences()) :
    SettingsRepository(store) {
    data class FacultyCall(
        val universityId: String,
        val facultyId: String,
        val universityName: String?,
        val facultyName: String?,
        val fcmTopicPrefix: String?,
    )

    val events = mutableListOf<String>()
    val setFacultyCalls = mutableListOf<FacultyCall>()
    var resetHashesCount = 0
    var saveRemoteImportHashesCount = 0

    override suspend fun setPeriodConfig(config: PeriodConfig) {
        super.setPeriodConfig(config)
        val saved = periodConfigFlow.first()
        events.add("setPeriodConfig:${saved.type.name}:${saved.count}")
    }

    override suspend fun setCurrentSemester(semester: Int) {
        super.setCurrentSemester(semester)
        events.add("setCurrentSemester:$semester")
    }

    override suspend fun resetScheduleHashes() {
        super.resetScheduleHashes()
        resetHashesCount++
        events.add("resetHashes")
    }

    override suspend fun setSelectedFaculty(
        universityId: String,
        facultyId: String,
        universityName: String?,
        facultyName: String?,
        fcmTopicPrefix: String?,
        resetScheduleHashes: Boolean,
    ) {
        super.setSelectedFaculty(
            universityId,
            facultyId,
            universityName,
            facultyName,
            fcmTopicPrefix,
            resetScheduleHashes,
        )
        if (resetScheduleHashes) {
            resetHashesCount++
            events.add("resetHashes")
        }
        setFacultyCalls.add(FacultyCall(universityId, facultyId, universityName, facultyName, fcmTopicPrefix))
        events.add("setFaculty:$universityId:$facultyId")
    }

    override suspend fun setLastKnownScheduleHash(semester: Int, hash: String) {
        super.setLastKnownScheduleHash(semester, hash)
        events.add("setHash:$semester:$hash")
    }

    override suspend fun saveRemoteImportHashes(
        scheduleHashesBySemester: Map<Int, String>,
        subjectHashesBySemester: Map<Int, Map<String, String>>,
    ) {
        super.saveRemoteImportHashes(scheduleHashesBySemester, subjectHashesBySemester)
        saveRemoteImportHashesCount++
        scheduleHashesBySemester.forEach { (semester, hash) ->
            if (hash.isNotBlank()) {
                events.add("setHash:$semester:$hash")
            }
        }
    }

    override suspend fun commitImportSettings(
        periodConfig: PeriodConfig?,
        currentSemester: Int?,
        wasSemesterAutoChanged: Boolean?,
        scheduleHashesBySemester: Map<Int, String>,
        subjectHashesBySemester: Map<Int, Map<String, String>>,
    ) {
        super.commitImportSettings(
            periodConfig = periodConfig,
            currentSemester = currentSemester,
            wasSemesterAutoChanged = wasSemesterAutoChanged,
            scheduleHashesBySemester = scheduleHashesBySemester,
            subjectHashesBySemester = subjectHashesBySemester,
        )
        if (periodConfig != null) {
            val saved = periodConfigFlow.first()
            events.add("setPeriodConfig:${saved.type.name}:${saved.count}")
        }
        if (currentSemester != null) {
            events.add("setCurrentSemester:$currentSemester")
        }
        val validScheduleHashes = scheduleHashesBySemester.filterValues { it.isNotBlank() }
        val validSubjectHashes = subjectHashesBySemester.filterValues { it.isNotEmpty() }
        if (validScheduleHashes.isNotEmpty() || validSubjectHashes.isNotEmpty()) {
            saveRemoteImportHashesCount++
            validScheduleHashes.forEach { (semester, hash) ->
                events.add("setHash:$semester:$hash")
            }
        }
    }
}

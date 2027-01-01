package com.marcoslorcar.clementime.ui.screens.settings

import com.marcoslorcar.clementime.data.ClassSlot
import com.marcoslorcar.clementime.data.EntryType
import com.marcoslorcar.clementime.data.PeriodConfig
import com.marcoslorcar.clementime.data.PeriodType
import com.marcoslorcar.clementime.data.SettingsRepository
import com.marcoslorcar.clementime.data.Subject
import com.marcoslorcar.clementime.data.SubjectWithSlots
import com.marcoslorcar.clementime.data.importing.model.JsonFlatSlot
import com.marcoslorcar.clementime.data.importing.parser.JsonScheduleParser
import com.marcoslorcar.clementime.data.importing.repository.ImportRepository
import com.marcoslorcar.clementime.testing.FakeScheduleDao
import com.marcoslorcar.clementime.testing.InMemoryPreferences
import com.marcoslorcar.clementime.testing.TrackingDispatcher
import com.marcoslorcar.clementime.testing.inMemorySettingsRepository
import com.marcoslorcar.clementime.testing.newNamedSingleThreadDispatcher
import com.marcoslorcar.clementime.utils.DAY_END_TIME
import com.marcoslorcar.clementime.utils.DAY_START_TIME
import com.marcoslorcar.clementime.utils.IcsExporter
import com.marcoslorcar.clementime.utils.ScheduleDiffChecker
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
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
class MoreViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var fakeSettings: SettingsRepository
    private lateinit var fakeDao: FakeScheduleDao
    private lateinit var importRepository: ImportRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        fakeSettings = inMemorySettingsRepository()
        fakeDao = FakeScheduleDao()
        importRepository = ImportRepository(dao = fakeDao)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun linkedFacultyLabel_isEmptyWhenUnlinkedAndFormattedWhenLinked() = runTest {
        val viewModel =
            MoreViewModel(
                settingsRepository = fakeSettings,
                scheduleDao = fakeDao,
                jsonScheduleParser = JsonScheduleParser(),
                importRepository = importRepository,
                context = null,
            )

        val collectJob =
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                viewModel.uiState.collect {}
            }

        advanceUntilIdle()
        assertEquals("", viewModel.uiState.value.linkedFacultyLabel)
        assertEquals(DAY_START_TIME, viewModel.uiState.value.dayStartTime)
        assertEquals(DAY_END_TIME, viewModel.uiState.value.dayEndTime)

        fakeSettings.setSelectedFaculty(
            universityId = "uclm",
            facultyId = "esi",
            universityName = "UCLM",
            facultyName = "Escuela Superior de Informática (ESI)",
        )

        advanceUntilIdle()
        assertEquals(
            "UCLM · Escuela Superior de Informática (ESI)",
            viewModel.uiState.value.linkedFacultyLabel,
        )

        collectJob.cancel()
    }

    @Test
    fun checkScheduleUpdatesNow_invokesNoFacultyLinkedWhenUnlinked() = runTest {
        val viewModel =
            MoreViewModel(
                settingsRepository = fakeSettings,
                scheduleDao = fakeDao,
                jsonScheduleParser = JsonScheduleParser(),
                importRepository = importRepository,
                context = null,
            )

        var noFacultyCalled = false
        var noUpdatesCalled = false

        viewModel.checkScheduleUpdatesNow(
            onNoUpdatesFound = { noUpdatesCalled = true },
            onNoFacultyLinked = { noFacultyCalled = true },
        )
        advanceUntilIdle()

        assertTrue(noFacultyCalled)
        assertFalse(noUpdatesCalled)
        assertFalse(viewModel.uiState.value.isCheckingUpdates)
    }

    @Test
    fun setPeriodConfig_updatesUiStateAndSubjectCountsBySemester() = runTest {
        fakeDao.subjectsFlow.value =
            listOf(
                SubjectWithSlots(Subject(1L, "S1", "Sub 1", 0, isActive = true, semester = 1), emptyList()),
                SubjectWithSlots(Subject(2L, "S3A", "Sub 3A", 0, isActive = true, semester = 3), emptyList()),
                SubjectWithSlots(Subject(3L, "S3B", "Sub 3B", 0, isActive = false, semester = 3), emptyList()),
            )
        val viewModel =
            MoreViewModel(
                settingsRepository = fakeSettings,
                scheduleDao = fakeDao,
                jsonScheduleParser = JsonScheduleParser(),
                importRepository = importRepository,
                context = null,
            )

        val collectJob =
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                viewModel.uiState.collect {}
            }

        advanceUntilIdle()
        assertEquals(PeriodConfig.DEFAULT, viewModel.uiState.value.periodConfig)
        assertEquals(mapOf(1 to 1, 3 to 2), viewModel.uiState.value.subjectCountsBySemester)

        viewModel.setPeriodConfig(PeriodConfig(PeriodType.TRIMESTERS, 3))
        advanceUntilIdle()
        assertEquals(PeriodConfig(PeriodType.TRIMESTERS, 3), viewModel.uiState.value.periodConfig)

        // Lowering back to 2 clamps currentSemester without deleting period 3 subjects
        fakeSettings.setCurrentSemester(3)
        viewModel.setPeriodConfig(PeriodConfig(PeriodType.SEMESTERS, 2))
        advanceUntilIdle()
        assertEquals(2, fakeSettings.currentSemesterFlow.first())
        assertEquals(2, viewModel.uiState.value.subjectCountsBySemester[3])

        collectJob.cancel()
    }

    @Test
    fun buildIcsExportData_supports1ToNBoundaries() = runTest {
        val slot1 =
            ClassSlot(1L, 1L, DayOfWeek.MONDAY, LocalTime.of(9, 0), LocalTime.of(10, 0), entryType = EntryType.THEORY)
        val slot2 =
            ClassSlot(2L, 2L, DayOfWeek.TUESDAY, LocalTime.of(10, 0), LocalTime.of(11, 0), entryType = EntryType.THEORY)
        val slot3 =
            ClassSlot(
                3L,
                3L,
                DayOfWeek.WEDNESDAY,
                LocalTime.of(11, 0),
                LocalTime.of(12, 0),
                entryType = EntryType.THEORY,
            )
        fakeDao.subjectsFlow.value =
            listOf(
                SubjectWithSlots(Subject(1L, "P1", "Period 1", 0, isActive = true, semester = 1), listOf(slot1)),
                SubjectWithSlots(Subject(2L, "P2", "Period 2", 0, isActive = true, semester = 2), listOf(slot2)),
                SubjectWithSlots(Subject(3L, "P3", "Period 3", 0, isActive = true, semester = 3), listOf(slot3)),
            )

        val viewModel =
            MoreViewModel(
                settingsRepository = fakeSettings,
                scheduleDao = fakeDao,
                jsonScheduleParser = JsonScheduleParser(),
                importRepository = importRepository,
                context = null,
            )

        val annual = viewModel.buildIcsExportData(listOf(LocalDate.of(2026, 9, 1), LocalDate.of(2027, 6, 15)))
        assertEquals(1, annual.size)
        assertEquals(LocalDate.of(2026, 9, 1), annual[0].startDate)
        assertEquals(LocalDate.of(2027, 6, 15), annual[0].endDate)

        val trimesters =
            viewModel.buildIcsExportData(
                listOf(
                    LocalDate.of(2026, 9, 1),
                    LocalDate.of(2026, 12, 1),
                    LocalDate.of(2027, 3, 1),
                    LocalDate.of(2027, 6, 15),
                )
            )
        assertEquals(3, trimesters.size)
        assertEquals(LocalDate.of(2026, 11, 30), trimesters[0].endDate)
        assertEquals(LocalDate.of(2026, 12, 1), trimesters[1].startDate)
        assertEquals(LocalDate.of(2027, 2, 28), trimesters[1].endDate)
        assertEquals(LocalDate.of(2027, 3, 1), trimesters[2].startDate)
        assertEquals(LocalDate.of(2027, 6, 15), trimesters[2].endDate)

        val ics = IcsExporter.generateIcsContent(trimesters)
        assertTrue(ics.contains("SUMMARY:Period 1"))
        assertTrue(ics.contains("SUMMARY:Period 2"))
        assertTrue(ics.contains("SUMMARY:Period 3"))
    }

    @Test
    fun buildIcsExportData_batchesRoomQueryAcrossMultiplePeriodsAndPreservesOrdering() = runTest {
        val slot1B =
            ClassSlot(1L, 1L, DayOfWeek.MONDAY, LocalTime.of(9, 0), LocalTime.of(10, 0), entryType = EntryType.THEORY)
        val slot1A =
            ClassSlot(2L, 2L, DayOfWeek.MONDAY, LocalTime.of(10, 0), LocalTime.of(11, 0), entryType = EntryType.THEORY)
        val slot1Inactive =
            ClassSlot(3L, 3L, DayOfWeek.TUESDAY, LocalTime.of(9, 0), LocalTime.of(10, 0), entryType = EntryType.THEORY)
        val slot2 =
            ClassSlot(
                4L,
                4L,
                DayOfWeek.WEDNESDAY,
                LocalTime.of(11, 0),
                LocalTime.of(12, 0),
                entryType = EntryType.THEORY,
            )
        val slot4 =
            ClassSlot(5L, 5L, DayOfWeek.FRIDAY, LocalTime.of(12, 0), LocalTime.of(13, 0), entryType = EntryType.THEORY)
        fakeDao.subjectsFlow.value =
            listOf(
                SubjectWithSlots(Subject(1L, "Z1", "Zeta", 0, isActive = true, semester = 1), listOf(slot1B)),
                SubjectWithSlots(Subject(2L, "A1", "Alpha", 0, isActive = true, semester = 1), listOf(slot1A)),
                SubjectWithSlots(
                    Subject(3L, "IN1", "Inactive", 0, isActive = false, semester = 1),
                    listOf(slot1Inactive),
                ),
                SubjectWithSlots(Subject(4L, "P2", "Period 2", 0, isActive = true, semester = 2), listOf(slot2)),
                SubjectWithSlots(Subject(5L, "P4", "Period 4", 0, isActive = true, semester = 4), listOf(slot4)),
            )

        val viewModel =
            MoreViewModel(
                settingsRepository = fakeSettings,
                scheduleDao = fakeDao,
                jsonScheduleParser = JsonScheduleParser(),
                importRepository = importRepository,
                context = null,
            )

        val quarters =
            viewModel.buildIcsExportData(
                listOf(
                    LocalDate.of(2026, 9, 1),
                    LocalDate.of(2026, 11, 1),
                    LocalDate.of(2027, 1, 1),
                    LocalDate.of(2027, 3, 1),
                    LocalDate.of(2027, 6, 15),
                )
            )

        assertEquals(1, fakeDao.getAllActiveSubjectsWithSlotsCallCount)
        assertEquals(0, fakeDao.getActiveSubjectsWithSlotsBySemesterCallCount)
        assertEquals(4, quarters.size)
        assertEquals(listOf("Alpha", "Zeta"), quarters[0].subjectsWithSlots.map { it.subject.name })
        assertEquals(listOf("Period 2"), quarters[1].subjectsWithSlots.map { it.subject.name })
        assertTrue(quarters[2].subjectsWithSlots.isEmpty())
        assertEquals(listOf("Period 4"), quarters[3].subjectsWithSlots.map { it.subject.name })

        val ics = IcsExporter.generateIcsContent(quarters)
        assertTrue(ics.contains("SUMMARY:Alpha"))
        assertTrue(ics.contains("SUMMARY:Zeta"))
        assertTrue(ics.contains("SUMMARY:Period 2"))
        assertTrue(ics.contains("SUMMARY:Period 4"))
        assertFalse(ics.contains("SUMMARY:Inactive"))
    }

    @Test
    fun exportAndHashingHelpers_dispatchOffMainThread() {
        val mainDispatcher = newNamedSingleThreadDispatcher("test-main-more")
        val ioDelegate = newNamedSingleThreadDispatcher("test-io-more")
        val defaultDelegate = newNamedSingleThreadDispatcher("test-default-more")
        val ioTracker = TrackingDispatcher(ioDelegate)
        val defaultTracker = TrackingDispatcher(defaultDelegate)
        try {
            runBlocking(mainDispatcher) {
                val slot =
                    ClassSlot(
                        1L,
                        1L,
                        DayOfWeek.MONDAY,
                        LocalTime.of(9, 0),
                        LocalTime.of(10, 0),
                        entryType = EntryType.THEORY,
                    )
                fakeDao.subjectsFlow.value =
                    listOf(
                        SubjectWithSlots(
                            Subject(
                                1L,
                                "SO",
                                "Sistemas Operativos",
                                0,
                                courseGroup = "1A",
                                isActive = true,
                                semester = 1,
                            ),
                            listOf(slot),
                        )
                    )
                val parser = JsonScheduleParser()
                val repo =
                    ImportRepository(
                        dao = fakeDao,
                        parser = parser,
                        ioDispatcher = ioTracker,
                        defaultDispatcher = defaultTracker,
                    )
                val viewModel =
                    MoreViewModel(
                        settingsRepository = fakeSettings,
                        scheduleDao = fakeDao,
                        jsonScheduleParser = parser,
                        importRepository = repo,
                        context = null,
                        ioDispatcher = ioTracker,
                        defaultDispatcher = defaultTracker,
                    )

                val exportedJson = viewModel.serializeExportJson()
                assertTrue(exportedJson.contains("Sistemas Operativos"))
                assertEquals(1, defaultTracker.dispatchCount.get())
                assertEquals(listOf("test-default-more"), defaultTracker.executedThreadNames)

                val exportedIcs =
                    viewModel.generateFullYearIcs(listOf(LocalDate.of(2026, 9, 1), LocalDate.of(2027, 6, 15)))
                assertTrue(exportedIcs.contains("SUMMARY:Sistemas Operativos"))
                assertEquals(2, defaultTracker.dispatchCount.get())

                val remoteSlots =
                    listOf(
                        JsonFlatSlot(
                            grupo = "1A",
                            cuatrimestre = "1C",
                            dia = "Lunes",
                            horaInicio = "09:00",
                            horaFin = "10:00",
                            asignatura = "Sistemas Operativos",
                            codigo = "SO",
                            tipo = "teoría",
                        )
                    )
                viewModel.saveCurrentRemoteSubjectHashes(1, remoteSlots)
                assertEquals(3, defaultTracker.dispatchCount.get())
                assertTrue(ioTracker.dispatchCount.get() >= 1)
                assertTrue(fakeSettings.getLastRemoteSubjectHashesFlow(1).first().isNotEmpty())
                assertTrue(defaultTracker.executedThreadNames.all { it == "test-default-more" })
                assertTrue(Thread.currentThread().name.startsWith("test-main-more"))
            }
        } finally {
            mainDispatcher.close()
            ioDelegate.close()
            defaultDelegate.close()
        }
    }

    @Test
    fun subjectCountsBySemesterFlow_usesTargetedQueryAndIgnoresSlotOnlyWrites() = runTest {
        val subject1 = Subject(1L, "S1", "Sub 1", 0, isActive = true, semester = 1)
        val subject2 = Subject(2L, "S2", "Sub 2", 0, isActive = false, semester = 2)
        val slot1 = ClassSlot(10L, 1L, DayOfWeek.MONDAY, LocalTime.of(9, 0), LocalTime.of(10, 0))
        fakeDao =
            FakeScheduleDao(
                listOf(
                    SubjectWithSlots(subject1, listOf(slot1)),
                    SubjectWithSlots(subject2, emptyList()),
                )
            )
        importRepository = ImportRepository(dao = fakeDao)
        val viewModel =
            MoreViewModel(
                settingsRepository = fakeSettings,
                scheduleDao = fakeDao,
                jsonScheduleParser = JsonScheduleParser(),
                importRepository = importRepository,
                context = null,
            )

        val countEmissions = mutableListOf<Map<Int, Int>>()
        val countsJob =
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                viewModel.subjectCountsBySemesterFlow.collect { countEmissions.add(it) }
            }
        val uiJob =
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                viewModel.uiState.collect {}
            }

        advanceUntilIdle()
        assertEquals(0, fakeDao.getAllSubjectsWithSlotsCalls)
        assertEquals(1, fakeDao.observeSubjectCountsBySemesterCalls)
        assertEquals(listOf(mapOf(1 to 1, 2 to 1)), countEmissions)
        assertEquals(mapOf(1 to 1, 2 to 1), viewModel.uiState.value.subjectCountsBySemester)

        // Slot-only writes must emit zero redundant updates to subjectCountsBySemesterFlow.
        fakeDao.updateSlot(slot1.copy(startTime = LocalTime.of(8, 30), endTime = LocalTime.of(10, 30)))
        fakeDao.deleteSlotById(slot1.id)
        advanceUntilIdle()
        assertEquals(1, countEmissions.size)
        assertEquals(0, fakeDao.getAllSubjectsWithSlotsCalls)

        // Subject writes update counts accurately.
        fakeDao.insertSubject(Subject(3L, "S3", "Sub 3", 0, isActive = true, semester = 2))
        advanceUntilIdle()
        assertEquals(listOf(mapOf(1 to 1, 2 to 1), mapOf(1 to 1, 2 to 2)), countEmissions)
        assertEquals(mapOf(1 to 1, 2 to 2), viewModel.uiState.value.subjectCountsBySemester)
        assertEquals(0, fakeDao.getAllSubjectsWithSlotsCalls)

        countsJob.cancel()
        uiJob.cancel()
    }

    @Test
    fun ignorePendingSlotDiffs_persistsScheduleAndSubjectHashesInSingleEdit() = runTest {
        val store = InMemoryPreferences()
        val settings = SettingsRepository(store)
        val slot =
            ClassSlot(1L, 1L, DayOfWeek.MONDAY, LocalTime.of(9, 0), LocalTime.of(10, 0), entryType = EntryType.THEORY)
        val subject = Subject(1L, "SO", "Sistemas Operativos", 0, courseGroup = "1A", isActive = true, semester = 1)
        val dao = FakeScheduleDao(listOf(SubjectWithSlots(subject, listOf(slot))))
        val repo = ImportRepository(dao = dao, ioDispatcher = testDispatcher, defaultDispatcher = testDispatcher)
        val viewModel =
            MoreViewModel(
                settingsRepository = settings,
                scheduleDao = dao,
                jsonScheduleParser = JsonScheduleParser(),
                importRepository = repo,
                context = null,
                ioDispatcher = testDispatcher,
                defaultDispatcher = testDispatcher,
            )
        val remoteSlots =
            listOf(
                JsonFlatSlot(
                    grupo = "1A",
                    cuatrimestre = "1C",
                    dia = "Martes",
                    horaInicio = "11:00",
                    horaFin = "12:00",
                    asignatura = "Sistemas Operativos",
                    codigo = "SO",
                    tipo = "teoría",
                )
            )
        seedPendingDiffState(viewModel, semester = 1, remoteHash = "hash-ignore", remoteSlots = remoteSlots)
        val updatesBefore = store.updateCount

        viewModel.ignorePendingSlotDiffs()
        advanceUntilIdle()

        assertEquals(1, store.updateCount - updatesBefore)
        assertEquals("hash-ignore", settings.getLastKnownScheduleHashFlow(1).first())
        assertTrue(settings.getLastRemoteSubjectHashesFlow(1).first().isNotEmpty())
        assertFalse(viewModel.uiState.value.showDiffBottomSheet)
    }

    @Test
    fun applyPendingSlotDiffs_persistsScheduleAndSubjectHashesInSingleEdit() = runTest {
        val store = InMemoryPreferences()
        val settings = SettingsRepository(store)
        val slot =
            ClassSlot(1L, 1L, DayOfWeek.MONDAY, LocalTime.of(9, 0), LocalTime.of(10, 0), entryType = EntryType.THEORY)
        val subject = Subject(1L, "SO", "Sistemas Operativos", 0, courseGroup = "1A", isActive = true, semester = 1)
        val dao = FakeScheduleDao(listOf(SubjectWithSlots(subject, listOf(slot))))
        val repo = ImportRepository(dao = dao, ioDispatcher = testDispatcher, defaultDispatcher = testDispatcher)
        val viewModel =
            MoreViewModel(
                settingsRepository = settings,
                scheduleDao = dao,
                jsonScheduleParser = JsonScheduleParser(),
                importRepository = repo,
                context = null,
                ioDispatcher = testDispatcher,
                defaultDispatcher = testDispatcher,
            )
        val remoteSlots =
            listOf(
                JsonFlatSlot(
                    grupo = "1A",
                    cuatrimestre = "1C",
                    dia = "Martes",
                    horaInicio = "11:00",
                    horaFin = "12:00",
                    asignatura = "Sistemas Operativos",
                    codigo = "SO",
                    tipo = "teoría",
                )
            )
        val diffs =
            ScheduleDiffChecker.evaluateRemoteSchedule(
                    existingSubjects = listOf(SubjectWithSlots(subject, listOf(slot))),
                    remoteSlots = remoteSlots,
                    currentSemester = 1,
                )
                .diffs
        assertTrue(diffs.isNotEmpty())
        seedPendingDiffState(
            viewModel = viewModel,
            semester = 1,
            remoteHash = "hash-apply",
            remoteSlots = remoteSlots,
            diffs = diffs,
        )
        val updatesBefore = store.updateCount
        var appliedCount = 0

        viewModel.applyPendingSlotDiffs(onSuccess = { appliedCount = it })
        advanceUntilIdle()

        assertTrue(appliedCount > 0)
        assertEquals(1, store.updateCount - updatesBefore)
        assertEquals("hash-apply", settings.getLastKnownScheduleHashFlow(1).first())
        assertTrue(settings.getLastRemoteSubjectHashesFlow(1).first().isNotEmpty())
        assertFalse(viewModel.uiState.value.showDiffBottomSheet)
    }

    @Suppress("UNCHECKED_CAST")
    private fun seedPendingDiffState(
        viewModel: MoreViewModel,
        semester: Int,
        remoteHash: String,
        remoteSlots: List<JsonFlatSlot>,
        diffs: List<com.marcoslorcar.clementime.utils.SlotDiff> = emptyList(),
    ) {
        fun <T> setFlow(name: String, value: T) {
            val field = MoreViewModel::class.java.getDeclaredField(name)
            field.isAccessible = true
            (field.get(viewModel) as MutableStateFlow<T>).value = value
        }
        setFlow("_pendingSemester", semester)
        setFlow("_pendingRemoteHash", remoteHash)
        setFlow("_pendingRemoteSlots", remoteSlots)
        setFlow("_pendingDiffs", diffs)
        setFlow("_showDiffBottomSheet", true)
    }
}

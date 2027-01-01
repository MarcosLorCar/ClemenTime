package com.marcoslorcar.clementime.worker

import androidx.work.ListenableWorker.Result
import com.marcoslorcar.clementime.data.ClassSlot
import com.marcoslorcar.clementime.data.EntryType
import com.marcoslorcar.clementime.data.Exam
import com.marcoslorcar.clementime.data.PeriodConfig
import com.marcoslorcar.clementime.data.PeriodType
import com.marcoslorcar.clementime.data.SettingsRepository
import com.marcoslorcar.clementime.data.Subject
import com.marcoslorcar.clementime.data.SubjectWithSlots
import com.marcoslorcar.clementime.data.api.GitHubScheduleApiService
import com.marcoslorcar.clementime.data.importing.model.ExamsCatalogEntry
import com.marcoslorcar.clementime.data.importing.model.FacultyCatalogEntry
import com.marcoslorcar.clementime.data.importing.model.RemoteImportFaculty
import com.marcoslorcar.clementime.data.importing.model.RemoteScheduleSummary
import com.marcoslorcar.clementime.data.importing.model.ScheduleCatalog
import com.marcoslorcar.clementime.data.importing.model.TermCatalogEntry
import com.marcoslorcar.clementime.data.importing.model.UniversityCatalogEntry
import com.marcoslorcar.clementime.data.importing.repository.ImportRepository
import com.marcoslorcar.clementime.data.importing.repository.sha256
import com.marcoslorcar.clementime.testing.FakeScheduleDao
import com.marcoslorcar.clementime.testing.InMemoryPreferences
import com.marcoslorcar.clementime.testing.TrackingDispatcher
import com.marcoslorcar.clementime.testing.catalogExam
import com.marcoslorcar.clementime.testing.newNamedSingleThreadDispatcher
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response

class ScheduleUpdateWorkerSyncTest {

    @Test
    fun performSync_overlapsExamAndChangedSemesterDownloadsInSingleWave() =
        runBlocking(Dispatchers.Default) {
            val subjects = (1..4).map { sem -> activeSubject(sem) }
            val dao = FakeScheduleDao(subjects, listOf(existingExam(subjects.first().subject.id)))
            val settings =
                SettingsRepository(InMemoryPreferences()).apply {
                    setSelectedFaculty("uclm", "esii")
                    setPeriodConfig(PeriodConfig(PeriodType.SEMESTERS, 4))
                    setCurrentSemester(1)
                    setLastKnownExamsHash("old-exam-hash")
                    (1..4).forEach { setLastKnownScheduleHash(it, "old-hash-$it") }
                }
            val examStarted = CompletableDeferred<Unit>()
            val scheduleStarted = CompletableDeferred<Unit>()
            val api =
                DelayedMultiSemesterApi(
                    termPayloads = (1..4).associateWith { sem -> unchangedTermJson(sem) },
                    examsJson = Json.encodeToString(listOf(catalogExam)),
                    requestDelayMs = 0L,
                    examStartedGate = examStarted,
                    scheduleStartedGate = scheduleStarted,
                )
            val repository = ImportRepository(dao = dao, apiService = api)

            val result =
                withTimeout(5_000L) {
                    ScheduleUpdateWorker.performSync(
                        context = null,
                        settingsRepository = settings,
                        importRepository = repository,
                        apiService = api,
                    )
                }

            assertTrue(result.diffs.isEmpty())
            assertEquals(false, result.hasTransientMismatch)
            assertTrue(
                "Expected exam and schedule downloads to overlap in flight",
                api.examOverlappedWithSchedule.get(),
            )
            assertTrue(
                "Expected concurrent downloads, peak was ${api.maxConcurrentDownloads.get()}",
                api.maxConcurrentDownloads.get() >= 2,
            )
            assertEquals(1, dao.getAllActiveSubjectsWithSlotsCallCount)
            assertEquals(0, dao.getActiveSubjectsWithSlotsBySemesterCallCount)
            assertEquals(0, dao.getAllSubjectsWithSlotsBySemesterCallCount)
        }

    @Test
    fun performTimetableSync_boundsConcurrentDownloadsToFour() =
        runBlocking(Dispatchers.Default) {
            val subjects = (1..6).map { sem -> activeSubject(sem) }
            val dao = FakeScheduleDao(subjects)
            val settings =
                SettingsRepository(InMemoryPreferences()).apply {
                    setSelectedFaculty("uclm", "esii")
                    setPeriodConfig(PeriodConfig(PeriodType.SEMESTERS, 6))
                    setCurrentSemester(1)
                    (1..6).forEach { setLastKnownScheduleHash(it, "old-hash-$it") }
                }
            val api =
                DelayedMultiSemesterApi(
                    termPayloads = (1..6).associateWith { sem -> unchangedTermJson(sem) },
                    examsJson = null,
                    requestDelayMs = 60L,
                )
            val repository = ImportRepository(dao = dao, apiService = api)

            ScheduleUpdateWorker.performSync(
                context = null,
                settingsRepository = settings,
                importRepository = repository,
                apiService = api,
            )

            val peakScheduleDownloads = api.maxConcurrentScheduleDownloads.get()
            assertTrue(
                "Expected parallel schedule downloads (> 1), got $peakScheduleDownloads",
                peakScheduleDownloads > 1,
            )
            assertTrue(
                "Expected at most 4 concurrent schedule downloads, got $peakScheduleDownloads",
                peakScheduleDownloads <= 4,
            )
            assertEquals(1, dao.getAllActiveSubjectsWithSlotsCallCount)
            assertEquals(0, dao.getActiveSubjectsWithSlotsBySemesterCallCount)
            assertEquals(0, dao.getAllSubjectsWithSlotsBySemesterCallCount)
        }

    @Test
    fun performTimetableSync_evaluatesInPriorityOrderAndStopsStateWritesOnFirstDiff() = runTest {
        // currentSemester = 2, so priority order is: 2, 1, 3, 4
        // Semester 2: unchanged (should update hash)
        // Semester 1: changed (should return diffs and stop before semester 3/4)
        // Semester 3: unchanged (must NOT update hash because loop stopped at semester 1)
        // Semester 4: no active subjects (must NOT update hash because loop stopped at semester 1)
        val subjects = listOf(activeSubject(1), activeSubject(2), activeSubject(3))
        val dao = FakeScheduleDao(subjects)
        val settings =
            SettingsRepository(InMemoryPreferences()).apply {
                setSelectedFaculty("uclm", "esii")
                setPeriodConfig(PeriodConfig(PeriodType.SEMESTERS, 4))
                setCurrentSemester(2)
                (1..4).forEach { setLastKnownScheduleHash(it, "old-hash-$it") }
            }
        val sem1Json = changedTermJson(1)
        val sem2Json = unchangedTermJson(2)
        val sem3Json = unchangedTermJson(3)
        val sem4Json = unchangedTermJson(4)
        val api =
            DelayedMultiSemesterApi(
                termPayloads =
                    mapOf(
                        1 to sem1Json,
                        2 to sem2Json,
                        3 to sem3Json,
                        4 to sem4Json,
                    ),
                examsJson = null,
                requestDelayMs = 0L,
            )
        val repository = ImportRepository(dao = dao, apiService = api)

        val result =
            ScheduleUpdateWorker.performSync(
                context = null,
                settingsRepository = settings,
                importRepository = repository,
                apiService = api,
            )

        assertEquals(1, result.semester)
        assertTrue(result.diffs.isNotEmpty())
        assertEquals(sem2Json.sha256(), settings.getLastKnownScheduleHashFlow(2).first())
        assertEquals("old-hash-1", settings.getLastKnownScheduleHashFlow(1).first())
        assertEquals("old-hash-3", settings.getLastKnownScheduleHashFlow(3).first())
        assertEquals("old-hash-4", settings.getLastKnownScheduleHashFlow(4).first())
        assertEquals(1, dao.getAllActiveSubjectsWithSlotsCallCount)
    }

    @Test
    fun performSync_noDiffBranchPersistsScheduleAndSubjectHashesInSingleEdit() = runTest {
        val store = InMemoryPreferences()
        val settings =
            SettingsRepository(store).apply {
                setSelectedFaculty("uclm", "esii")
                setPeriodConfig(PeriodConfig(PeriodType.SEMESTERS, 1))
                setCurrentSemester(1)
                setLastKnownScheduleHash(1, "old-hash-1")
                markExamsCheckedForFaculty(RemoteImportFaculty("uclm", "esii"))
            }
        val updatesBeforeSync = store.updateCount
        val dao = FakeScheduleDao(listOf(activeSubject(1)))
        val unchangedJson = unchangedTermJson(1)
        val api =
            DelayedMultiSemesterApi(
                termPayloads = mapOf(1 to unchangedJson),
                examsJson = null,
                requestDelayMs = 0L,
            )
        val repository = ImportRepository(dao = dao, apiService = api)

        val result =
            ScheduleUpdateWorker.performSync(
                context = null,
                settingsRepository = settings,
                importRepository = repository,
                apiService = api,
            )

        assertTrue(result.diffs.isEmpty())
        assertEquals(1, store.updateCount - updatesBeforeSync)
        assertEquals(unchangedJson.sha256(), settings.getLastKnownScheduleHashFlow(1).first())
        assertTrue(settings.getLastRemoteSubjectHashesFlow(1).first().isNotEmpty())
    }

    @Test
    fun runBackgroundSync_invokesOnExamChangesBeforeOnTimetableChangesEvenWhenExamsFinishLast() =
        runBlocking(Dispatchers.Default) {
            val subject = activeSubject(1)
            val dao = FakeScheduleDao(listOf(subject), listOf(existingExam(subject.subject.id)))
            val settings =
                SettingsRepository(InMemoryPreferences()).apply {
                    setSelectedFaculty("uclm", "esii")
                    setPeriodConfig(PeriodConfig(PeriodType.SEMESTERS, 1))
                    setCurrentSemester(1)
                    setLastKnownExamsHash("old-exam-hash")
                    setLastKnownScheduleHash(1, "old-hash-1")
                }
            val api =
                DelayedMultiSemesterApi(
                    termPayloads = mapOf(1 to changedTermJson(1)),
                    examsJson = Json.encodeToString(listOf(catalogExam)),
                    requestDelayMs = 10L,
                    extraExamDelayMs = 80L,
                )
            val repository = ImportRepository(dao = dao, apiService = api)
            val callbackOrder = mutableListOf<String>()

            val workResult =
                ScheduleUpdateWorker.runBackgroundSync(
                    context = null,
                    settingsRepository = settings,
                    importRepository = repository,
                    apiService = api,
                    onExamChanges = { callbackOrder.add("exams") },
                    onTimetableChanges = { callbackOrder.add("timetable") },
                )

            assertEquals(Result.success(), workResult)
            assertEquals(listOf("exams", "timetable"), callbackOrder)
        }

    @Test
    fun runBackgroundSync_retriesWhenSemesterDownloadHasHashMismatch() = runTest {
        val subjects = listOf(activeSubject(1), activeSubject(2))
        val dao = FakeScheduleDao(subjects)
        val settings =
            SettingsRepository(InMemoryPreferences()).apply {
                setSelectedFaculty("uclm", "esii")
                setPeriodConfig(PeriodConfig(PeriodType.SEMESTERS, 2))
                setCurrentSemester(1)
                setLastKnownScheduleHash(1, "old-hash-1")
                setLastKnownScheduleHash(2, "old-hash-2")
            }
        val api =
            DelayedMultiSemesterApi(
                termPayloads = mapOf(1 to unchangedTermJson(1), 2 to unchangedTermJson(2)),
                examsJson = null,
                requestDelayMs = 0L,
                corruptedTermIds = setOf("2C"),
            )
        val repository = ImportRepository(dao = dao, apiService = api)

        val workResult =
            withContext(Dispatchers.Default) {
                ScheduleUpdateWorker.runBackgroundSync(
                    context = null,
                    settingsRepository = settings,
                    importRepository = repository,
                    apiService = api,
                    onExamChanges = { error("Unexpected exam alert") },
                    onTimetableChanges = { error("Unexpected timetable alert") },
                )
            }

        assertEquals(Result.retry(), workResult)
        assertEquals("old-hash-2", settings.getLastKnownScheduleHashFlow(2).first())
    }

    @Test
    fun performSync_dispatchesDiffEvaluationOffMainThread() {
        val mainDispatcher = newNamedSingleThreadDispatcher("test-main-sync")
        val ioDelegate = newNamedSingleThreadDispatcher("test-io-sync")
        val defaultDelegate = newNamedSingleThreadDispatcher("test-default-sync")
        val ioTracker = TrackingDispatcher(ioDelegate)
        val defaultTracker = TrackingDispatcher(defaultDelegate)
        try {
            runBlocking(mainDispatcher) {
                val subjects = listOf(activeSubject(1), activeSubject(2))
                val dao = FakeScheduleDao(subjects)
                val settings =
                    SettingsRepository(InMemoryPreferences()).apply {
                        setSelectedFaculty("uclm", "esii")
                        setPeriodConfig(PeriodConfig(PeriodType.SEMESTERS, 2))
                        setCurrentSemester(1)
                        setLastKnownScheduleHash(1, "old-hash-1")
                        setLastKnownScheduleHash(2, "old-hash-2")
                    }
                val api =
                    DelayedMultiSemesterApi(
                        termPayloads = mapOf(1 to unchangedTermJson(1), 2 to changedTermJson(2)),
                        examsJson = null,
                        requestDelayMs = 0L,
                    )
                val repository =
                    ImportRepository(
                        dao = dao,
                        apiService = api,
                        ioDispatcher = ioTracker,
                        defaultDispatcher = defaultTracker,
                    )

                val result =
                    ScheduleUpdateWorker.performSync(
                        context = null,
                        settingsRepository = settings,
                        importRepository = repository,
                        apiService = api,
                        defaultDispatcher = defaultTracker,
                    )

                assertEquals(2, result.semester)
                assertTrue(result.diffs.isNotEmpty())
                assertTrue(
                    "Expected diff evaluation to dispatch onto defaultDispatcher",
                    defaultTracker.dispatchCount.get() >= 2,
                )
                assertTrue(
                    "Expected repository reads to dispatch onto ioDispatcher",
                    ioTracker.dispatchCount.get() >= 1,
                )
                assertTrue(Thread.currentThread().name.startsWith("test-main-sync"))
            }
        } finally {
            mainDispatcher.close()
            ioDelegate.close()
            defaultDelegate.close()
        }
    }

    private fun activeSubject(semester: Int): SubjectWithSlots {
        val id = semester.toLong()
        val subject =
            Subject(
                id = id,
                code = "CS10$semester",
                name = "Subject $semester",
                color = 0xFF4CAF50.toInt(),
                courseGroup = "1A",
                isActive = true,
                semester = semester,
            )
        val slot =
            ClassSlot(
                id = id * 10,
                subjectId = id,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(8, 30),
                endTime = LocalTime.of(10, 0),
                entryType = EntryType.THEORY,
            )
        return SubjectWithSlots(subject, listOf(slot))
    }

    private fun existingExam(subjectId: Long): Exam =
        Exam(
            id = 100L,
            subjectId = subjectId,
            convocatoria = "Ordinaria",
            date = LocalDate.parse(catalogExam.fecha),
            startTime = LocalTime.of(8, 0),
            rooms = "Lab 1",
            isFromRemote = true,
            remoteKey = catalogExam.id,
        )

    private fun unchangedTermJson(semester: Int): String =
        """[{"cuatrimestre":"${semester}C","dia":"Lunes","hora_inicio":"08:30","hora_fin":"10:00","asignatura":"Subject $semester","codigo":"CS10$semester","tipo":"teoría","grupo":"1A"}]"""

    private fun changedTermJson(semester: Int): String =
        """[{"cuatrimestre":"${semester}C","dia":"Martes","hora_inicio":"11:00","hora_fin":"12:30","asignatura":"Subject $semester","codigo":"CS10$semester","tipo":"teoría","grupo":"1A"}]"""

    private class DelayedMultiSemesterApi(
        private val termPayloads: Map<Int, String>,
        private val examsJson: String?,
        private val requestDelayMs: Long,
        private val extraExamDelayMs: Long = 0L,
        private val corruptedTermIds: Set<String> = emptySet(),
        private val examStartedGate: CompletableDeferred<Unit>? = null,
        private val scheduleStartedGate: CompletableDeferred<Unit>? = null,
    ) : GitHubScheduleApiService {

        private val inFlightDownloads = AtomicInteger(0)
        private val inFlightExamDownloads = AtomicInteger(0)
        private val inFlightScheduleDownloads = AtomicInteger(0)
        val maxConcurrentDownloads = AtomicInteger(0)
        val maxConcurrentScheduleDownloads = AtomicInteger(0)
        val examOverlappedWithSchedule = AtomicBoolean(false)

        private val examsEntry = examsJson?.let {
            ExamsCatalogEntry("uclm/esii/exams.json", it.sha256(), "2099-12-01")
        }

        private val terms =
            termPayloads.entries
                .sortedBy { it.key }
                .map { (sem, json) ->
                    TermCatalogEntry(
                        id = "${sem}C",
                        name = "${sem}C",
                        path = "uclm/esii/${sem}C.json",
                        hash = json.sha256(),
                    )
                }

        override suspend fun getScheduleCatalog(url: String): Response<ScheduleCatalog> {
            if (requestDelayMs > 0L) delay(requestDelayMs)
            return Response.success(
                ScheduleCatalog(
                    universities =
                        listOf(
                            UniversityCatalogEntry(
                                id = "uclm",
                                name = "UCLM",
                                faculties =
                                    listOf(
                                        FacultyCatalogEntry(
                                            id = "esii",
                                            name = "ESII",
                                            terms = terms,
                                            exams = examsEntry,
                                        )
                                    ),
                            )
                        )
                )
            )
        }

        override suspend fun getScheduleIndex(url: String): Response<List<RemoteScheduleSummary>> =
            Response.error(404, "".toResponseBody())

        override suspend fun getRawScheduleSchema(url: String): Response<ResponseBody> {
            val isExam = url.contains("exams.json")
            val currentAll = inFlightDownloads.incrementAndGet()
            maxConcurrentDownloads.accumulateAndGet(currentAll, ::maxOf)
            if (isExam) {
                inFlightExamDownloads.incrementAndGet()
            } else {
                val currentSched = inFlightScheduleDownloads.incrementAndGet()
                maxConcurrentScheduleDownloads.accumulateAndGet(currentSched, ::maxOf)
            }
            try {
                if (examStartedGate != null && scheduleStartedGate != null) {
                    // Two-way rendezvous proves exam and schedule downloads execute concurrently
                    // without relying on wall-clock timing thresholds.
                    if (isExam) {
                        examStartedGate.complete(Unit)
                        scheduleStartedGate.await()
                    } else {
                        scheduleStartedGate.complete(Unit)
                        examStartedGate.await()
                    }
                }
                if (inFlightExamDownloads.get() > 0 && inFlightScheduleDownloads.get() > 0) {
                    examOverlappedWithSchedule.set(true)
                }

                val totalDelay = requestDelayMs + if (isExam) extraExamDelayMs else 0L
                if (totalDelay > 0L) delay(totalDelay)

                if (isExam) {
                    val body = examsJson ?: return Response.error(404, "".toResponseBody())
                    return Response.success(body.toResponseBody())
                }

                val matched =
                    termPayloads.entries.firstOrNull { (sem, _) -> url.contains("/${sem}C.json") }
                        ?: return Response.error(404, "".toResponseBody())
                val termId = "${matched.key}C"
                val payload = if (termId in corruptedTermIds) "[]" else matched.value
                return Response.success(payload.toResponseBody())
            } finally {
                inFlightDownloads.decrementAndGet()
                if (isExam) {
                    inFlightExamDownloads.decrementAndGet()
                } else {
                    inFlightScheduleDownloads.decrementAndGet()
                }
            }
        }
    }
}

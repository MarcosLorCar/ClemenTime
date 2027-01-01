package com.marcoslorcar.clementime.worker

import androidx.work.ListenableWorker.Result
import com.marcoslorcar.clementime.data.Exam
import com.marcoslorcar.clementime.data.SettingsRepository
import com.marcoslorcar.clementime.data.Subject
import com.marcoslorcar.clementime.data.SubjectWithSlots
import com.marcoslorcar.clementime.data.importing.repository.ImportRepository
import com.marcoslorcar.clementime.testing.ExamFeed
import com.marcoslorcar.clementime.testing.FakeScheduleDao
import com.marcoslorcar.clementime.testing.InMemoryPreferences
import com.marcoslorcar.clementime.testing.catalogExam
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduleUpdateWorkerExamTest {
    private val subject = Subject(1, "CS101-ALT", "Programming", 0, isActive = true, semester = 1)
    private val existing =
        Exam(
            id = 2,
            subjectId = subject.id,
            convocatoria = "Ordinaria",
            date = LocalDate.parse(catalogExam.fecha),
            startTime = LocalTime.of(8, 0),
            rooms = "Lab 1",
            isFromRemote = true,
            remoteKey = catalogExam.id,
        )
    private val dao = FakeScheduleDao(listOf(SubjectWithSlots(subject, emptyList())), listOf(existing))
    private val settings = SettingsRepository(InMemoryPreferences())
    private val alerts = mutableListOf<List<String>>()

    @Test
    fun backfillReconcilesAndRecordsHashWithoutPostingAnAlert() = runTest {
        settings.setSelectedFaculty("university", "faculty")
        val api = ExamFeed()

        assertEquals(Result.success(), runWorker(api))

        assertTrue(alerts.isEmpty())
        assertEquals(api.entry.hash, settings.getLastKnownExamsHash())
        assertEquals(LocalTime.of(9, 0), dao.getRemoteExams().single().startTime)
    }

    @Test
    fun changedExamPostsOneAlertAndSkipsTheSameRevisionOnTheNextRun() = runTest {
        settings.setSelectedFaculty("university", "faculty")
        settings.setLastKnownExamsHash("previous-hash")
        val api = ExamFeed()

        assertEquals(Result.success(), runWorker(api))
        assertEquals(Result.success(), runWorker(api))

        assertEquals(listOf(listOf(subject.name)), alerts)
        assertEquals(api.entry.hash, settings.getLastKnownExamsHash())
        assertEquals(1, api.requestedFiles.size)
    }

    @Test
    fun mismatchRetriesWithoutMutatingExamsOrRecordingTheHash() = runTest {
        settings.setSelectedFaculty("university", "faculty")
        settings.setLastKnownExamsHash("previous-hash")
        val api = ExamFeed().apply { body = "[]" }

        assertEquals(Result.retry(), runWorker(api))

        assertTrue(alerts.isEmpty())
        assertEquals("previous-hash", settings.getLastKnownExamsHash())
        assertEquals(listOf(existing), dao.getRemoteExams())
    }

    @Test
    fun manualPerformSyncBackfillsExamsWithoutPostingAlerts() = runTest {
        settings.setSelectedFaculty("university", "faculty")
        val api = ExamFeed()

        ScheduleUpdateWorker.performSync(
            context = null,
            settingsRepository = settings,
            importRepository = ImportRepository(dao, apiService = api),
            apiService = api,
        )

        assertEquals(api.entry.hash, settings.getLastKnownExamsHash())
        assertEquals(LocalTime.of(9, 0), dao.getRemoteExams().single().startTime)
    }

    @Test
    fun fcmBackfillCheckEnqueuesForLinkedOnlineUserWithNoExamHash() = runTest {
        settings.setSelectedFaculty("university", "faculty")
        assertTrue(FcmTopicManager.shouldEnqueueExamBackfill(settings))

        settings.setLastKnownExamsHash("recorded-hash")
        assertEquals(false, FcmTopicManager.shouldEnqueueExamBackfill(settings))
    }

    @Test
    fun missingExamFeedRecordsCheckedFacultyKeyWithoutWritingHashAndStopsBackfillLoop() = runTest {
        settings.setSelectedFaculty("university", "faculty")
        assertTrue(FcmTopicManager.shouldEnqueueExamBackfill(settings))
        val api = ExamFeed().apply { includeExamsEntry = false }

        assertEquals(Result.success(), runWorker(api))

        assertEquals("", settings.getLastKnownExamsHash())
        assertEquals("university/faculty", settings.examsCheckedFacultyKeyFlow.first())
        assertFalse(FcmTopicManager.shouldEnqueueExamBackfill(settings))
        assertTrue(alerts.isEmpty())

        // If the faculty later publishes an exam feed, push triggers sync and initial import stays silent.
        api.includeExamsEntry = true
        assertTrue(
            ClemenTimeFirebaseMessagingService.shouldEnqueueSync(
                data = mapOf("hash_exams" to api.entry.hash),
                scheduleDao = dao,
                settingsRepository = settings,
            )
        )
        assertEquals(Result.success(), runWorker(api))
        assertTrue(alerts.isEmpty())
        assertEquals(api.entry.hash, settings.getLastKnownExamsHash())
    }

    @Test
    fun switchingFacultyResetsCheckedExamKeySoNewFacultyBackfills() = runTest {
        settings.setSelectedFaculty("university", "faculty")
        val api = ExamFeed().apply { includeExamsEntry = false }
        assertEquals(Result.success(), runWorker(api))
        assertFalse(FcmTopicManager.shouldEnqueueExamBackfill(settings))

        settings.setSelectedFaculty("university", "other-faculty")

        assertEquals("", settings.examsCheckedFacultyKeyFlow.first())
        assertTrue(FcmTopicManager.shouldEnqueueExamBackfill(settings))
    }

    private suspend fun runWorker(api: ExamFeed): Result =
        ScheduleUpdateWorker.runBackgroundSync(
            context = null,
            settingsRepository = settings,
            importRepository = ImportRepository(dao, apiService = api),
            apiService = api,
            onExamChanges = { alerts.add(it) },
            onTimetableChanges = { error("Expected an exam-only update") },
        )
}

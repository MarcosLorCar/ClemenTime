package com.marcoslorcar.clementime.data.importing.repository

import androidx.work.ListenableWorker
import com.marcoslorcar.clementime.data.SettingsRepository
import com.marcoslorcar.clementime.data.importing.model.ImportFile
import com.marcoslorcar.clementime.data.importing.model.ImportSourceType
import com.marcoslorcar.clementime.data.importing.model.JsonGroup
import com.marcoslorcar.clementime.data.importing.model.JsonSubject
import com.marcoslorcar.clementime.data.importing.model.JsonYear
import com.marcoslorcar.clementime.data.importing.model.ScheduleJsonSchema
import com.marcoslorcar.clementime.data.importing.model.SelectedSubject
import com.marcoslorcar.clementime.testing.ExamFeed
import com.marcoslorcar.clementime.testing.FakeScheduleDao
import com.marcoslorcar.clementime.testing.InMemoryPreferences
import com.marcoslorcar.clementime.testing.catalogExam
import com.marcoslorcar.clementime.worker.ScheduleUpdateWorker
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExamImportTest {
    @Test
    fun firstImportPersistsOfficialExamsAndRecordsTheHashWhenFacultyIsLinked() = runTest {
        val dao = FakeScheduleDao()
        val settings = SettingsRepository(InMemoryPreferences())
        val api = ExamFeed()
        val repository = ImportRepository(dao, apiService = api, settingsRepository = settings)

        repository.importSubjects(listOf(remoteSelection()))

        val exam = dao.getRemoteExams().single()
        assertEquals(dao.subjects.single().id, exam.subjectId)
        assertEquals(catalogExam.id, exam.remoteKey)
        assertEquals("", settings.getLastKnownExamsHash())

        settings.setSelectedFaculty("university", "faculty")
        assertEquals(api.entry.hash, settings.getLastKnownExamsHash())
    }

    @Test
    fun switchingFacultyCommitsTheImportedHashAfterTheTimetableHashesAreReset() = runTest {
        val dao = FakeScheduleDao()
        val settings = SettingsRepository(InMemoryPreferences())
        settings.setSelectedFaculty("university", "old-faculty")
        settings.setLastKnownExamsHash("old-hash")
        val api = ExamFeed()
        val repository = ImportRepository(dao, apiService = api, settingsRepository = settings)

        repository.importSubjects(listOf(remoteSelection()))
        assertEquals("old-hash", settings.getLastKnownExamsHash())

        settings.resetScheduleHashes()
        settings.setSelectedFaculty("university", "faculty")
        assertEquals(api.entry.hash, settings.getLastKnownExamsHash())
        assertEquals(1, dao.getRemoteExams().size)
    }

    @Test
    fun failedExamDownloadLeavesTimetableImportAndKnownHashIntact() = runTest {
        val dao = FakeScheduleDao()
        val settings = SettingsRepository(InMemoryPreferences())
        settings.setSelectedFaculty("university", "faculty")
        settings.setLastKnownExamsHash("known-exam-version")
        val api = ExamFeed().apply { body = null }
        val repository = ImportRepository(dao, apiService = api, settingsRepository = settings)

        repository.importSubjects(listOf(remoteSelection()))

        assertEquals("CS101-ALT", dao.subjects.single().code)
        assertTrue(dao.getRemoteExams().isEmpty())
        assertTrue(api.requestedFiles.isNotEmpty())
        assertEquals("known-exam-version", settings.getLastKnownExamsHash())
    }

    @Test
    fun additionalSubjectsReceiveExamsEvenWhenTheFeedHashIsAlreadyKnown() = runTest {
        val dao = FakeScheduleDao()
        val settings = SettingsRepository(InMemoryPreferences())
        settings.setSelectedFaculty("university", "faculty")
        val api = ExamFeed()
        settings.setLastKnownExamsHash(api.entry.hash)
        val repository = ImportRepository(dao, apiService = api, settingsRepository = settings)

        repository.importSubjects(listOf(remoteSelection()))

        assertEquals(dao.subjects.single().id, dao.getRemoteExams().single().subjectId)
    }

    @Test
    fun backgroundSyncRecoversFailedImportEvenWhenTheFeedHashIsUnchanged() = runTest {
        val dao = FakeScheduleDao()
        val settings = SettingsRepository(InMemoryPreferences())
        settings.setSelectedFaculty("university", "faculty")
        val api = ExamFeed().apply { body = null }
        settings.setLastKnownExamsHash(api.entry.hash)
        val repository = ImportRepository(dao, apiService = api, settingsRepository = settings)
        repository.importSubjects(listOf(remoteSelection()))
        assertTrue(settings.examsImportNeedsSyncFlow.first())

        api.body = api.file
        val workResult =
            ScheduleUpdateWorker.runBackgroundSync(
                context = null,
                settingsRepository = settings,
                importRepository = repository,
                apiService = api,
                onExamChanges = { error("Initial insertion should be silent") },
                onTimetableChanges = { error("Expected an exam-only update") },
            )

        assertEquals(ListenableWorker.Result.success(), workResult)
        assertEquals(false, settings.examsImportNeedsSyncFlow.first())
        assertEquals(dao.subjects.single().id, dao.getRemoteExams().single().subjectId)
    }

    @Test
    fun transientCatalogFailureDuringImportMarksExamsForRetry() = runTest {
        val dao = FakeScheduleDao()
        val settings = SettingsRepository(InMemoryPreferences())
        settings.setSelectedFaculty("university", "faculty")
        val api = ExamFeed().apply { catalogAvailable = false }
        settings.setLastKnownExamsHash(api.entry.hash)
        val repository = ImportRepository(dao, apiService = api, settingsRepository = settings)

        repository.importSubjects(listOf(remoteSelection()))

        assertTrue(settings.examsImportNeedsSyncFlow.first())
        assertTrue(dao.getRemoteExams().isEmpty())
    }

    @Test
    fun catalogWithoutExamFeedDoesNotMarkRetry() = runTest {
        val dao = FakeScheduleDao()
        val settings = SettingsRepository(InMemoryPreferences())
        settings.setSelectedFaculty("university", "faculty")
        val api = ExamFeed().apply { includeExamsEntry = false }
        val repository = ImportRepository(dao, apiService = api, settingsRepository = settings)

        repository.importSubjects(listOf(remoteSelection()))

        assertEquals(false, settings.examsImportNeedsSyncFlow.first())
    }

    @Test
    fun importAndBackgroundExamSyncUseOneShotAndProjectionQueriesWithoutSlotFlow() = runTest {
        val dao = FakeScheduleDao()
        val settings = SettingsRepository(InMemoryPreferences())
        settings.setSelectedFaculty("university", "faculty")
        val api = ExamFeed()
        val repository = ImportRepository(dao, apiService = api, settingsRepository = settings)

        repository.importSubjects(listOf(remoteSelection()))

        assertEquals(0, dao.getAllSubjectsWithSlotsCalls)
        assertEquals(1, dao.getAllSubjectsCalls)
        assertEquals(1, dao.getSubjectsForExamSyncCalls)

        settings.setLastKnownExamsHash("stale-hash")
        val workResult =
            ScheduleUpdateWorker.runBackgroundSync(
                context = null,
                settingsRepository = settings,
                importRepository = repository,
                apiService = api,
                onExamChanges = {},
                onTimetableChanges = { error("Expected an exam-only update") },
            )

        assertEquals(ListenableWorker.Result.success(), workResult)
        assertEquals(0, dao.getAllSubjectsWithSlotsCalls)
        assertEquals(1, dao.getAllSubjectsCalls)
        assertEquals(2, dao.getSubjectsForExamSyncCalls)
    }

    private fun remoteSelection(): SelectedSubject {
        val subject = JsonSubject("CS101-ALT", "Programming", semester = 1)
        val group = JsonGroup("A", listOf(subject))
        val schema =
            ScheduleJsonSchema(years = listOf(JsonYear("First year", groups = listOf(group))))
                .withRemoteFaculty(
                    ImportFile(
                        id = "university_faculty_1C",
                        title = "Semester one",
                        sourceType = ImportSourceType.REMOTE,
                        universityId = "university",
                        facultyId = "faculty",
                    )
                )
        return SelectedSubject(schema.years.single().groups.single().subjects.single(), "First year A")
    }
}

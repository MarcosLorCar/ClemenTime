package com.marcoslorcar.clementime.data.importing.repository

import androidx.work.ListenableWorker
import com.marcoslorcar.clementime.data.SettingsRepository
import com.marcoslorcar.clementime.data.importing.model.ExamsCatalogEntry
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
import com.marcoslorcar.clementime.worker.FcmTopicManager
import com.marcoslorcar.clementime.worker.ScheduleUpdateWorker
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun coldOnlineImportWithCatalogMetadataPerformsSingleExamRequestAndCachesPayload() = runTest {
        val cacheDir = Files.createTempDirectory("exam_import_cold_online").toFile()
        try {
            val dao = FakeScheduleDao()
            val settings = SettingsRepository(InMemoryPreferences())
            settings.setSelectedFaculty("university", "faculty")
            val api = ExamFeed()
            val repository =
                ImportRepository(
                    dao = dao,
                    apiService = api,
                    settingsRepository = settings,
                    cacheDirOverride = cacheDir,
                )
            val sourceFile = onlineImportFile(examsEntry = api.entry)

            repository.importSubjects(listOf(remoteSelection()), sourceFile = sourceFile)

            assertEquals(0, api.requestedCatalogUrls.size)
            assertEquals(1, api.requestedFiles.size)
            assertEquals(dao.subjects.single().id, dao.getRemoteExams().single().subjectId)
            assertEquals(api.entry.hash, settings.getLastKnownExamsHash())
            assertTrue(File(cacheDir, "exams_university_faculty.json").exists())
            assertTrue(File(cacheDir, "exams_university_faculty.sha256").exists())
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun warmOnlineRepeatImportPerformsZeroRequestsAndPopulatesNewSubjectExamsFromCache() = runTest {
        val cacheDir = Files.createTempDirectory("exam_import_warm_online").toFile()
        try {
            val dao = FakeScheduleDao()
            val settings = SettingsRepository(InMemoryPreferences())
            settings.setSelectedFaculty("university", "faculty")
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
                    cacheDirOverride = cacheDir,
                )
            val sourceFile = onlineImportFile(examsEntry = api.entry)

            // Cold import populates disk cache with 1 HTTPS request (exams.json only).
            repository.importSubjects(listOf(remoteSelection("CS101-ALT", "Programming")), sourceFile = sourceFile)
            assertEquals(0, api.requestedCatalogUrls.size)
            assertEquals(1, api.requestedFiles.size)
            assertEquals(1, dao.getRemoteExams().size)

            // Warm repeat import adds a second subject with 0 HTTPS requests and reconciles exams locally.
            repository.importSubjects(listOf(remoteSelection("CS102", "Algorithms")), sourceFile = sourceFile)

            assertEquals(0, api.requestedCatalogUrls.size)
            assertEquals(1, api.requestedFiles.size)
            assertEquals(2, dao.getRemoteExams().size)
            val algorithmsId = dao.subjects.first { it.code == "CS102" }.id
            assertTrue(dao.getRemoteExams().any { it.subjectId == algorithmsId && it.remoteKey == secondExam.id })
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun onlineImportIgnoresCorruptedExamCacheAndRefetchesVerifiedPayload() = runTest {
        val cacheDir = Files.createTempDirectory("exam_import_corrupted_online").toFile()
        try {
            val dao = FakeScheduleDao()
            val settings = SettingsRepository(InMemoryPreferences())
            settings.setSelectedFaculty("university", "faculty")
            val api = ExamFeed()
            val repository =
                ImportRepository(
                    dao = dao,
                    apiService = api,
                    settingsRepository = settings,
                    cacheDirOverride = cacheDir,
                )
            val sourceFile = onlineImportFile(examsEntry = api.entry)

            // Seed corrupted payload with a bogus hash-mismatched file.
            File(cacheDir, "exams_university_faculty.json").writeText("not-valid-or-tampered")
            File(cacheDir, "exams_university_faculty.sha256").writeText(api.entry.hash)

            repository.importSubjects(listOf(remoteSelection()), sourceFile = sourceFile)

            assertEquals(0, api.requestedCatalogUrls.size)
            assertEquals(1, api.requestedFiles.size)
            assertEquals(dao.subjects.single().id, dao.getRemoteExams().single().subjectId)
            assertEquals(api.entry.hash, settings.getLastKnownExamsHash())
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun offlineCachedImportWithoutExamCachePerformsZeroRequestsAndMarksNeedsSync() = runTest {
        val cacheDir = Files.createTempDirectory("exam_import_offline_miss").toFile()
        try {
            val dao = FakeScheduleDao()
            val settings = SettingsRepository(InMemoryPreferences())
            settings.setSelectedFaculty("university", "faculty")
            val api =
                ExamFeed().apply {
                    catalogAvailable = false
                    body = null
                }
            val repository =
                ImportRepository(
                    dao = dao,
                    apiService = api,
                    settingsRepository = settings,
                    cacheDirOverride = cacheDir,
                )
            val offlineFile = offlineImportFile()

            repository.importSubjects(listOf(remoteSelection()), sourceFile = offlineFile)

            assertEquals(0, api.requestedCatalogUrls.size)
            assertEquals(0, api.requestedFiles.size)
            assertTrue(dao.getRemoteExams().isEmpty())
            assertTrue(settings.examsImportNeedsSyncFlow.first())
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun offlineCachedImportWithVerifiedExamCacheReconcilesLocallyWithZeroRequests() = runTest {
        val cacheDir = Files.createTempDirectory("exam_import_offline_hit").toFile()
        try {
            val dao = FakeScheduleDao()
            val settings = SettingsRepository(InMemoryPreferences())
            settings.setSelectedFaculty("university", "faculty")
            val api = ExamFeed()
            val cache = RemoteScheduleCache(Json)
            cache.cacheFacultyExamsInDir(
                cacheDir = cacheDir,
                universityId = "university",
                facultyId = "faculty",
                rawBytes = api.file.toByteArray(Charsets.UTF_8),
                expectedHash = api.entry.hash,
            )
            api.catalogAvailable = false
            api.body = null
            val repository =
                ImportRepository(
                    dao = dao,
                    apiService = api,
                    settingsRepository = settings,
                    cacheDirOverride = cacheDir,
                )

            repository.importSubjects(listOf(remoteSelection()), sourceFile = offlineImportFile())

            assertEquals(0, api.requestedCatalogUrls.size)
            assertEquals(0, api.requestedFiles.size)
            assertEquals(dao.subjects.single().id, dao.getRemoteExams().single().subjectId)
            assertEquals(api.entry.hash, settings.getLastKnownExamsHash())
            assertFalse(settings.examsImportNeedsSyncFlow.first())
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun offlineCachedImportRejectsCorruptedExamCacheAndMarksNeedsSync() = runTest {
        val cacheDir = Files.createTempDirectory("exam_import_offline_corrupted").toFile()
        try {
            val dao = FakeScheduleDao()
            val settings = SettingsRepository(InMemoryPreferences())
            settings.setSelectedFaculty("university", "faculty")
            val api =
                ExamFeed().apply {
                    catalogAvailable = false
                    body = null
                }
            File(cacheDir, "exams_university_faculty.json").writeText("[]")
            File(cacheDir, "exams_university_faculty.sha256").writeText(api.entry.hash)
            val repository =
                ImportRepository(
                    dao = dao,
                    apiService = api,
                    settingsRepository = settings,
                    cacheDirOverride = cacheDir,
                )

            repository.importSubjects(listOf(remoteSelection()), sourceFile = offlineImportFile())

            assertEquals(0, api.requestedCatalogUrls.size)
            assertEquals(0, api.requestedFiles.size)
            assertTrue(dao.getRemoteExams().isEmpty())
            assertTrue(settings.examsImportNeedsSyncFlow.first())
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun onlineImportWithCatalogDecisionOfNoExamsSkipsNetworkAndDoesNotMarkSync() = runTest {
        val cacheDir = Files.createTempDirectory("exam_import_no_feed").toFile()
        try {
            val dao = FakeScheduleDao()
            val settings = SettingsRepository(InMemoryPreferences())
            settings.setSelectedFaculty("university", "faculty")
            val api = ExamFeed().apply { includeExamsEntry = false }
            val repository =
                ImportRepository(
                    dao = dao,
                    apiService = api,
                    settingsRepository = settings,
                    cacheDirOverride = cacheDir,
                )

            repository.importSubjects(listOf(remoteSelection()), sourceFile = onlineImportFile(examsEntry = null))

            assertEquals(0, api.requestedCatalogUrls.size)
            assertEquals(0, api.requestedFiles.size)
            assertFalse(settings.examsImportNeedsSyncFlow.first())
            assertEquals("", settings.getLastKnownExamsHash())
            assertEquals("university/faculty", settings.examsCheckedFacultyKeyFlow.first())
            assertFalse(FcmTopicManager.shouldEnqueueExamBackfill(settings))
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun firstImportWithoutExamFeedCommitsCheckedKeyWhenFacultyLinksAndResetsOnSwitch() = runTest {
        val dao = FakeScheduleDao()
        val settings = SettingsRepository(InMemoryPreferences())
        val api = ExamFeed().apply { includeExamsEntry = false }
        val repository = ImportRepository(dao, apiService = api, settingsRepository = settings)

        repository.importSubjects(listOf(remoteSelection()), sourceFile = onlineImportFile(examsEntry = null))
        assertEquals("", settings.examsCheckedFacultyKeyFlow.first())

        settings.setSelectedFaculty("university", "faculty")
        assertEquals("", settings.getLastKnownExamsHash())
        assertEquals("university/faculty", settings.examsCheckedFacultyKeyFlow.first())
        assertFalse(settings.examsImportNeedsSyncFlow.first())
        assertFalse(FcmTopicManager.shouldEnqueueExamBackfill(settings))

        settings.setSelectedFaculty("university", "other-faculty")
        assertEquals("", settings.examsCheckedFacultyKeyFlow.first())
        assertTrue(FcmTopicManager.shouldEnqueueExamBackfill(settings))
    }

    @Test
    fun backgroundSyncPopulatesExamCacheSoSubsequentRepeatImportMakesZeroRequests() = runTest {
        val cacheDir = Files.createTempDirectory("exam_import_bg_sync_cache").toFile()
        try {
            val dao = FakeScheduleDao()
            val settings = SettingsRepository(InMemoryPreferences())
            settings.setSelectedFaculty("university", "faculty")
            val api = ExamFeed()
            val repository =
                ImportRepository(
                    dao = dao,
                    apiService = api,
                    settingsRepository = settings,
                    cacheDirOverride = cacheDir,
                )

            val workResult =
                ScheduleUpdateWorker.runBackgroundSync(
                    context = null,
                    settingsRepository = settings,
                    importRepository = repository,
                    apiService = api,
                    onExamChanges = { error("Initial sync should be silent") },
                    onTimetableChanges = { error("Expected an exam-only update") },
                )
            assertEquals(ListenableWorker.Result.success(), workResult)
            assertEquals(1, api.requestedFiles.size)

            api.requestedCatalogUrls.clear()
            api.requestedFiles.clear()

            repository.importSubjects(listOf(remoteSelection()), sourceFile = onlineImportFile(examsEntry = api.entry))

            assertEquals(0, api.requestedCatalogUrls.size)
            assertEquals(0, api.requestedFiles.size)
            assertEquals(dao.subjects.single().id, dao.getRemoteExams().single().subjectId)
        } finally {
            cacheDir.deleteRecursively()
        }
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

    @Test
    fun legacyCatalogFallbackImportMarksExamsImportNeedsSyncWithoutNetworkCall() = runTest {
        val dao = FakeScheduleDao()
        val settings = SettingsRepository(InMemoryPreferences())
        settings.setSelectedFaculty("university", "faculty")
        val api = ExamFeed().apply { includeExamsEntry = false }
        val repository = ImportRepository(dao, apiService = api, settingsRepository = settings)
        val legacyFile = onlineImportFile(examsEntry = null).copy(isLegacyFallback = true)

        repository.importSubjects(listOf(remoteSelection()), sourceFile = legacyFile)

        assertEquals(0, api.requestedCatalogUrls.size)
        assertEquals(0, api.requestedFiles.size)
        assertTrue(dao.getRemoteExams().isEmpty())
        assertTrue(settings.examsImportNeedsSyncFlow.first())
    }

    @Test
    fun sourceFileWithBlankFacultyIdIsIgnoredAndFallsBackToFacultyLookup() = runTest {
        val dao = FakeScheduleDao()
        val settings = SettingsRepository(InMemoryPreferences())
        settings.setSelectedFaculty("university", "faculty")
        val api = ExamFeed()
        val repository = ImportRepository(dao, apiService = api, settingsRepository = settings)
        val unmatchedFile =
            ImportFile(
                id = "custom_or_legacy",
                title = "Semester one",
                sourceType = ImportSourceType.REMOTE,
                universityId = "university",
                facultyId = "",
                examsEntry = null,
                effectiveBaseUrl = "https://example.test/dist",
                isOfflineFallback = true,
            )

        repository.importSubjects(listOf(remoteSelection()), sourceFile = unmatchedFile)

        assertEquals(1, api.requestedCatalogUrls.size)
        assertEquals(1, api.requestedFiles.size)
        assertEquals(dao.subjects.single().id, dao.getRemoteExams().single().subjectId)
        assertEquals(api.entry.hash, settings.getLastKnownExamsHash())
        assertFalse(settings.examsImportNeedsSyncFlow.first())
    }

    @Test
    fun offlineCachedImportRejectsStaleExamCacheWhenPreviousHashDiffers() = runTest {
        val cacheDir = Files.createTempDirectory("exam_import_offline_stale").toFile()
        try {
            val dao = FakeScheduleDao()
            val settings = SettingsRepository(InMemoryPreferences())
            settings.setSelectedFaculty("university", "faculty")
            val api = ExamFeed()
            val cache = RemoteScheduleCache(Json)
            cache.cacheFacultyExamsInDir(
                cacheDir = cacheDir,
                universityId = "university",
                facultyId = "faculty",
                rawBytes = api.file.toByteArray(Charsets.UTF_8),
                expectedHash = api.entry.hash,
            )
            // Room/DataStore already knows a newer exams hash than the stale disk cache.
            settings.setLastKnownExamsHash("newer-exams-hash")
            api.catalogAvailable = false
            api.body = null
            val repository =
                ImportRepository(
                    dao = dao,
                    apiService = api,
                    settingsRepository = settings,
                    cacheDirOverride = cacheDir,
                )

            repository.importSubjects(listOf(remoteSelection()), sourceFile = offlineImportFile())

            assertEquals(0, api.requestedCatalogUrls.size)
            assertEquals(0, api.requestedFiles.size)
            assertTrue(dao.getRemoteExams().isEmpty())
            assertEquals("newer-exams-hash", settings.getLastKnownExamsHash())
            assertTrue(settings.examsImportNeedsSyncFlow.first())
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun offlineCachedImportReusesVerifiedCacheWhenPreviousHashMatches() = runTest {
        val cacheDir = Files.createTempDirectory("exam_import_offline_matching_hash").toFile()
        try {
            val dao = FakeScheduleDao()
            val settings = SettingsRepository(InMemoryPreferences())
            settings.setSelectedFaculty("university", "faculty")
            val api = ExamFeed()
            val cache = RemoteScheduleCache(Json)
            cache.cacheFacultyExamsInDir(
                cacheDir = cacheDir,
                universityId = "university",
                facultyId = "faculty",
                rawBytes = api.file.toByteArray(Charsets.UTF_8),
                expectedHash = api.entry.hash,
            )
            settings.setLastKnownExamsHash(api.entry.hash)
            api.catalogAvailable = false
            api.body = null
            val repository =
                ImportRepository(
                    dao = dao,
                    apiService = api,
                    settingsRepository = settings,
                    cacheDirOverride = cacheDir,
                )

            repository.importSubjects(listOf(remoteSelection()), sourceFile = offlineImportFile())

            assertEquals(0, api.requestedCatalogUrls.size)
            assertEquals(0, api.requestedFiles.size)
            assertEquals(dao.subjects.single().id, dao.getRemoteExams().single().subjectId)
            assertEquals(api.entry.hash, settings.getLastKnownExamsHash())
            assertFalse(settings.examsImportNeedsSyncFlow.first())
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    private fun onlineImportFile(examsEntry: ExamsCatalogEntry?): ImportFile =
        ImportFile(
            id = "university_faculty_1C",
            title = "Semester one",
            sourceType = ImportSourceType.REMOTE,
            universityId = "university",
            facultyId = "faculty",
            examsEntry = examsEntry,
            effectiveBaseUrl = "https://example.test/dist",
            isOfflineFallback = false,
        )

    private fun offlineImportFile(): ImportFile =
        ImportFile(
            id = "university_faculty_1C",
            title = "Semester one",
            sourceType = ImportSourceType.REMOTE,
            universityId = "university",
            facultyId = "faculty",
            isCached = true,
            examsEntry = null,
            effectiveBaseUrl = null,
            isOfflineFallback = true,
        )

    private fun remoteSelection(
        code: String = "CS101-ALT",
        name: String = "Programming",
    ): SelectedSubject {
        val subject = JsonSubject(code, name, semester = 1)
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

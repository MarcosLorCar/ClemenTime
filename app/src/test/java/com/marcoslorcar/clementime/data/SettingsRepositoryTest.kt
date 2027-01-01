package com.marcoslorcar.clementime.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.marcoslorcar.clementime.BuildConfig
import com.marcoslorcar.clementime.data.importing.model.RemoteImportFaculty
import com.marcoslorcar.clementime.testing.InMemoryPreferences
import com.marcoslorcar.clementime.utils.DAY_END_TIME
import com.marcoslorcar.clementime.utils.DAY_START_TIME
import com.marcoslorcar.clementime.worker.FcmTopicManager
import java.io.IOException
import java.time.LocalTime
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsRepositoryTest {

    @Test
    fun newInstallSkipsNewsAndDebugSimulationSurvivesRestart() = runTest {
        val store = InMemoryPreferences()
        val repository = SettingsRepository(store)
        assertFalse(repository.hasPendingWhatsNew())
        repository.setOnboardingCompleted(true)
        assertFalse(repository.hasPendingWhatsNew())
        repository.resetWhatsNewForDebug()
        val reopened = SettingsRepository(store)
        assertEquals(BuildConfig.DEBUG, reopened.hasPendingWhatsNew())
        reopened.markWhatsNewSeen()
        assertFalse(SettingsRepository(store).hasPendingWhatsNew())
    }

    @Test
    fun existingInstallReceivesEachAnnouncementOnce() = runTest {
        val store = InMemoryPreferences()
        store.edit { it[booleanPreferencesKey("is_onboarding_completed")] = true }
        val repository = SettingsRepository(store)
        assertTrue(repository.hasPendingWhatsNew())
        repository.markWhatsNewSeen()
        assertFalse(SettingsRepository(store).hasPendingWhatsNew())
        store.edit { it[stringPreferencesKey("seen_whats_new")] = "previous_feature" }
        assertTrue(repository.hasPendingWhatsNew())
    }

    @Test
    fun calendarHintRespectsHelpSettingAndFirstInteraction() = runTest {
        val store = InMemoryPreferences()
        val repository = SettingsRepository(store)
        assertTrue(repository.showExamCalendarHintFlow.first())
        repository.setOnboardingTooltipsEnabled(false)
        assertFalse(repository.showExamCalendarHintFlow.first())
        repository.setOnboardingTooltipsEnabled(true)
        repository.markExamCalendarHintSeen()
        assertFalse(SettingsRepository(store).showExamCalendarHintFlow.first())
        repository.resetOnboardingAndTooltips()
        assertTrue(repository.showExamCalendarHintFlow.first())
    }

    @Test
    fun examHashIsClearedWhenFacultySwitchesOrUnlinks() = runTest {
        val repository = SettingsRepository(InMemoryPreferences())
        repository.setSelectedFaculty("university", "faculty")
        repository.setLastKnownExamsHash("first")
        repository.setSelectedFaculty("UNIVERSITY", "Faculty", facultyName = "Updated name")
        assertEquals("first", repository.getLastKnownExamsHash())

        repository.setSelectedFaculty("other-university", "faculty")
        assertEquals("", repository.lastKnownExamsHashFlow.first())

        repository.setLastKnownExamsHash("second")
        repository.setSelectedFaculty("", "")
        assertEquals("", repository.getLastKnownExamsHash())
    }

    @Test
    fun resetScheduleHashesAlsoClearsKnownExamHash() = runTest {
        val repository = SettingsRepository(InMemoryPreferences())
        repository.setLastKnownExamsHash("first")
        repository.resetScheduleHashes()
        assertEquals("", repository.getLastKnownExamsHash())
    }

    @Test
    fun selectedExamConvocatoria_defaultsNullAndPersistsExplicitChoices() = runTest {
        val repository = SettingsRepository(InMemoryPreferences())
        assertNull(repository.selectedExamConvocatoriaFlow.first())

        repository.setSelectedExamConvocatoria("Extraordinaria")
        assertEquals("Extraordinaria", repository.selectedExamConvocatoriaFlow.first())

        repository.setSelectedExamConvocatoria("")
        assertEquals("", repository.selectedExamConvocatoriaFlow.first())
    }

    @Test
    fun defaultUniversityAndFaculty_emitsEmptyOnFreshInstall() = runTest {
        val repository = SettingsRepository(null)
        val uni = repository.selectedUniversityIdFlow.first()
        val faculty = repository.selectedFacultyIdFlow.first()
        val uniName = repository.selectedUniversityNameFlow.first()
        val facultyName = repository.selectedFacultyNameFlow.first()
        val prefix = repository.selectedFcmTopicPrefixFlow.first()
        assertEquals("", uni)
        assertEquals("", faculty)
        assertEquals("", uniName)
        assertEquals("", facultyName)
        assertEquals("", prefix)
    }

    @Test
    fun resolveSelectedUniversityAndFaculty_migratesLegacyHashesOrDefaultsEmpty() {
        // Fresh install: stored ID null/blank and no legacy hashes -> ""
        assertEquals("", resolveSelectedUniversityId(null, null, null))
        assertEquals("", resolveSelectedUniversityId("", "", ""))
        assertEquals("", resolveSelectedFacultyId(null, null, null))
        assertEquals("", resolveSelectedFacultyId("", "", ""))

        // Legacy user with saved hash 1 or 2 -> "uclm" / "esi"
        assertEquals(
            SettingsRepository.LEGACY_FALLBACK_UNIVERSITY_ID,
            resolveSelectedUniversityId(null, "abc123", null),
        )
        assertEquals(
            SettingsRepository.LEGACY_FALLBACK_FACULTY_ID,
            resolveSelectedFacultyId(null, null, "def456"),
        )

        // Explicit stored ID wins even if legacy hashes exist
        assertEquals(
            "upm",
            resolveSelectedUniversityId("upm", "abc123", "def456"),
        )
        assertEquals(
            "etsiinf",
            resolveSelectedFacultyId("etsiinf", "abc123", "def456"),
        )
    }

    @Test
    fun selectedUniversityAndFacultyNameFlows_resolveLegacyFallbacksAndExplicitNames() = runTest {
        val store = InMemoryPreferences()
        val repository = SettingsRepository(store)

        // Legacy schedule hash 1 triggers UCLM / ESI fallback names when IDs and names are absent.
        store.edit { it[stringPreferencesKey("last_known_schedule_hash_1")] = "hash-1" }
        assertEquals(SettingsRepository.LEGACY_FALLBACK_UNIVERSITY_ID, repository.selectedUniversityIdFlow.first())
        assertEquals(SettingsRepository.LEGACY_FALLBACK_FACULTY_ID, repository.selectedFacultyIdFlow.first())
        assertEquals("UCLM", repository.selectedUniversityNameFlow.first())
        assertEquals("Escuela Superior de Informática (ESI)", repository.selectedFacultyNameFlow.first())

        // Legacy schedule hash 2 alone also triggers the fallback names.
        store.edit {
            it.remove(stringPreferencesKey("last_known_schedule_hash_1"))
            it[stringPreferencesKey("last_known_schedule_hash_2")] = "hash-2"
        }
        assertEquals("UCLM", repository.selectedUniversityNameFlow.first())
        assertEquals("Escuela Superior de Informática (ESI)", repository.selectedFacultyNameFlow.first())

        // Explicit stored names take precedence over legacy fallbacks.
        store.edit {
            it[stringPreferencesKey("selected_university_name")] = "Universidad Politécnica"
            it[stringPreferencesKey("selected_faculty_name")] = "ETSIInf"
        }
        assertEquals("Universidad Politécnica", repository.selectedUniversityNameFlow.first())
        assertEquals("ETSIInf", repository.selectedFacultyNameFlow.first())

        // Explicit stored IDs suppress legacy fallback names when stored names are absent.
        store.edit {
            it[stringPreferencesKey("selected_university_id")] = "upm"
            it[stringPreferencesKey("selected_faculty_id")] = "etsiinf"
            it.remove(stringPreferencesKey("selected_university_name"))
            it.remove(stringPreferencesKey("selected_faculty_name"))
        }
        assertEquals("", repository.selectedUniversityNameFlow.first())
        assertEquals("", repository.selectedFacultyNameFlow.first())
    }

    @Test
    fun selectedNameFlows_preserveBlankStoredNameWhenLegacyFallbackDoesNotTrigger() = runTest {
        val store = InMemoryPreferences()
        val repository = SettingsRepository(store)
        store.edit {
            it[stringPreferencesKey("selected_university_name")] = "   "
            it[stringPreferencesKey("selected_faculty_name")] = "  "
        }

        assertEquals("   ", repository.selectedUniversityNameFlow.first())
        assertEquals("  ", repository.selectedFacultyNameFlow.first())
    }

    @Test
    fun setSelectedFaculty_trimsValuesAndRemovesBlankOptionalFields() = runTest {
        val store = InMemoryPreferences()
        val repository = SettingsRepository(store)

        repository.setSelectedFaculty(
            universityId = "  upm  ",
            facultyId = "  etsiinf  ",
            universityName = "  Universidad Politécnica de Madrid  ",
            facultyName = "  ETSIInf  ",
            fcmTopicPrefix = "  upm_etsiinf  ",
        )

        assertEquals("upm", repository.selectedUniversityIdFlow.first())
        assertEquals("etsiinf", repository.selectedFacultyIdFlow.first())
        assertEquals("Universidad Politécnica de Madrid", repository.selectedUniversityNameFlow.first())
        assertEquals("ETSIInf", repository.selectedFacultyNameFlow.first())
        assertEquals("upm_etsiinf", repository.selectedFcmTopicPrefixFlow.first())

        // Blank or null optional fields remove previously stored preference keys.
        repository.setSelectedFaculty(
            universityId = "upm",
            facultyId = "etsiinf",
            universityName = "   ",
            facultyName = null,
            fcmTopicPrefix = "",
        )

        assertEquals("", repository.selectedUniversityNameFlow.first())
        assertEquals("", repository.selectedFacultyNameFlow.first())
        assertEquals("", repository.selectedFcmTopicPrefixFlow.first())
    }

    @Test
    fun fcmTopicManager_topicFor_handlesCustomPrefixAndFallbacks() {
        assertEquals(
            "sched_uclm_esi",
            FcmTopicManager.topicFor("uclm", "esi"),
        )
        assertEquals(
            "sched_uclm_medicina_cr",
            FcmTopicManager.topicFor("UCLM", "Medicina CR", "uclm_medicina_cr"),
        )
        assertEquals(
            "sched_upm_etsiinf",
            FcmTopicManager.topicFor("upm", "etsiinf", "sched_UPM ETSiInf"),
        )
    }

    @Test
    fun defaultSyncModeAndFcmDefaults_fallbacksToDefaults() = runTest {
        val repository = SettingsRepository(null)
        val syncMode = repository.syncModeFlow.first()
        val topic = repository.subscribedFcmTopicFlow.first()
        val subjectHashes = repository.getLastRemoteSubjectHashesFlow(1).first()
        assertEquals(SyncMode.ONLINE, syncMode)
        assertNull(topic)
        assertTrue(subjectHashes.isEmpty())
    }

    @Test
    fun resolveLegacySyncMode_migratesV133UsersAccurately() {
        // Explicit sync_mode wins over legacy interval keys
        assertEquals(
            SyncMode.OFFLINE,
            resolveLegacySyncMode("OFFLINE", explicitMinutes = 360, explicitHours = 6),
        )
        assertEquals(
            SyncMode.ONLINE,
            resolveLegacySyncMode("ONLINE", explicitMinutes = 0, explicitHours = 0),
        )
        // Fresh or v1.3.3 default (never touched interval setting) -> ONLINE (zero-friction FCM)
        assertEquals(
            SyncMode.ONLINE,
            resolveLegacySyncMode(null, explicitMinutes = null, explicitHours = null),
        )
        // Legacy user with periodic polling enabled -> ONLINE
        assertEquals(
            SyncMode.ONLINE,
            resolveLegacySyncMode(null, explicitMinutes = 360, explicitHours = 6),
        )
        // Legacy user who explicitly turned auto-update off (0) -> OFFLINE
        assertEquals(
            SyncMode.OFFLINE,
            resolveLegacySyncMode(null, explicitMinutes = 0, explicitHours = 0),
        )
        assertEquals(
            SyncMode.OFFLINE,
            resolveLegacySyncMode(null, explicitMinutes = null, explicitHours = 0),
        )
    }

    @Test
    fun saveRemoteImportHashes_persistsScheduleAndMergesSubjectHashesInSingleEdit() = runTest {
        val store = InMemoryPreferences()
        val repository = SettingsRepository(store)
        repository.setLastRemoteSubjectHashes(1, mapOf("OLD1" to "old-h1", "SO" to "so-v1"))
        repository.setLastRemoteSubjectHashes(2, mapOf("OLD2" to "old-h2"))
        val updatesBefore = store.updateCount

        repository.saveRemoteImportHashes(
            scheduleHashesBySemester = mapOf(1 to "sched-h1", 2 to "sched-h2", 3 to "   "),
            subjectHashesBySemester =
                mapOf(
                    1 to mapOf("SO" to "so-v2", "RED" to "red-v1"),
                    2 to mapOf("BD" to "bd-v1"),
                    3 to emptyMap(),
                ),
        )

        assertEquals(1, store.updateCount - updatesBefore)
        assertEquals("sched-h1", repository.getLastKnownScheduleHashFlow(1).first())
        assertEquals("sched-h2", repository.getLastKnownScheduleHashFlow(2).first())
        assertEquals("", repository.getLastKnownScheduleHashFlow(3).first())
        assertEquals(
            mapOf("OLD1" to "old-h1", "SO" to "so-v2", "RED" to "red-v1"),
            repository.getLastRemoteSubjectHashesFlow(1).first(),
        )
        assertEquals(
            mapOf("OLD2" to "old-h2", "BD" to "bd-v1"),
            repository.getLastRemoteSubjectHashesFlow(2).first(),
        )
        assertTrue(repository.getLastRemoteSubjectHashesFlow(3).first().isEmpty())
    }

    @Test
    fun saveRemoteImportHashes_skipsEditWhenNoValidUpdatesExist() = runTest {
        val store = InMemoryPreferences()
        val repository = SettingsRepository(store)

        repository.saveRemoteImportHashes(
            scheduleHashesBySemester = mapOf(1 to "", 2 to "   "),
            subjectHashesBySemester = mapOf(1 to emptyMap(), 2 to emptyMap()),
        )

        assertEquals(0, store.updateCount)
    }

    @Test
    fun defaultDayBounds_emitCanonicalStartAndEndTimesOnFreshInstall() = runTest {
        for (repository in listOf(SettingsRepository(InMemoryPreferences()), SettingsRepository(null))) {
            assertEquals(8, repository.dayStartHourFlow.first())
            assertEquals(30, repository.dayStartMinuteFlow.first())
            assertEquals(21, repository.dayEndHourFlow.first())
            assertEquals(30, repository.dayEndMinuteFlow.first())
            assertEquals(DAY_START_TIME.hour, repository.dayStartHourFlow.first())
            assertEquals(DAY_START_TIME.minute, repository.dayStartMinuteFlow.first())
            assertEquals(DAY_END_TIME.hour, repository.dayEndHourFlow.first())
            assertEquals(DAY_END_TIME.minute, repository.dayEndMinuteFlow.first())
        }
    }

    @Test
    fun readImportLibraryPreferences_readsDataStoreOnceAndResolvesExplicitAndLegacyValues() = runTest {
        val backing = InMemoryPreferences()
        var readCount = 0
        val countingStore =
            object : DataStore<Preferences> by backing {
                override val data: Flow<Preferences>
                    get() = backing.data.onStart { readCount++ }
            }
        val repository = SettingsRepository(countingStore)

        // Fresh install defaults in a single read
        val initial = repository.readImportLibraryPreferences()
        assertEquals(1, readCount)
        assertEquals(SettingsRepository.DEFAULT_GITHUB_REPO_BASE_URL, initial.githubRepoBaseUrl)
        assertEquals("", initial.selectedUniversityId)
        assertEquals("", initial.selectedFacultyId)

        // Legacy schedule hash triggers legacy UCLM/ESI fallback in a single read
        backing.edit { it[stringPreferencesKey("last_known_schedule_hash_1")] = "legacy-hash" }
        val legacy = repository.readImportLibraryPreferences()
        assertEquals(2, readCount)
        assertEquals(SettingsRepository.LEGACY_FALLBACK_UNIVERSITY_ID, legacy.selectedUniversityId)
        assertEquals(SettingsRepository.LEGACY_FALLBACK_FACULTY_ID, legacy.selectedFacultyId)

        // Explicit custom URL and faculty override legacy fallbacks in a single read
        repository.setGithubRepoBaseUrl("https://example.com/custom/")
        repository.setSelectedFaculty("upm", "etsiinf")
        val explicit = repository.readImportLibraryPreferences()
        assertEquals(3, readCount)
        assertEquals("https://example.com/custom/", explicit.githubRepoBaseUrl)
        assertEquals("upm", explicit.selectedUniversityId)
        assertEquals("etsiinf", explicit.selectedFacultyId)
    }

    @Test
    fun readImportLibraryPreferences_returnsDefaultsWhenStoreNullOrFailing() = runTest {
        val nullRepo = SettingsRepository(null)
        assertEquals(ImportLibraryPreferences(), nullRepo.readImportLibraryPreferences())

        val failingStore =
            object : DataStore<Preferences> {
                override val data: Flow<Preferences> = flow { throw IOException("corrupt datastore") }

                override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
                    throw IOException("corrupt datastore")
            }
        val failingRepo = SettingsRepository(failingStore)
        assertEquals(ImportLibraryPreferences(), failingRepo.readImportLibraryPreferences())
    }

    @Test
    fun semesterBatchHelpers_commitAllFlagsInSingleEdit() = runTest {
        val store = InMemoryPreferences()
        val repository = SettingsRepository(store)
        repository.setWasSemesterAutoChanged(true)
        val afterSeed = store.updateCount

        repository.selectSemesterManually(3)
        assertEquals(1, store.updateCount - afterSeed)
        assertEquals(3, repository.currentSemesterFlow.first())
        assertTrue(repository.hasManuallyChangedSemesterFlow.first())
        assertFalse(repository.wasSemesterAutoChangedFlow.first())

        repository.setHasManuallyChangedSemester(false)
        repository.setWasSemesterAutoChanged(true)
        val beforeMark = store.updateCount

        repository.markSemesterManuallyChanged()
        assertEquals(1, store.updateCount - beforeMark)
        assertEquals(3, repository.currentSemesterFlow.first())
        assertTrue(repository.hasManuallyChangedSemesterFlow.first())
        assertFalse(repository.wasSemesterAutoChangedFlow.first())
    }

    @Test
    fun fitScheduleDayBounds_batchesWritesAndSkipsUnchangedOrInvalid() = runTest {
        val store = InMemoryPreferences()
        val repository = SettingsRepository(store)

        // Default bounds already match DAY_START_TIME..DAY_END_TIME -> 0 writes.
        repository.fitScheduleDayBounds(DAY_START_TIME, DAY_END_TIME)
        assertEquals(0, store.updateCount)

        // Invalid range (latest <= earliest) -> 0 writes.
        repository.fitScheduleDayBounds(LocalTime.of(12, 0), LocalTime.of(12, 0))
        repository.fitScheduleDayBounds(LocalTime.of(14, 0), LocalTime.of(10, 0))
        assertEquals(0, store.updateCount)

        // Changing both start and end writes all four keys in 1 edit.
        repository.fitScheduleDayBounds(LocalTime.of(8, 15), LocalTime.of(20, 45))
        assertEquals(1, store.updateCount)
        assertEquals(8, repository.dayStartHourFlow.first())
        assertEquals(15, repository.dayStartMinuteFlow.first())
        assertEquals(20, repository.dayEndHourFlow.first())
        assertEquals(45, repository.dayEndMinuteFlow.first())

        // Repeating the same bounds performs 0 writes.
        repository.fitScheduleDayBounds(LocalTime.of(8, 15), LocalTime.of(20, 45))
        assertEquals(1, store.updateCount)
    }

    @Test
    fun setSelectedFaculty_withResetScheduleHashes_clearsHashesAndLinksFacultyInSingleEdit() = runTest {
        val store = InMemoryPreferences()
        val repository = SettingsRepository(store)
        repository.setSelectedFaculty("uclm", "esi")
        repository.setLastKnownScheduleHash(1, "old-sched-1")
        repository.setLastNotifiedScheduleHash(1, "old-notified-1")
        repository.setLastRemoteSubjectHashes(1, mapOf("SO" to "old-sub-1"))
        repository.setLastKnownExamsHash("old-exam-hash")
        assertEquals("uclm/esi", repository.examsCheckedFacultyKeyFlow.first())
        val beforeSwitch = store.updateCount

        repository.setSelectedFaculty(
            universityId = "uclm",
            facultyId = "esii",
            universityName = "UCLM",
            facultyName = "ESII",
            fcmTopicPrefix = "uclm_esii",
            resetScheduleHashes = true,
        )

        assertEquals(1, store.updateCount - beforeSwitch)
        assertEquals("uclm", repository.selectedUniversityIdFlow.first())
        assertEquals("esii", repository.selectedFacultyIdFlow.first())
        assertEquals("UCLM", repository.selectedUniversityNameFlow.first())
        assertEquals("ESII", repository.selectedFacultyNameFlow.first())
        assertEquals("uclm_esii", repository.selectedFcmTopicPrefixFlow.first())
        assertEquals("", repository.getLastKnownScheduleHashFlow(1).first())
        assertEquals("", repository.getLastNotifiedScheduleHashFlow(1).first())
        assertTrue(repository.getLastRemoteSubjectHashesFlow(1).first().isEmpty())
        assertEquals("", repository.getLastKnownExamsHash())
        assertEquals("", repository.examsCheckedFacultyKeyFlow.first())

        // Also clears examsCheckedFacultyKey when resetScheduleHashes = true on the same faculty.
        repository.setLastKnownExamsHash("new-exam-hash")
        assertEquals("uclm/esii", repository.examsCheckedFacultyKeyFlow.first())
        repository.setSelectedFaculty(
            universityId = "uclm",
            facultyId = "esii",
            resetScheduleHashes = true,
        )
        assertEquals("", repository.examsCheckedFacultyKeyFlow.first())
    }

    @Test
    fun commitImportSettings_appliesPeriodConfigBeforeSemesterAndPersistsAllInSingleEdit() = runTest {
        val store = InMemoryPreferences()
        val repository = SettingsRepository(store)
        repository.setLastRemoteSubjectHashes(3, mapOf("EXISTING" to "keep"))
        val beforeCommit = store.updateCount

        repository.commitImportSettings(
            periodConfig = PeriodConfig(PeriodType.TRIMESTERS, 3),
            currentSemester = 3,
            wasSemesterAutoChanged = true,
            scheduleHashesBySemester = mapOf(3 to "hash-3t", 4 to "   "),
            subjectHashesBySemester = mapOf(3 to mapOf("SO" to "sub-hash-3"), 4 to emptyMap()),
        )

        assertEquals(1, store.updateCount - beforeCommit)
        assertEquals(PeriodConfig(PeriodType.TRIMESTERS, 3), repository.periodConfigFlow.first())
        assertEquals(3, repository.currentSemesterFlow.first())
        assertTrue(repository.wasSemesterAutoChangedFlow.first())
        assertEquals("hash-3t", repository.getLastKnownScheduleHashFlow(3).first())
        assertEquals("", repository.getLastKnownScheduleHashFlow(4).first())
        assertEquals(
            mapOf("EXISTING" to "keep", "SO" to "sub-hash-3"),
            repository.getLastRemoteSubjectHashesFlow(3).first(),
        )

        // No-op commit skips editPreferences completely.
        val beforeNoOp = store.updateCount
        repository.commitImportSettings(
            scheduleHashesBySemester = mapOf(1 to "   "),
            subjectHashesBySemester = mapOf(1 to emptyMap()),
        )
        assertEquals(0, store.updateCount - beforeNoOp)
    }

    @Test
    fun setSubscribedFcmTopic_skipsNoOpWritesWhenNormalizedTopicUnchanged() = runTest {
        val store = InMemoryPreferences()
        val repository = SettingsRepository(store)

        // Blank/null on empty store performs zero writes.
        repository.setSubscribedFcmTopic(null)
        repository.setSubscribedFcmTopic("")
        repository.setSubscribedFcmTopic("   ")
        assertEquals(0, store.updateCount)

        // Writing a new topic performs one write; repeating the same topic performs zero writes.
        repository.setSubscribedFcmTopic("sched_uclm_esi")
        assertEquals(1, store.updateCount)
        assertEquals("sched_uclm_esi", repository.subscribedFcmTopicFlow.first())

        repository.setSubscribedFcmTopic("sched_uclm_esi")
        repository.setSubscribedFcmTopic("  sched_uclm_esi  ")
        assertEquals(1, store.updateCount)

        // Clearing removes the key once; repeated clears perform zero writes.
        repository.setSubscribedFcmTopic("")
        assertEquals(2, store.updateCount)
        assertNull(repository.subscribedFcmTopicFlow.first())

        repository.setSubscribedFcmTopic(null)
        assertEquals(2, store.updateCount)
    }

    @Test
    fun examsCheckedFacultyKey_recordedWithExamHashAndClearedOnSwitchUnlinkOrReset() = runTest {
        val repository = SettingsRepository(InMemoryPreferences())
        repository.setSelectedFaculty("university", "faculty")
        repository.setLastKnownExamsHash("hash-1")
        assertEquals("university/faculty", repository.examsCheckedFacultyKeyFlow.first())

        // Same faculty (case-insensitive) preserves the checked key.
        repository.setSelectedFaculty("UNIVERSITY", "Faculty", facultyName = "Renamed")
        assertEquals("university/faculty", repository.examsCheckedFacultyKeyFlow.first())

        // Switching faculties clears the checked key.
        repository.setSelectedFaculty("other-university", "faculty")
        assertEquals("", repository.examsCheckedFacultyKeyFlow.first())

        // Resetting schedule hashes also clears the checked key.
        repository.setLastKnownExamsHash("hash-2")
        assertEquals("other-university/faculty", repository.examsCheckedFacultyKeyFlow.first())
        repository.resetScheduleHashes()
        assertEquals("", repository.examsCheckedFacultyKeyFlow.first())
    }

    @Test
    fun readFcmRegistrationSnapshot_returnsAllFieldsAndFallbackDefaults() = runTest {
        val defaultSnapshot = SettingsRepository(null).readFcmRegistrationSnapshot()
        assertEquals(FcmRegistrationSnapshot(), defaultSnapshot)

        val store = InMemoryPreferences()
        val repository = SettingsRepository(store)
        repository.setSyncMode(SyncMode.ONLINE)
        repository.setSelectedFaculty("uclm", "esi", fcmTopicPrefix = "uclm_esi")
        repository.setSubscribedFcmTopic("sched_uclm_esi")
        repository.setLastKnownExamsHash("exams-v1")

        val snapshot = repository.readFcmRegistrationSnapshot()
        assertEquals(SyncMode.ONLINE, snapshot.syncMode)
        assertEquals("uclm", snapshot.universityId)
        assertEquals("esi", snapshot.facultyId)
        assertEquals("uclm_esi", snapshot.fcmTopicPrefix)
        assertEquals("sched_uclm_esi", snapshot.subscribedFcmTopic)
        assertFalse(snapshot.examsImportNeedsSync)
        assertEquals("exams-v1", snapshot.lastKnownExamsHash)
        assertEquals("uclm/esi", snapshot.examsCheckedFacultyKey)
    }

    @Test
    fun markExamsCheckedForFaculty_skipsNoOpWritesWhenAlreadyCheckedAndSyncNotNeeded() = runTest {
        val store = InMemoryPreferences()
        val repository = SettingsRepository(store)
        val faculty = RemoteImportFaculty("uclm", "medicina")
        repository.setSelectedFaculty(faculty.universityId, faculty.facultyId)
        store.resetUpdateCount()

        // First call writes examsCheckedFacultyKey once.
        repository.markExamsCheckedForFaculty(faculty)
        assertEquals(1, store.updateCount)
        assertEquals("uclm/medicina", repository.examsCheckedFacultyKeyFlow.first())
        assertFalse(repository.examsImportNeedsSyncFlow.first())

        // Repeated calls (including different casing or explicit false exams_import_needs_sync) skip writes.
        repository.markExamsCheckedForFaculty(faculty)
        repository.markExamsCheckedForFaculty(RemoteImportFaculty("UCLM", "Medicina"))
        assertEquals(1, store.updateCount)

        store.edit { it[booleanPreferencesKey("exams_import_needs_sync")] = false }
        val updatesAfterExplicitFalse = store.updateCount
        repository.markExamsCheckedForFaculty(faculty)
        assertEquals(updatesAfterExplicitFalse, store.updateCount)

        // When exams_import_needs_sync is true, it does not short-circuit and clears the flag.
        store.edit { it[booleanPreferencesKey("exams_import_needs_sync")] = true }
        val updatesAfterNeedsSync = store.updateCount
        repository.markExamsCheckedForFaculty(faculty)
        assertEquals(updatesAfterNeedsSync + 1, store.updateCount)
        assertFalse(repository.examsImportNeedsSyncFlow.first())

        // Subsequent call once cleared performs zero writes again.
        repository.markExamsCheckedForFaculty(faculty)
        assertEquals(updatesAfterNeedsSync + 1, store.updateCount)
    }
}

package com.marcoslorcar.clementime.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.marcoslorcar.clementime.BuildConfig
import com.marcoslorcar.clementime.data.importing.model.RemoteImportFaculty
import com.marcoslorcar.clementime.utils.DAY_END_TIME
import com.marcoslorcar.clementime.utils.DAY_START_TIME
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

data class ImportLibraryPreferences(
    val githubRepoBaseUrl: String = SettingsRepository.DEFAULT_GITHUB_REPO_BASE_URL,
    val selectedUniversityId: String = "",
    val selectedFacultyId: String = "",
)

@Singleton
open class SettingsRepository private constructor(private val settingsStore: () -> DataStore<Preferences>?) {
    @Inject constructor(@ApplicationContext context: Context?) : this({ context?.dataStore })

    internal constructor(store: DataStore<Preferences>) : this({ store })

    internal data class FcmRegistrationSnapshot(
        val syncMode: SyncMode = SyncMode.ONLINE,
        val universityId: String = "",
        val facultyId: String = "",
        val fcmTopicPrefix: String = "",
        val subscribedFcmTopic: String? = null,
        val examsImportNeedsSync: Boolean = false,
        val lastKnownExamsHash: String = "",
        val examsCheckedFacultyKey: String = "",
    )

    internal sealed interface ExamImportOutcome {
        data class Imported(val hash: String) : ExamImportOutcome

        data object NoExamFeed : ExamImportOutcome

        data object NeedsSync : ExamImportOutcome
    }

    internal val examSyncMutex = Mutex()
    // The import flow saves subjects before it links the selected faculty.
    private var pendingExamImport: Pair<RemoteImportFaculty, ExamImportOutcome>? = null

    private val themeKey = stringPreferencesKey("theme_mode")
    private val scrollableTabsKey = booleanPreferencesKey("scrollable_tabs")
    private val showNowLineKey = booleanPreferencesKey("show_now_line")
    private val nowLineStyleKey = stringPreferencesKey("now_line_style")
    private val highContrastKey = booleanPreferencesKey("high_contrast")
    private val selectedThemeKey = stringPreferencesKey("selected_theme")
    private val githubRepoBaseUrlKey = stringPreferencesKey("github_repo_base_url")
    private val seenWhatsNewKey = stringPreferencesKey("seen_whats_new")
    private val seenExamCalendarHintKey = booleanPreferencesKey("seen_exam_calendar_hint")
    private val isOnboardingCompletedKey = booleanPreferencesKey("is_onboarding_completed")
    private val onboardingTooltipsEnabledKey = booleanPreferencesKey("onboarding_tooltips_enabled")
    private val hasSeenImportConflictTooltipKey = booleanPreferencesKey("has_seen_import_conflict_tooltip")
    private val hasSeenOptimizerTooltipKey = booleanPreferencesKey("has_seen_optimizer_tooltip")
    private val hasSeenResolverPrioritiesTooltipKey = booleanPreferencesKey("has_seen_resolver_priorities_tooltip")
    private val hasSeenResolverApplyTooltipKey = booleanPreferencesKey("has_seen_resolver_apply_tooltip")
    private val hasSeenImportPreviewTooltipKey = booleanPreferencesKey("has_seen_import_preview_tooltip")
    private val hasSeenLabSelectionTooltipKey = booleanPreferencesKey("has_seen_lab_selection_tooltip")
    private val currentSemesterKey = intPreferencesKey("current_semester")
    private val periodTypeKey = stringPreferencesKey("period_type")
    private val periodCountKey = intPreferencesKey("period_count")
    private val hasManuallyChangedSemesterKey = booleanPreferencesKey("has_manually_changed_semester")
    private val wasSemesterAutoChangedKey = booleanPreferencesKey("was_semester_auto_changed")
    private val dayStartHourKey = intPreferencesKey("day_start_hour")
    private val dayStartMinuteKey = intPreferencesKey("day_start_minute")
    private val dayEndHourKey = intPreferencesKey("day_end_hour")
    private val dayEndMinuteKey = intPreferencesKey("day_end_minute")
    // Legacy v1.3.3 keys retained read-only for one-time SyncMode migration in syncModeFlow.
    private val legacyAutoUpdateIntervalHoursKey = intPreferencesKey("auto_update_interval_hours")
    private val legacyAutoUpdateIntervalMinutesKey = intPreferencesKey("auto_update_interval_minutes")
    private val selectedUniversityIdKey = stringPreferencesKey("selected_university_id")
    private val selectedFacultyIdKey = stringPreferencesKey("selected_faculty_id")
    private val selectedUniversityNameKey = stringPreferencesKey("selected_university_name")
    private val selectedFacultyNameKey = stringPreferencesKey("selected_faculty_name")
    private val selectedFcmTopicPrefixKey = stringPreferencesKey("selected_fcm_topic_prefix")
    private val syncModeKey = stringPreferencesKey("sync_mode")
    private val subscribedFcmTopicKey = stringPreferencesKey("subscribed_fcm_topic")
    private val lastKnownExamsHashKey = stringPreferencesKey("last_known_exams_hash")
    private val examsImportNeedsSyncKey = booleanPreferencesKey("exams_import_needs_sync")
    private val examsCheckedFacultyKey = stringPreferencesKey("exams_checked_faculty_key")
    private val selectedExamConvocatoriaKey = stringPreferencesKey("selected_exam_convocatoria")

    private fun lastKnownScheduleHashKey(semester: Int) = stringPreferencesKey("last_known_schedule_hash_$semester")

    private fun lastNotifiedScheduleHashKey(semester: Int) =
        stringPreferencesKey("last_notified_schedule_hash_$semester")

    private fun lastRemoteSubjectHashesKey(semester: Int) = stringPreferencesKey("last_remote_subject_hashes_$semester")

    @Suppress("TooGenericExceptionCaught")
    private fun <T> readPreference(
        defaultValue: T,
        mapper: (Preferences) -> T,
    ): Flow<T> =
        try {
            settingsStore()?.data?.map(mapper)?.distinctUntilChanged() ?: flowOf(defaultValue)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Fallback to default in unit tests or headless environments without Android DataStore.
            flowOf(defaultValue)
        }

    private fun <T> readPreference(key: Preferences.Key<T>, defaultValue: T): Flow<T> =
        readPreference(defaultValue) { preferences -> preferences[key] ?: defaultValue }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun editPreferences(block: (MutablePreferences) -> Unit) {
        try {
            settingsStore()?.edit(block)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Gracefully ignore DataStore write failures in headless/test environments.
        }
    }

    private suspend fun <T> writePreference(key: Preferences.Key<T>, value: T) {
        editPreferences { preferences -> preferences[key] = value }
    }

    val themeFlow: Flow<String>
        get() = readPreference(themeKey, "system")

    val scrollableTabsFlow: Flow<Boolean>
        get() = readPreference(scrollableTabsKey, false)

    val showNowLineFlow: Flow<Boolean>
        get() = readPreference(showNowLineKey, true)

    val nowLineStyleFlow: Flow<String>
        get() = readPreference(nowLineStyleKey, "discrete")

    val highContrastFlow: Flow<Boolean>
        get() = readPreference(highContrastKey, false)

    val selectedThemeFlow: Flow<String>
        get() = readPreference(selectedThemeKey, "clementine")

    val githubRepoBaseUrlFlow: Flow<String>
        get() = readPreference(githubRepoBaseUrlKey, DEFAULT_GITHUB_REPO_BASE_URL)

    val isOnboardingCompletedFlow: Flow<Boolean>
        get() = readPreference(isOnboardingCompletedKey, false)

    val onboardingTooltipsEnabledFlow: Flow<Boolean>
        get() = readPreference(onboardingTooltipsEnabledKey, true)

    val hasSeenImportConflictTooltipFlow: Flow<Boolean>
        get() = readPreference(hasSeenImportConflictTooltipKey, false)

    val hasSeenOptimizerTooltipFlow: Flow<Boolean>
        get() = readPreference(hasSeenOptimizerTooltipKey, false)

    val hasSeenResolverPrioritiesTooltipFlow: Flow<Boolean>
        get() = readPreference(hasSeenResolverPrioritiesTooltipKey, false)

    val hasSeenResolverApplyTooltipFlow: Flow<Boolean>
        get() = readPreference(hasSeenResolverApplyTooltipKey, false)

    val hasSeenImportPreviewTooltipFlow: Flow<Boolean>
        get() = readPreference(hasSeenImportPreviewTooltipKey, false)

    val hasSeenLabSelectionTooltipFlow: Flow<Boolean>
        get() = readPreference(hasSeenLabSelectionTooltipKey, false)

    val currentSemesterFlow: Flow<Int>
        get() = readPreference(currentSemesterKey, 1)

    val periodConfigFlow: Flow<PeriodConfig>
        get() =
            readPreference(PeriodConfig.DEFAULT) { preferences ->
                val type =
                    preferences[periodTypeKey]?.let { raw ->
                        runCatching { PeriodType.valueOf(raw) }.getOrNull()
                    } ?: PeriodType.SEMESTERS
                val count = preferences[periodCountKey] ?: type.defaultCount
                PeriodConfig.normalized(type, count)
            }

    val hasManuallyChangedSemesterFlow: Flow<Boolean>
        get() = readPreference(hasManuallyChangedSemesterKey, false)

    val wasSemesterAutoChangedFlow: Flow<Boolean>
        get() = readPreference(wasSemesterAutoChangedKey, false)

    val dayStartHourFlow: Flow<Int>
        get() = readPreference(dayStartHourKey, DAY_START_TIME.hour)

    val dayStartMinuteFlow: Flow<Int>
        get() = readPreference(dayStartMinuteKey, DAY_START_TIME.minute)

    val dayEndHourFlow: Flow<Int>
        get() = readPreference(dayEndHourKey, DAY_END_TIME.hour)

    val dayEndMinuteFlow: Flow<Int>
        get() = readPreference(dayEndMinuteKey, DAY_END_TIME.minute)

    fun getLastKnownScheduleHashFlow(semester: Int): Flow<String> =
        readPreference(lastKnownScheduleHashKey(semester), "")

    /**
     * The remote hash we have already posted a notification for. Kept separate from [getLastKnownScheduleHashFlow],
     * which records the version the user has *accepted* or ignored: the diff sheet re-runs the sync to repopulate
     * itself, so marking a version "seen" on notify would leave the sheet empty when the user taps through.
     */
    fun getLastNotifiedScheduleHashFlow(semester: Int): Flow<String> =
        readPreference(lastNotifiedScheduleHashKey(semester), "")

    suspend fun setThemeMode(theme: String) = writePreference(themeKey, theme)

    suspend fun setGithubRepoBaseUrl(baseUrl: String) = writePreference(githubRepoBaseUrlKey, baseUrl)

    suspend fun setScrollableTabs(scrollable: Boolean) = writePreference(scrollableTabsKey, scrollable)

    suspend fun setShowNowLine(show: Boolean) = writePreference(showNowLineKey, show)

    suspend fun setNowLineStyle(style: String) = writePreference(nowLineStyleKey, style)

    suspend fun setHighContrast(enabled: Boolean) = writePreference(highContrastKey, enabled)

    suspend fun setSelectedTheme(theme: String) = writePreference(selectedThemeKey, theme)

    suspend fun setOnboardingCompleted(completed: Boolean) = editPreferences { prefs ->
        prefs[isOnboardingCompletedKey] = completed
        // New installations have just seen onboarding. Existing users lack this marker on upgrade.
        if (completed) prefs[seenWhatsNewKey] = WHATS_NEW_ID
    }

    suspend fun hasPendingWhatsNew(): Boolean =
        readPreference(false) { prefs ->
                prefs[isOnboardingCompletedKey] == true && prefs[seenWhatsNewKey] != WHATS_NEW_ID
            }
            .first()

    suspend fun markWhatsNewSeen() = writePreference(seenWhatsNewKey, WHATS_NEW_ID)

    suspend fun resetWhatsNewForDebug() {
        if (BuildConfig.DEBUG) editPreferences { it.remove(seenWhatsNewKey) }
    }

    val showExamCalendarHintFlow: Flow<Boolean>
        get() =
            readPreference(false) { prefs ->
                prefs[onboardingTooltipsEnabledKey] != false && prefs[seenExamCalendarHintKey] != true
            }

    suspend fun markExamCalendarHintSeen() = writePreference(seenExamCalendarHintKey, true)

    suspend fun setOnboardingTooltipsEnabled(enabled: Boolean) = writePreference(onboardingTooltipsEnabledKey, enabled)

    suspend fun setHasSeenImportConflictTooltip(seen: Boolean) = writePreference(hasSeenImportConflictTooltipKey, seen)

    suspend fun setHasSeenOptimizerTooltip(seen: Boolean) = writePreference(hasSeenOptimizerTooltipKey, seen)

    suspend fun setHasSeenResolverPrioritiesTooltip(seen: Boolean) =
        writePreference(hasSeenResolverPrioritiesTooltipKey, seen)

    suspend fun setHasSeenResolverApplyTooltip(seen: Boolean) = writePreference(hasSeenResolverApplyTooltipKey, seen)

    suspend fun setHasSeenImportPreviewTooltip(seen: Boolean) = writePreference(hasSeenImportPreviewTooltipKey, seen)

    suspend fun setHasSeenLabSelectionTooltip(seen: Boolean) = writePreference(hasSeenLabSelectionTooltipKey, seen)

    open suspend fun setCurrentSemester(semester: Int) = writePreference(currentSemesterKey, semester)

    open suspend fun setPeriodConfig(config: PeriodConfig) {
        val normalized = PeriodConfig.normalized(config.type, config.count)
        editPreferences { preferences ->
            preferences[periodTypeKey] = normalized.type.name
            preferences[periodCountKey] = normalized.count
            val current = preferences[currentSemesterKey] ?: 1
            if (current > normalized.count || current < PeriodConfig.MIN_PERIOD_COUNT) {
                preferences[currentSemesterKey] = current.coerceIn(PeriodConfig.MIN_PERIOD_COUNT, normalized.count)
            }
        }
    }

    suspend fun setHasManuallyChangedSemester(hasChanged: Boolean) =
        writePreference(hasManuallyChangedSemesterKey, hasChanged)

    suspend fun setWasSemesterAutoChanged(autoChanged: Boolean) =
        writePreference(wasSemesterAutoChangedKey, autoChanged)

    suspend fun setDayStartTime(hour: Int, minute: Int) = editPreferences { preferences ->
        preferences[dayStartHourKey] = hour
        preferences[dayStartMinuteKey] = minute
    }

    suspend fun setDayEndTime(hour: Int, minute: Int) = editPreferences { preferences ->
        preferences[dayEndHourKey] = hour
        preferences[dayEndMinuteKey] = minute
    }

    open suspend fun resetScheduleHashes() = examSyncMutex.withLock {
        editPreferences { preferences ->
            for (semester in PeriodConfig.MIN_PERIOD_COUNT..PeriodConfig.MAX_PERIOD_COUNT) {
                preferences.remove(lastKnownScheduleHashKey(semester))
                preferences.remove(lastNotifiedScheduleHashKey(semester))
                preferences.remove(lastRemoteSubjectHashesKey(semester))
            }
            preferences.remove(lastKnownExamsHashKey)
            preferences.remove(examsImportNeedsSyncKey)
            preferences.remove(examsCheckedFacultyKey)
        }
    }

    suspend fun resetOnboardingAndTooltips() = editPreferences { preferences ->
        preferences.remove(isOnboardingCompletedKey)
        preferences.remove(onboardingTooltipsEnabledKey)
        preferences.remove(seenExamCalendarHintKey)
        preferences.remove(hasSeenImportConflictTooltipKey)
        preferences.remove(hasSeenOptimizerTooltipKey)
        preferences.remove(hasSeenResolverPrioritiesTooltipKey)
        preferences.remove(hasSeenResolverApplyTooltipKey)
        preferences.remove(hasSeenImportPreviewTooltipKey)
        preferences.remove(hasSeenLabSelectionTooltipKey)
    }

    open suspend fun setLastKnownScheduleHash(semester: Int, hash: String) =
        writePreference(lastKnownScheduleHashKey(semester), hash)

    val lastKnownExamsHashFlow: Flow<String>
        get() = readPreference(lastKnownExamsHashKey, "")

    suspend fun getLastKnownExamsHash(): String = lastKnownExamsHashFlow.first()

    suspend fun setLastKnownExamsHash(hash: String) = editPreferences { preferences ->
        preferences[lastKnownExamsHashKey] = hash
        preferences.remove(examsImportNeedsSyncKey)
        if (hash.isNotBlank()) {
            val universityId =
                resolveSelectedUniversityId(
                    preferences[selectedUniversityIdKey],
                    preferences[lastKnownScheduleHashKey(1)],
                    preferences[lastKnownScheduleHashKey(2)],
                )
            val facultyId =
                resolveSelectedFacultyId(
                    preferences[selectedFacultyIdKey],
                    preferences[lastKnownScheduleHashKey(1)],
                    preferences[lastKnownScheduleHashKey(2)],
                )
            val facultyKey = examFacultyKey(universityId, facultyId)
            if (facultyKey.isNotBlank()) {
                preferences[examsCheckedFacultyKey] = facultyKey
            }
        }
    }

    internal val examsImportNeedsSyncFlow: Flow<Boolean>
        get() = readPreference(examsImportNeedsSyncKey, false)

    internal val examsCheckedFacultyKeyFlow: Flow<String>
        get() = readPreference(examsCheckedFacultyKey, "")

    val selectedExamConvocatoriaFlow: Flow<String?>
        get() = readPreference<String?>(null) { preferences -> preferences[selectedExamConvocatoriaKey] }

    suspend fun setSelectedExamConvocatoria(convocatoria: String) =
        writePreference(selectedExamConvocatoriaKey, convocatoria)

    internal suspend fun getLinkedExamFaculty(): RemoteImportFaculty =
        RemoteImportFaculty(selectedUniversityIdFlow.first(), selectedFacultyIdFlow.first())

    internal fun hasPendingExamImportForAnotherFaculty(faculty: RemoteImportFaculty): Boolean =
        pendingExamImport?.let { !it.first.matches(faculty) } ?: false

    // Called with examSyncMutex held so the faculty cannot change before the state is recorded.
    internal suspend fun recordExamImport(faculty: RemoteImportFaculty, outcome: ExamImportOutcome) {
        pendingExamImport = null
        if (!faculty.matches(getLinkedExamFaculty())) {
            pendingExamImport = faculty to outcome
            return
        }
        when (outcome) {
            is ExamImportOutcome.Imported -> setLastKnownExamsHash(outcome.hash)
            ExamImportOutcome.NoExamFeed -> recordNoExamFeed(faculty)
            ExamImportOutcome.NeedsSync -> writePreference(examsImportNeedsSyncKey, true)
        }
    }

    internal suspend fun markExamsCheckedForFaculty(faculty: RemoteImportFaculty) = examSyncMutex.withLock {
        if (!faculty.matches(getLinkedExamFaculty()) || hasPendingExamImportForAnotherFaculty(faculty)) {
            return@withLock
        }
        recordNoExamFeed(faculty)
    }

    private suspend fun recordNoExamFeed(faculty: RemoteImportFaculty) {
        val facultyKey = examFacultyKey(faculty)
        if (facultyKey.isBlank()) return
        val snapshot = readFcmRegistrationSnapshot()
        if (snapshot.examsCheckedFacultyKey.equals(facultyKey, ignoreCase = true) && !snapshot.examsImportNeedsSync) {
            return
        }
        editPreferences { preferences ->
            preferences[examsCheckedFacultyKey] = facultyKey
            preferences.remove(examsImportNeedsSyncKey)
        }
    }

    @Suppress("TooGenericExceptionCaught")
    internal suspend fun readFcmRegistrationSnapshot(): FcmRegistrationSnapshot {
        val preferences =
            try {
                settingsStore()?.data?.first()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            } ?: return FcmRegistrationSnapshot()

        val legacyHash1 = preferences[lastKnownScheduleHashKey(1)]
        val legacyHash2 = preferences[lastKnownScheduleHashKey(2)]
        return FcmRegistrationSnapshot(
            syncMode =
                resolveLegacySyncMode(
                    rawSyncMode = preferences[syncModeKey],
                    explicitMinutes = preferences[legacyAutoUpdateIntervalMinutesKey],
                    explicitHours = preferences[legacyAutoUpdateIntervalHoursKey],
                ),
            universityId =
                resolveSelectedUniversityId(
                    storedUniversityId = preferences[selectedUniversityIdKey],
                    legacyHash1 = legacyHash1,
                    legacyHash2 = legacyHash2,
                ),
            facultyId =
                resolveSelectedFacultyId(
                    storedFacultyId = preferences[selectedFacultyIdKey],
                    legacyHash1 = legacyHash1,
                    legacyHash2 = legacyHash2,
                ),
            fcmTopicPrefix = preferences[selectedFcmTopicPrefixKey].orEmpty(),
            subscribedFcmTopic = preferences[subscribedFcmTopicKey],
            examsImportNeedsSync = preferences[examsImportNeedsSyncKey] ?: false,
            lastKnownExamsHash = preferences[lastKnownExamsHashKey].orEmpty(),
            examsCheckedFacultyKey = preferences[examsCheckedFacultyKey].orEmpty(),
        )
    }

    suspend fun setLastNotifiedScheduleHash(semester: Int, hash: String) =
        writePreference(lastNotifiedScheduleHashKey(semester), hash)

    val selectedUniversityIdFlow: Flow<String>
        get() =
            readPreference("") { preferences ->
                resolveSelectedUniversityId(
                    storedUniversityId = preferences[selectedUniversityIdKey],
                    legacyHash1 = preferences[lastKnownScheduleHashKey(1)],
                    legacyHash2 = preferences[lastKnownScheduleHashKey(2)],
                )
            }

    val selectedFacultyIdFlow: Flow<String>
        get() =
            readPreference("") { preferences ->
                resolveSelectedFacultyId(
                    storedFacultyId = preferences[selectedFacultyIdKey],
                    legacyHash1 = preferences[lastKnownScheduleHashKey(1)],
                    legacyHash2 = preferences[lastKnownScheduleHashKey(2)],
                )
            }

    @Suppress("TooGenericExceptionCaught")
    suspend fun readImportLibraryPreferences(): ImportLibraryPreferences {
        val default = ImportLibraryPreferences()
        return try {
            val preferences = settingsStore()?.data?.first() ?: return default
            val legacyHash1 = preferences[lastKnownScheduleHashKey(1)]
            val legacyHash2 = preferences[lastKnownScheduleHashKey(2)]
            ImportLibraryPreferences(
                githubRepoBaseUrl = preferences[githubRepoBaseUrlKey] ?: DEFAULT_GITHUB_REPO_BASE_URL,
                selectedUniversityId =
                    resolveSelectedUniversityId(
                        storedUniversityId = preferences[selectedUniversityIdKey],
                        legacyHash1 = legacyHash1,
                        legacyHash2 = legacyHash2,
                    ),
                selectedFacultyId =
                    resolveSelectedFacultyId(
                        storedFacultyId = preferences[selectedFacultyIdKey],
                        legacyHash1 = legacyHash1,
                        legacyHash2 = legacyHash2,
                    ),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            default
        }
    }

    val selectedUniversityNameFlow: Flow<String>
        get() =
            readSelectedLegacyName(
                nameKey = selectedUniversityNameKey,
                idKey = selectedUniversityIdKey,
                fallbackId = LEGACY_FALLBACK_UNIVERSITY_ID,
                fallbackName = "UCLM",
            )

    val selectedFacultyNameFlow: Flow<String>
        get() =
            readSelectedLegacyName(
                nameKey = selectedFacultyNameKey,
                idKey = selectedFacultyIdKey,
                fallbackId = LEGACY_FALLBACK_FACULTY_ID,
                fallbackName = "Escuela Superior de Informática (ESI)",
            )

    private fun readSelectedLegacyName(
        nameKey: Preferences.Key<String>,
        idKey: Preferences.Key<String>,
        fallbackId: String,
        fallbackName: String,
    ): Flow<String> =
        readPreference("") { preferences ->
            val storedName = preferences[nameKey]
            if (!storedName.isNullOrBlank()) {
                storedName
            } else {
                val storedId = preferences[idKey]
                val resolvedId =
                    resolveSelectedLegacyId(
                        storedId = storedId,
                        legacyHash1 = preferences[lastKnownScheduleHashKey(1)],
                        legacyHash2 = preferences[lastKnownScheduleHashKey(2)],
                        fallbackId = fallbackId,
                    )
                if (storedId.isNullOrBlank() && resolvedId == fallbackId) {
                    fallbackName
                } else {
                    storedName.orEmpty()
                }
            }
        }

    val selectedFcmTopicPrefixFlow: Flow<String>
        get() = readPreference(selectedFcmTopicPrefixKey, "")

    open suspend fun setSelectedFaculty(
        universityId: String,
        facultyId: String,
        universityName: String? = null,
        facultyName: String? = null,
        fcmTopicPrefix: String? = null,
    ) = examSyncMutex.withLock {
        val faculty = RemoteImportFaculty(universityId.trim(), facultyId.trim())
        val imported = pendingExamImport
        editPreferences { preferences ->
            updateFacultyPreferences(preferences, faculty, universityName, facultyName, fcmTopicPrefix)
            if (faculty.facultyId.isNotBlank() && imported != null && imported.first.matches(faculty)) {
                when (val outcome = imported.second) {
                    is ExamImportOutcome.Imported -> {
                        preferences[lastKnownExamsHashKey] = outcome.hash
                        preferences[examsCheckedFacultyKey] = examFacultyKey(faculty)
                        preferences.remove(examsImportNeedsSyncKey)
                    }
                    ExamImportOutcome.NoExamFeed -> {
                        preferences[examsCheckedFacultyKey] = examFacultyKey(faculty)
                        preferences.remove(examsImportNeedsSyncKey)
                    }
                    ExamImportOutcome.NeedsSync -> {
                        preferences[examsImportNeedsSyncKey] = true
                    }
                }
            }
        }
        pendingExamImport = null
    }

    private fun updateFacultyPreferences(
        preferences: MutablePreferences,
        faculty: RemoteImportFaculty,
        universityName: String?,
        facultyName: String?,
        fcmTopicPrefix: String?,
    ) {
        val oldUniversityId =
            resolveSelectedUniversityId(
                preferences[selectedUniversityIdKey],
                preferences[lastKnownScheduleHashKey(1)],
                preferences[lastKnownScheduleHashKey(2)],
            )
        val oldFacultyId =
            resolveSelectedFacultyId(
                preferences[selectedFacultyIdKey],
                preferences[lastKnownScheduleHashKey(1)],
                preferences[lastKnownScheduleHashKey(2)],
            )
        if (faculty.facultyId.isBlank() || !faculty.matches(RemoteImportFaculty(oldUniversityId, oldFacultyId))) {
            preferences.remove(lastKnownExamsHashKey)
            preferences.remove(examsImportNeedsSyncKey)
            preferences.remove(examsCheckedFacultyKey)
        }
        preferences[selectedUniversityIdKey] = faculty.universityId
        preferences[selectedFacultyIdKey] = faculty.facultyId
        setOrRemoveTrimmed(preferences, selectedUniversityNameKey, universityName)
        setOrRemoveTrimmed(preferences, selectedFacultyNameKey, facultyName)
        setOrRemoveTrimmed(preferences, selectedFcmTopicPrefixKey, fcmTopicPrefix)
    }

    private fun setOrRemoveTrimmed(
        preferences: MutablePreferences,
        key: Preferences.Key<String>,
        value: String?,
    ) {
        if (value.isNullOrBlank()) {
            preferences.remove(key)
        } else {
            preferences[key] = value.trim()
        }
    }

    val syncModeFlow: Flow<SyncMode>
        get() =
            readPreference(SyncMode.ONLINE) { preferences ->
                resolveLegacySyncMode(
                    rawSyncMode = preferences[syncModeKey],
                    explicitMinutes = preferences[legacyAutoUpdateIntervalMinutesKey],
                    explicitHours = preferences[legacyAutoUpdateIntervalHoursKey],
                )
            }

    suspend fun setSyncMode(mode: SyncMode) = writePreference(syncModeKey, mode.name)

    val subscribedFcmTopicFlow: Flow<String?>
        get() = readPreference<String?>(null) { preferences -> preferences[subscribedFcmTopicKey] }

    suspend fun setSubscribedFcmTopic(topic: String?) {
        val normalizedRequested = topic?.trim()?.takeIf { it.isNotBlank() }
        val normalizedCurrent = subscribedFcmTopicFlow.first()?.trim()?.takeIf { it.isNotBlank() }
        if (normalizedCurrent == normalizedRequested) return
        editPreferences { preferences ->
            if (normalizedRequested == null) {
                preferences.remove(subscribedFcmTopicKey)
            } else {
                preferences[subscribedFcmTopicKey] = normalizedRequested
            }
        }
    }

    fun getLastRemoteSubjectHashesFlow(semester: Int): Flow<Map<String, String>> =
        readPreference(emptyMap()) { preferences ->
            val raw = preferences[lastRemoteSubjectHashesKey(semester)]
            if (raw.isNullOrBlank()) {
                emptyMap()
            } else {
                runCatching { Json.decodeFromString<Map<String, String>>(raw) }.getOrDefault(emptyMap())
            }
        }

    suspend fun setLastRemoteSubjectHashes(semester: Int, hashes: Map<String, String>) {
        if (hashes.isEmpty()) return
        editPreferences { preferences ->
            mergeRemoteSubjectHashes(preferences, semester, hashes)
        }
    }

    open suspend fun saveRemoteImportHashes(
        scheduleHashesBySemester: Map<Int, String> = emptyMap(),
        subjectHashesBySemester: Map<Int, Map<String, String>> = emptyMap(),
    ) {
        val validScheduleHashes = scheduleHashesBySemester.filterValues { it.isNotBlank() }
        val validSubjectHashes = subjectHashesBySemester.filterValues { it.isNotEmpty() }
        if (validScheduleHashes.isEmpty() && validSubjectHashes.isEmpty()) return

        editPreferences { preferences ->
            validScheduleHashes.forEach { (semester, hash) ->
                preferences[lastKnownScheduleHashKey(semester)] = hash
            }
            validSubjectHashes.forEach { (semester, hashes) ->
                mergeRemoteSubjectHashes(preferences, semester, hashes)
            }
        }
    }

    private fun mergeRemoteSubjectHashes(
        preferences: MutablePreferences,
        semester: Int,
        hashes: Map<String, String>,
    ) {
        val key = lastRemoteSubjectHashesKey(semester)
        val existing =
            preferences[key]
                ?.let { raw ->
                    runCatching { Json.decodeFromString<Map<String, String>>(raw) }.getOrDefault(emptyMap())
                }
                .orEmpty()
        val merged = existing + hashes
        preferences[key] = Json.encodeToString(merged)
    }

    companion object {
        // Change only when the bundled feature announcement changes.
        private const val WHATS_NEW_ID = "exam_calendar_and_timetable"
        const val DEFAULT_GITHUB_REPO_BASE_URL = BuildConfig.DEFAULT_GITHUB_REPO_BASE_URL
        const val FALLBACK_GITHUB_REPO_BASE_URL = BuildConfig.FALLBACK_GITHUB_REPO_BASE_URL

        const val LEGACY_FALLBACK_UNIVERSITY_ID = "uclm"
        const val LEGACY_FALLBACK_FACULTY_ID = "esi"

        internal fun examFacultyKey(universityId: String, facultyId: String): String {
            val trimmedUniversity = universityId.trim()
            val trimmedFaculty = facultyId.trim()
            return if (trimmedFaculty.isBlank()) "" else "$trimmedUniversity/$trimmedFaculty"
        }

        internal fun examFacultyKey(faculty: RemoteImportFaculty): String =
            examFacultyKey(faculty.universityId, faculty.facultyId)

        private fun resolveSelectedLegacyId(
            storedId: String?,
            legacyHash1: String?,
            legacyHash2: String?,
            fallbackId: String,
        ): String {
            if (!storedId.isNullOrBlank()) return storedId
            val hasLegacyHashes = !legacyHash1.isNullOrBlank() || !legacyHash2.isNullOrBlank()
            return if (hasLegacyHashes) fallbackId else ""
        }

        internal fun resolveSelectedUniversityId(
            storedUniversityId: String?,
            legacyHash1: String?,
            legacyHash2: String?,
        ): String =
            resolveSelectedLegacyId(
                storedId = storedUniversityId,
                legacyHash1 = legacyHash1,
                legacyHash2 = legacyHash2,
                fallbackId = LEGACY_FALLBACK_UNIVERSITY_ID,
            )

        internal fun resolveSelectedFacultyId(
            storedFacultyId: String?,
            legacyHash1: String?,
            legacyHash2: String?,
        ): String =
            resolveSelectedLegacyId(
                storedId = storedFacultyId,
                legacyHash1 = legacyHash1,
                legacyHash2 = legacyHash2,
                fallbackId = LEGACY_FALLBACK_FACULTY_ID,
            )

        internal fun resolveLegacySyncMode(
            rawSyncMode: String?,
            explicitMinutes: Int?,
            explicitHours: Int?,
        ): SyncMode {
            if (rawSyncMode != null) {
                return runCatching { SyncMode.valueOf(rawSyncMode) }.getOrDefault(SyncMode.ONLINE)
            }
            val explicitlyDisabled =
                (explicitMinutes != null && explicitMinutes <= 0) ||
                    (explicitMinutes == null && explicitHours != null && explicitHours <= 0)
            return if (explicitlyDisabled) SyncMode.OFFLINE else SyncMode.ONLINE
        }
    }
}

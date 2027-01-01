package com.marcoslorcar.clementime.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import com.marcoslorcar.clementime.BuildConfig
import com.marcoslorcar.clementime.data.importing.model.RemoteImportFaculty
import com.marcoslorcar.clementime.utils.DAY_END_TIME
import com.marcoslorcar.clementime.utils.DAY_START_TIME
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.LocalTime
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

@Singleton
open class SettingsRepository private constructor(private val settingsStore: () -> DataStore<Preferences>?) {
    @Inject constructor(@ApplicationContext context: Context?) : this({ context?.dataStore })

    internal constructor(store: DataStore<Preferences>) : this({ store })

    internal val examSyncMutex = Mutex()
    // The import flow saves subjects before it links the selected faculty.
    private var pendingExamImport: Pair<RemoteImportFaculty, ExamImportOutcome>? = null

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
        get() = readPreference(SettingsKeys.theme, "system")

    val scrollableTabsFlow: Flow<Boolean>
        get() = readPreference(SettingsKeys.scrollableTabs, false)

    val showNowLineFlow: Flow<Boolean>
        get() = readPreference(SettingsKeys.showNowLine, true)

    val nowLineStyleFlow: Flow<String>
        get() = readPreference(SettingsKeys.nowLineStyle, "discrete")

    val highContrastFlow: Flow<Boolean>
        get() = readPreference(SettingsKeys.highContrast, false)

    val selectedThemeFlow: Flow<String>
        get() = readPreference(SettingsKeys.selectedTheme, "clementine")

    val githubRepoBaseUrlFlow: Flow<String>
        get() = readPreference(SettingsKeys.githubRepoBaseUrl, DEFAULT_GITHUB_REPO_BASE_URL)

    val isOnboardingCompletedFlow: Flow<Boolean>
        get() = readPreference(SettingsKeys.isOnboardingCompleted, false)

    val onboardingTooltipsEnabledFlow: Flow<Boolean>
        get() = readPreference(SettingsKeys.onboardingTooltipsEnabled, true)

    val hasSeenImportConflictTooltipFlow: Flow<Boolean>
        get() = readPreference(SettingsKeys.hasSeenImportConflictTooltip, false)

    val hasSeenOptimizerTooltipFlow: Flow<Boolean>
        get() = readPreference(SettingsKeys.hasSeenOptimizerTooltip, false)

    val hasSeenResolverPrioritiesTooltipFlow: Flow<Boolean>
        get() = readPreference(SettingsKeys.hasSeenResolverPrioritiesTooltip, false)

    val hasSeenResolverApplyTooltipFlow: Flow<Boolean>
        get() = readPreference(SettingsKeys.hasSeenResolverApplyTooltip, false)

    val hasSeenImportPreviewTooltipFlow: Flow<Boolean>
        get() = readPreference(SettingsKeys.hasSeenImportPreviewTooltip, false)

    val hasSeenLabSelectionTooltipFlow: Flow<Boolean>
        get() = readPreference(SettingsKeys.hasSeenLabSelectionTooltip, false)

    val currentSemesterFlow: Flow<Int>
        get() = readPreference(SettingsKeys.currentSemester, 1)

    val periodConfigFlow: Flow<PeriodConfig>
        get() =
            readPreference(PeriodConfig.DEFAULT) { preferences ->
                val type =
                    preferences[SettingsKeys.periodType]?.let { raw ->
                        runCatching { PeriodType.valueOf(raw) }.getOrNull()
                    } ?: PeriodType.SEMESTERS
                val count = preferences[SettingsKeys.periodCount] ?: type.defaultCount
                PeriodConfig.normalized(type, count)
            }

    val hasManuallyChangedSemesterFlow: Flow<Boolean>
        get() = readPreference(SettingsKeys.hasManuallyChangedSemester, false)

    val wasSemesterAutoChangedFlow: Flow<Boolean>
        get() = readPreference(SettingsKeys.wasSemesterAutoChanged, false)

    val dayStartHourFlow: Flow<Int>
        get() = readPreference(SettingsKeys.dayStartHour, DAY_START_TIME.hour)

    val dayStartMinuteFlow: Flow<Int>
        get() = readPreference(SettingsKeys.dayStartMinute, DAY_START_TIME.minute)

    val dayEndHourFlow: Flow<Int>
        get() = readPreference(SettingsKeys.dayEndHour, DAY_END_TIME.hour)

    val dayEndMinuteFlow: Flow<Int>
        get() = readPreference(SettingsKeys.dayEndMinute, DAY_END_TIME.minute)

    fun getLastKnownScheduleHashFlow(semester: Int): Flow<String> =
        readPreference(SettingsKeys.lastKnownScheduleHash(semester), "")

    /**
     * The remote hash we have already posted a notification for. Kept separate from [getLastKnownScheduleHashFlow],
     * which records the version the user has *accepted* or ignored: the diff sheet re-runs the sync to repopulate
     * itself, so marking a version "seen" on notify would leave the sheet empty when the user taps through.
     */
    fun getLastNotifiedScheduleHashFlow(semester: Int): Flow<String> =
        readPreference(SettingsKeys.lastNotifiedScheduleHash(semester), "")

    suspend fun setThemeMode(theme: String) = writePreference(SettingsKeys.theme, theme)

    suspend fun setGithubRepoBaseUrl(baseUrl: String) = writePreference(SettingsKeys.githubRepoBaseUrl, baseUrl)

    suspend fun setScrollableTabs(scrollable: Boolean) = writePreference(SettingsKeys.scrollableTabs, scrollable)

    suspend fun setShowNowLine(show: Boolean) = writePreference(SettingsKeys.showNowLine, show)

    suspend fun setNowLineStyle(style: String) = writePreference(SettingsKeys.nowLineStyle, style)

    suspend fun setHighContrast(enabled: Boolean) = writePreference(SettingsKeys.highContrast, enabled)

    suspend fun setSelectedTheme(theme: String) = writePreference(SettingsKeys.selectedTheme, theme)

    suspend fun setOnboardingCompleted(completed: Boolean) = editPreferences { prefs ->
        prefs[SettingsKeys.isOnboardingCompleted] = completed
        // New installations have just seen onboarding. Existing users lack this marker on upgrade.
        if (completed) prefs[SettingsKeys.seenWhatsNew] = WHATS_NEW_ID
    }

    suspend fun hasPendingWhatsNew(): Boolean =
        readPreference(false) { prefs ->
                prefs[SettingsKeys.isOnboardingCompleted] == true && prefs[SettingsKeys.seenWhatsNew] != WHATS_NEW_ID
            }
            .first()

    suspend fun markWhatsNewSeen() = writePreference(SettingsKeys.seenWhatsNew, WHATS_NEW_ID)

    suspend fun resetWhatsNewForDebug() {
        if (BuildConfig.DEBUG) editPreferences { it.remove(SettingsKeys.seenWhatsNew) }
    }

    val showExamCalendarHintFlow: Flow<Boolean>
        get() =
            readPreference(false) { prefs ->
                prefs[SettingsKeys.onboardingTooltipsEnabled] != false &&
                    prefs[SettingsKeys.seenExamCalendarHint] != true
            }

    suspend fun markExamCalendarHintSeen() = writePreference(SettingsKeys.seenExamCalendarHint, true)

    suspend fun setOnboardingTooltipsEnabled(enabled: Boolean) =
        writePreference(SettingsKeys.onboardingTooltipsEnabled, enabled)

    suspend fun setHasSeenImportConflictTooltip(seen: Boolean) =
        writePreference(SettingsKeys.hasSeenImportConflictTooltip, seen)

    suspend fun setHasSeenOptimizerTooltip(seen: Boolean) = writePreference(SettingsKeys.hasSeenOptimizerTooltip, seen)

    suspend fun setHasSeenResolverPrioritiesTooltip(seen: Boolean) =
        writePreference(SettingsKeys.hasSeenResolverPrioritiesTooltip, seen)

    suspend fun setHasSeenResolverApplyTooltip(seen: Boolean) =
        writePreference(SettingsKeys.hasSeenResolverApplyTooltip, seen)

    suspend fun setHasSeenImportPreviewTooltip(seen: Boolean) =
        writePreference(SettingsKeys.hasSeenImportPreviewTooltip, seen)

    suspend fun setHasSeenLabSelectionTooltip(seen: Boolean) =
        writePreference(SettingsKeys.hasSeenLabSelectionTooltip, seen)

    open suspend fun setCurrentSemester(semester: Int) = writePreference(SettingsKeys.currentSemester, semester)

    suspend fun selectSemesterManually(semester: Int) = editPreferences { preferences ->
        preferences[SettingsKeys.currentSemester] = semester
        preferences[SettingsKeys.hasManuallyChangedSemester] = true
        preferences[SettingsKeys.wasSemesterAutoChanged] = false
    }

    suspend fun markSemesterManuallyChanged() = editPreferences { preferences ->
        preferences[SettingsKeys.hasManuallyChangedSemester] = true
        preferences[SettingsKeys.wasSemesterAutoChanged] = false
    }

    open suspend fun setPeriodConfig(config: PeriodConfig) {
        val normalized = PeriodConfig.normalized(config.type, config.count)
        editPreferences { preferences ->
            applyPeriodConfig(preferences, normalized)
        }
    }

    private fun applyPeriodConfig(preferences: MutablePreferences, normalized: PeriodConfig) {
        preferences[SettingsKeys.periodType] = normalized.type.name
        preferences[SettingsKeys.periodCount] = normalized.count
        val current = preferences[SettingsKeys.currentSemester] ?: 1
        if (current > normalized.count || current < PeriodConfig.MIN_PERIOD_COUNT) {
            preferences[SettingsKeys.currentSemester] =
                current.coerceIn(PeriodConfig.MIN_PERIOD_COUNT, normalized.count)
        }
    }

    suspend fun setHasManuallyChangedSemester(hasChanged: Boolean) =
        writePreference(SettingsKeys.hasManuallyChangedSemester, hasChanged)

    suspend fun setWasSemesterAutoChanged(autoChanged: Boolean) =
        writePreference(SettingsKeys.wasSemesterAutoChanged, autoChanged)

    suspend fun setDayStartTime(hour: Int, minute: Int) = editPreferences { preferences ->
        preferences[SettingsKeys.dayStartHour] = hour
        preferences[SettingsKeys.dayStartMinute] = minute
    }

    suspend fun setDayEndTime(hour: Int, minute: Int) = editPreferences { preferences ->
        preferences[SettingsKeys.dayEndHour] = hour
        preferences[SettingsKeys.dayEndMinute] = minute
    }

    suspend fun fitScheduleDayBounds(earliest: LocalTime, latest: LocalTime) {
        if (!latest.isAfter(earliest)) return
        val (currentStart, currentEnd) =
            readPreference(DAY_START_TIME to DAY_END_TIME) { preferences ->
                    val start =
                        LocalTime.of(
                            preferences[SettingsKeys.dayStartHour] ?: DAY_START_TIME.hour,
                            preferences[SettingsKeys.dayStartMinute] ?: DAY_START_TIME.minute,
                        )
                    val end =
                        LocalTime.of(
                            preferences[SettingsKeys.dayEndHour] ?: DAY_END_TIME.hour,
                            preferences[SettingsKeys.dayEndMinute] ?: DAY_END_TIME.minute,
                        )
                    start to end
                }
                .first()
        if (earliest == currentStart && latest == currentEnd) return

        editPreferences { preferences ->
            if (earliest != currentStart) {
                preferences[SettingsKeys.dayStartHour] = earliest.hour
                preferences[SettingsKeys.dayStartMinute] = earliest.minute
            }
            if (latest != currentEnd) {
                preferences[SettingsKeys.dayEndHour] = latest.hour
                preferences[SettingsKeys.dayEndMinute] = latest.minute
            }
        }
    }

    open suspend fun resetScheduleHashes() = examSyncMutex.withLock {
        editPreferences { preferences ->
            clearScheduleAndExamHashes(preferences)
        }
    }

    private fun clearScheduleAndExamHashes(preferences: MutablePreferences) {
        for (semester in PeriodConfig.MIN_PERIOD_COUNT..PeriodConfig.MAX_PERIOD_COUNT) {
            preferences.remove(SettingsKeys.lastKnownScheduleHash(semester))
            preferences.remove(SettingsKeys.lastNotifiedScheduleHash(semester))
            preferences.remove(SettingsKeys.lastRemoteSubjectHashes(semester))
        }
        preferences.remove(SettingsKeys.lastKnownExamsHash)
        preferences.remove(SettingsKeys.examsImportNeedsSync)
        preferences.remove(SettingsKeys.examsCheckedFacultyKey)
    }

    suspend fun resetOnboardingAndTooltips() = editPreferences { preferences ->
        preferences.remove(SettingsKeys.isOnboardingCompleted)
        preferences.remove(SettingsKeys.onboardingTooltipsEnabled)
        preferences.remove(SettingsKeys.seenExamCalendarHint)
        preferences.remove(SettingsKeys.hasSeenImportConflictTooltip)
        preferences.remove(SettingsKeys.hasSeenOptimizerTooltip)
        preferences.remove(SettingsKeys.hasSeenResolverPrioritiesTooltip)
        preferences.remove(SettingsKeys.hasSeenResolverApplyTooltip)
        preferences.remove(SettingsKeys.hasSeenImportPreviewTooltip)
        preferences.remove(SettingsKeys.hasSeenLabSelectionTooltip)
    }

    open suspend fun setLastKnownScheduleHash(semester: Int, hash: String) =
        writePreference(SettingsKeys.lastKnownScheduleHash(semester), hash)

    val lastKnownExamsHashFlow: Flow<String>
        get() = readPreference(SettingsKeys.lastKnownExamsHash, "")

    suspend fun getLastKnownExamsHash(): String = lastKnownExamsHashFlow.first()

    suspend fun setLastKnownExamsHash(hash: String) = editPreferences { preferences ->
        preferences[SettingsKeys.lastKnownExamsHash] = hash
        preferences.remove(SettingsKeys.examsImportNeedsSync)
        if (hash.isNotBlank()) {
            val universityId =
                resolveSelectedUniversityId(
                    preferences[SettingsKeys.selectedUniversityId],
                    preferences[SettingsKeys.lastKnownScheduleHash(1)],
                    preferences[SettingsKeys.lastKnownScheduleHash(2)],
                )
            val facultyId =
                resolveSelectedFacultyId(
                    preferences[SettingsKeys.selectedFacultyId],
                    preferences[SettingsKeys.lastKnownScheduleHash(1)],
                    preferences[SettingsKeys.lastKnownScheduleHash(2)],
                )
            val facultyKey = examFacultyKey(universityId, facultyId)
            if (facultyKey.isNotBlank()) {
                preferences[SettingsKeys.examsCheckedFacultyKey] = facultyKey
            }
        }
    }

    internal val examsImportNeedsSyncFlow: Flow<Boolean>
        get() = readPreference(SettingsKeys.examsImportNeedsSync, false)

    internal val examsCheckedFacultyKeyFlow: Flow<String>
        get() = readPreference(SettingsKeys.examsCheckedFacultyKey, "")

    val selectedExamConvocatoriaFlow: Flow<String?>
        get() = readPreference<String?>(null) { preferences -> preferences[SettingsKeys.selectedExamConvocatoria] }

    suspend fun setSelectedExamConvocatoria(convocatoria: String) =
        writePreference(SettingsKeys.selectedExamConvocatoria, convocatoria)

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
            ExamImportOutcome.NeedsSync -> writePreference(SettingsKeys.examsImportNeedsSync, true)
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
            preferences[SettingsKeys.examsCheckedFacultyKey] = facultyKey
            preferences.remove(SettingsKeys.examsImportNeedsSync)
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

        val legacyHash1 = preferences[SettingsKeys.lastKnownScheduleHash(1)]
        val legacyHash2 = preferences[SettingsKeys.lastKnownScheduleHash(2)]
        return FcmRegistrationSnapshot(
            syncMode =
                resolveLegacySyncMode(
                    rawSyncMode = preferences[SettingsKeys.syncMode],
                    explicitMinutes = preferences[SettingsKeys.legacyAutoUpdateIntervalMinutes],
                    explicitHours = preferences[SettingsKeys.legacyAutoUpdateIntervalHours],
                ),
            universityId =
                resolveSelectedUniversityId(
                    storedUniversityId = preferences[SettingsKeys.selectedUniversityId],
                    legacyHash1 = legacyHash1,
                    legacyHash2 = legacyHash2,
                ),
            facultyId =
                resolveSelectedFacultyId(
                    storedFacultyId = preferences[SettingsKeys.selectedFacultyId],
                    legacyHash1 = legacyHash1,
                    legacyHash2 = legacyHash2,
                ),
            fcmTopicPrefix = preferences[SettingsKeys.selectedFcmTopicPrefix].orEmpty(),
            subscribedFcmTopic = preferences[SettingsKeys.subscribedFcmTopic],
            examsImportNeedsSync = preferences[SettingsKeys.examsImportNeedsSync] ?: false,
            lastKnownExamsHash = preferences[SettingsKeys.lastKnownExamsHash].orEmpty(),
            examsCheckedFacultyKey = preferences[SettingsKeys.examsCheckedFacultyKey].orEmpty(),
        )
    }

    suspend fun setLastNotifiedScheduleHash(semester: Int, hash: String) =
        writePreference(SettingsKeys.lastNotifiedScheduleHash(semester), hash)

    val selectedUniversityIdFlow: Flow<String>
        get() =
            readPreference("") { preferences ->
                resolveSelectedUniversityId(
                    storedUniversityId = preferences[SettingsKeys.selectedUniversityId],
                    legacyHash1 = preferences[SettingsKeys.lastKnownScheduleHash(1)],
                    legacyHash2 = preferences[SettingsKeys.lastKnownScheduleHash(2)],
                )
            }

    val selectedFacultyIdFlow: Flow<String>
        get() =
            readPreference("") { preferences ->
                resolveSelectedFacultyId(
                    storedFacultyId = preferences[SettingsKeys.selectedFacultyId],
                    legacyHash1 = preferences[SettingsKeys.lastKnownScheduleHash(1)],
                    legacyHash2 = preferences[SettingsKeys.lastKnownScheduleHash(2)],
                )
            }

    @Suppress("TooGenericExceptionCaught")
    suspend fun readImportLibraryPreferences(): ImportLibraryPreferences {
        val default = ImportLibraryPreferences()
        return try {
            val preferences = settingsStore()?.data?.first() ?: return default
            val legacyHash1 = preferences[SettingsKeys.lastKnownScheduleHash(1)]
            val legacyHash2 = preferences[SettingsKeys.lastKnownScheduleHash(2)]
            ImportLibraryPreferences(
                githubRepoBaseUrl = preferences[SettingsKeys.githubRepoBaseUrl] ?: DEFAULT_GITHUB_REPO_BASE_URL,
                selectedUniversityId =
                    resolveSelectedUniversityId(
                        storedUniversityId = preferences[SettingsKeys.selectedUniversityId],
                        legacyHash1 = legacyHash1,
                        legacyHash2 = legacyHash2,
                    ),
                selectedFacultyId =
                    resolveSelectedFacultyId(
                        storedFacultyId = preferences[SettingsKeys.selectedFacultyId],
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
                nameKey = SettingsKeys.selectedUniversityName,
                idKey = SettingsKeys.selectedUniversityId,
                fallbackId = LEGACY_FALLBACK_UNIVERSITY_ID,
                fallbackName = "UCLM",
            )

    val selectedFacultyNameFlow: Flow<String>
        get() =
            readSelectedLegacyName(
                nameKey = SettingsKeys.selectedFacultyName,
                idKey = SettingsKeys.selectedFacultyId,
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
                        legacyHash1 = preferences[SettingsKeys.lastKnownScheduleHash(1)],
                        legacyHash2 = preferences[SettingsKeys.lastKnownScheduleHash(2)],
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
        get() = readPreference(SettingsKeys.selectedFcmTopicPrefix, "")

    open suspend fun setSelectedFaculty(
        universityId: String,
        facultyId: String,
        universityName: String? = null,
        facultyName: String? = null,
        fcmTopicPrefix: String? = null,
        resetScheduleHashes: Boolean = false,
    ) = examSyncMutex.withLock {
        val faculty = RemoteImportFaculty(universityId.trim(), facultyId.trim())
        val imported = pendingExamImport
        editPreferences { preferences ->
            if (resetScheduleHashes) {
                clearScheduleAndExamHashes(preferences)
            }
            updateFacultyPreferences(preferences, faculty, universityName, facultyName, fcmTopicPrefix)
            if (faculty.facultyId.isNotBlank() && imported != null && imported.first.matches(faculty)) {
                when (val outcome = imported.second) {
                    is ExamImportOutcome.Imported -> {
                        preferences[SettingsKeys.lastKnownExamsHash] = outcome.hash
                        preferences[SettingsKeys.examsCheckedFacultyKey] = examFacultyKey(faculty)
                        preferences.remove(SettingsKeys.examsImportNeedsSync)
                    }
                    ExamImportOutcome.NoExamFeed -> {
                        preferences[SettingsKeys.examsCheckedFacultyKey] = examFacultyKey(faculty)
                        preferences.remove(SettingsKeys.examsImportNeedsSync)
                    }
                    ExamImportOutcome.NeedsSync -> {
                        preferences[SettingsKeys.examsImportNeedsSync] = true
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
                preferences[SettingsKeys.selectedUniversityId],
                preferences[SettingsKeys.lastKnownScheduleHash(1)],
                preferences[SettingsKeys.lastKnownScheduleHash(2)],
            )
        val oldFacultyId =
            resolveSelectedFacultyId(
                preferences[SettingsKeys.selectedFacultyId],
                preferences[SettingsKeys.lastKnownScheduleHash(1)],
                preferences[SettingsKeys.lastKnownScheduleHash(2)],
            )
        if (faculty.facultyId.isBlank() || !faculty.matches(RemoteImportFaculty(oldUniversityId, oldFacultyId))) {
            preferences.remove(SettingsKeys.lastKnownExamsHash)
            preferences.remove(SettingsKeys.examsImportNeedsSync)
            preferences.remove(SettingsKeys.examsCheckedFacultyKey)
        }
        preferences[SettingsKeys.selectedUniversityId] = faculty.universityId
        preferences[SettingsKeys.selectedFacultyId] = faculty.facultyId
        setOrRemoveTrimmed(preferences, SettingsKeys.selectedUniversityName, universityName)
        setOrRemoveTrimmed(preferences, SettingsKeys.selectedFacultyName, facultyName)
        setOrRemoveTrimmed(preferences, SettingsKeys.selectedFcmTopicPrefix, fcmTopicPrefix)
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
                    rawSyncMode = preferences[SettingsKeys.syncMode],
                    explicitMinutes = preferences[SettingsKeys.legacyAutoUpdateIntervalMinutes],
                    explicitHours = preferences[SettingsKeys.legacyAutoUpdateIntervalHours],
                )
            }

    suspend fun setSyncMode(mode: SyncMode) = writePreference(SettingsKeys.syncMode, mode.name)

    val subscribedFcmTopicFlow: Flow<String?>
        get() = readPreference<String?>(null) { preferences -> preferences[SettingsKeys.subscribedFcmTopic] }

    suspend fun setSubscribedFcmTopic(topic: String?) {
        val normalizedRequested = topic?.trim()?.takeIf { it.isNotBlank() }
        val normalizedCurrent = subscribedFcmTopicFlow.first()?.trim()?.takeIf { it.isNotBlank() }
        if (normalizedCurrent == normalizedRequested) return
        editPreferences { preferences ->
            if (normalizedRequested == null) {
                preferences.remove(SettingsKeys.subscribedFcmTopic)
            } else {
                preferences[SettingsKeys.subscribedFcmTopic] = normalizedRequested
            }
        }
    }

    fun getLastRemoteSubjectHashesFlow(semester: Int): Flow<Map<String, String>> =
        readPreference(emptyMap()) { preferences ->
            val raw = preferences[SettingsKeys.lastRemoteSubjectHashes(semester)]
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
                preferences[SettingsKeys.lastKnownScheduleHash(semester)] = hash
            }
            validSubjectHashes.forEach { (semester, hashes) ->
                mergeRemoteSubjectHashes(preferences, semester, hashes)
            }
        }
    }

    open suspend fun commitImportSettings(
        periodConfig: PeriodConfig? = null,
        currentSemester: Int? = null,
        wasSemesterAutoChanged: Boolean? = null,
        scheduleHashesBySemester: Map<Int, String> = emptyMap(),
        subjectHashesBySemester: Map<Int, Map<String, String>> = emptyMap(),
    ) {
        val validScheduleHashes = scheduleHashesBySemester.filterValues { it.isNotBlank() }
        val validSubjectHashes = subjectHashesBySemester.filterValues { it.isNotEmpty() }
        val hasScalarUpdates = periodConfig != null || currentSemester != null || wasSemesterAutoChanged != null
        val hasHashUpdates = validScheduleHashes.isNotEmpty() || validSubjectHashes.isNotEmpty()
        if (!hasScalarUpdates && !hasHashUpdates) return

        val normalizedPeriodConfig = periodConfig?.let { PeriodConfig.normalized(it.type, it.count) }
        editPreferences { preferences ->
            if (normalizedPeriodConfig != null) {
                applyPeriodConfig(preferences, normalizedPeriodConfig)
            }
            if (currentSemester != null) {
                preferences[SettingsKeys.currentSemester] = currentSemester
            }
            if (wasSemesterAutoChanged != null) {
                preferences[SettingsKeys.wasSemesterAutoChanged] = wasSemesterAutoChanged
            }
            validScheduleHashes.forEach { (semester, hash) ->
                preferences[SettingsKeys.lastKnownScheduleHash(semester)] = hash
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
        val key = SettingsKeys.lastRemoteSubjectHashes(semester)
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
    }
}

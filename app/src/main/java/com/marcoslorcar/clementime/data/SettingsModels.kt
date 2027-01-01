package com.marcoslorcar.clementime.data

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.marcoslorcar.clementime.data.importing.model.RemoteImportFaculty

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

data class ImportLibraryPreferences(
    val githubRepoBaseUrl: String = SettingsRepository.DEFAULT_GITHUB_REPO_BASE_URL,
    val selectedUniversityId: String = "",
    val selectedFacultyId: String = "",
)

internal sealed interface ExamImportOutcome {
    data class Imported(val hash: String) : ExamImportOutcome

    data object NoExamFeed : ExamImportOutcome

    data object NeedsSync : ExamImportOutcome
}

internal object SettingsKeys {
    val theme = stringPreferencesKey("theme_mode")
    val scrollableTabs = booleanPreferencesKey("scrollable_tabs")
    val showNowLine = booleanPreferencesKey("show_now_line")
    val nowLineStyle = stringPreferencesKey("now_line_style")
    val highContrast = booleanPreferencesKey("high_contrast")
    val selectedTheme = stringPreferencesKey("selected_theme")
    val githubRepoBaseUrl = stringPreferencesKey("github_repo_base_url")
    val seenWhatsNew = stringPreferencesKey("seen_whats_new")
    val seenExamCalendarHint = booleanPreferencesKey("seen_exam_calendar_hint")
    val isOnboardingCompleted = booleanPreferencesKey("is_onboarding_completed")
    val onboardingTooltipsEnabled = booleanPreferencesKey("onboarding_tooltips_enabled")
    val hasSeenImportConflictTooltip = booleanPreferencesKey("has_seen_import_conflict_tooltip")
    val hasSeenOptimizerTooltip = booleanPreferencesKey("has_seen_optimizer_tooltip")
    val hasSeenResolverPrioritiesTooltip = booleanPreferencesKey("has_seen_resolver_priorities_tooltip")
    val hasSeenResolverApplyTooltip = booleanPreferencesKey("has_seen_resolver_apply_tooltip")
    val hasSeenImportPreviewTooltip = booleanPreferencesKey("has_seen_import_preview_tooltip")
    val hasSeenLabSelectionTooltip = booleanPreferencesKey("has_seen_lab_selection_tooltip")
    val currentSemester = intPreferencesKey("current_semester")
    val periodType = stringPreferencesKey("period_type")
    val periodCount = intPreferencesKey("period_count")
    val hasManuallyChangedSemester = booleanPreferencesKey("has_manually_changed_semester")
    val wasSemesterAutoChanged = booleanPreferencesKey("was_semester_auto_changed")
    val dayStartHour = intPreferencesKey("day_start_hour")
    val dayStartMinute = intPreferencesKey("day_start_minute")
    val dayEndHour = intPreferencesKey("day_end_hour")
    val dayEndMinute = intPreferencesKey("day_end_minute")
    // Legacy v1.3.3 keys retained read-only for one-time SyncMode migration in syncModeFlow.
    val legacyAutoUpdateIntervalHours = intPreferencesKey("auto_update_interval_hours")
    val legacyAutoUpdateIntervalMinutes = intPreferencesKey("auto_update_interval_minutes")
    val selectedUniversityId = stringPreferencesKey("selected_university_id")
    val selectedFacultyId = stringPreferencesKey("selected_faculty_id")
    val selectedUniversityName = stringPreferencesKey("selected_university_name")
    val selectedFacultyName = stringPreferencesKey("selected_faculty_name")
    val selectedFcmTopicPrefix = stringPreferencesKey("selected_fcm_topic_prefix")
    val syncMode = stringPreferencesKey("sync_mode")
    val subscribedFcmTopic = stringPreferencesKey("subscribed_fcm_topic")
    val lastKnownExamsHash = stringPreferencesKey("last_known_exams_hash")
    val examsImportNeedsSync = booleanPreferencesKey("exams_import_needs_sync")
    val examsCheckedFacultyKey = stringPreferencesKey("exams_checked_faculty_key")
    val selectedExamConvocatoria = stringPreferencesKey("selected_exam_convocatoria")

    fun lastKnownScheduleHash(semester: Int) = stringPreferencesKey("last_known_schedule_hash_$semester")

    fun lastNotifiedScheduleHash(semester: Int) = stringPreferencesKey("last_notified_schedule_hash_$semester")

    fun lastRemoteSubjectHashes(semester: Int) = stringPreferencesKey("last_remote_subject_hashes_$semester")
}

internal fun examFacultyKey(universityId: String, facultyId: String): String {
    val trimmedUniversity = universityId.trim()
    val trimmedFaculty = facultyId.trim()
    return if (trimmedFaculty.isBlank()) "" else "$trimmedUniversity/$trimmedFaculty"
}

internal fun examFacultyKey(faculty: RemoteImportFaculty): String =
    examFacultyKey(faculty.universityId, faculty.facultyId)

internal fun resolveSelectedLegacyId(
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
        fallbackId = SettingsRepository.LEGACY_FALLBACK_UNIVERSITY_ID,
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
        fallbackId = SettingsRepository.LEGACY_FALLBACK_FACULTY_ID,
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

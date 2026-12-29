package com.marcoslorcar.clementime.ui.screens.settings

import android.content.Context
import android.net.Uri
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.marcoslorcar.clementime.R
import com.marcoslorcar.clementime.data.EntryType
import com.marcoslorcar.clementime.data.PeriodConfig
import com.marcoslorcar.clementime.data.ScheduleDao
import com.marcoslorcar.clementime.data.SettingsRepository
import com.marcoslorcar.clementime.data.SyncMode
import com.marcoslorcar.clementime.data.TermCodeParser
import com.marcoslorcar.clementime.data.api.GitHubScheduleApiService
import com.marcoslorcar.clementime.data.importing.model.JsonFlatSlot
import com.marcoslorcar.clementime.data.importing.parser.JsonScheduleParser
import com.marcoslorcar.clementime.data.importing.repository.ImportRepository
import com.marcoslorcar.clementime.ui.model.ScheduleHours
import com.marcoslorcar.clementime.ui.model.scheduleDisplaySettings
import com.marcoslorcar.clementime.ui.model.scheduleHours
import com.marcoslorcar.clementime.ui.widget.ScheduleWidgetUtils
import com.marcoslorcar.clementime.utils.IcsExporter
import com.marcoslorcar.clementime.utils.ScheduleDiffChecker
import com.marcoslorcar.clementime.utils.SlotDiff
import com.marcoslorcar.clementime.worker.FcmTopicManager
import com.marcoslorcar.clementime.worker.ScheduleUpdateWorker
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.LocalDate
import java.time.LocalTime
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class MoreUiState(
    val themeMode: String = "system",
    val appLanguage: String = "en",
    val scrollableTabs: Boolean = false,
    val showNowLine: Boolean = true,
    val nowLineStyle: String = "discrete",
    val highContrast: Boolean = false,
    val selectedTheme: String = "clementine",
    val githubRepoBaseUrl: String = SettingsRepository.DEFAULT_GITHUB_REPO_BASE_URL,
    val onboardingTooltipsEnabled: Boolean = true,
    val dayStartTime: LocalTime = LocalTime.of(8, 30),
    val dayEndTime: LocalTime = LocalTime.of(21, 30),
    val syncMode: SyncMode = SyncMode.ONLINE,
    val isCheckingUpdates: Boolean = false,
    val pendingDiffs: List<SlotDiff> = emptyList(),
    val showDiffBottomSheet: Boolean = false,
    val selectedUniversityId: String = "",
    val selectedFacultyId: String = "",
    val linkedFacultyLabel: String = "",
    val periodConfig: PeriodConfig = PeriodConfig.DEFAULT,
    val subjectCountsBySemester: Map<Int, Int> = emptyMap(),
)

sealed interface ExportStatus {
    object Exporting : ExportStatus

    data class Success(val message: String) : ExportStatus

    data class Error(val error: String) : ExportStatus
}

@HiltViewModel
class MoreViewModel
internal constructor(
    private val settingsRepository: SettingsRepository,
    private val scheduleDao: ScheduleDao,
    private val jsonScheduleParser: JsonScheduleParser,
    private val importRepository: ImportRepository,
    private val apiService: GitHubScheduleApiService? = null,
    @param:ApplicationContext private val context: Context? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {

    @Inject
    constructor(
        settingsRepository: SettingsRepository,
        scheduleDao: ScheduleDao,
        jsonScheduleParser: JsonScheduleParser,
        importRepository: ImportRepository,
        apiService: GitHubScheduleApiService?,
        @ApplicationContext context: Context?,
    ) : this(
        settingsRepository = settingsRepository,
        scheduleDao = scheduleDao,
        jsonScheduleParser = jsonScheduleParser,
        importRepository = importRepository,
        apiService = apiService,
        context = context,
        ioDispatcher = Dispatchers.IO,
        defaultDispatcher = Dispatchers.Default,
    )

    private data class LinkedFacultyInfo(
        val universityId: String = "",
        val facultyId: String = "",
        val label: String = "",
    )

    private data class AppearanceSettings(
        val themeMode: String,
        val selectedTheme: String,
        val language: String,
        val onboardingTooltipsEnabled: Boolean,
    )

    private data class AcademicSettings(
        val periodConfig: PeriodConfig,
        val subjectCounts: Map<Int, Int>,
        val hours: ScheduleHours,
    )

    private data class SyncSettings(
        val repositoryUrl: String,
        val mode: SyncMode,
        val faculty: LinkedFacultyInfo,
    )

    private data class ScheduleUpdateState(
        val isChecking: Boolean,
        val diffs: List<SlotDiff>,
        val showDiffBottomSheet: Boolean,
    )

    private val _appLanguage = MutableStateFlow(getCurrentLanguage())
    private val _isCheckingUpdates = MutableStateFlow(false)
    private val _pendingDiffs = MutableStateFlow<List<SlotDiff>>(emptyList())
    private val _pendingRemoteSlots = MutableStateFlow<List<JsonFlatSlot>>(emptyList())
    private val _pendingRemoteHash = MutableStateFlow("")
    private val _pendingSemester = MutableStateFlow(1)
    private val _showDiffBottomSheet = MutableStateFlow(false)

    private val linkedFacultyFlow =
        combine(
            settingsRepository.selectedUniversityIdFlow,
            settingsRepository.selectedFacultyIdFlow,
            settingsRepository.selectedUniversityNameFlow,
            settingsRepository.selectedFacultyNameFlow,
        ) { uniId, facId, uniName, facName ->
            val label =
                if (facId.isBlank()) {
                    ""
                } else {
                    listOf(
                            uniName.ifBlank { uniId.uppercase() },
                            facName.ifBlank { facId.uppercase() },
                        )
                        .filter { it.isNotBlank() }
                        .joinToString(" · ")
                }
            LinkedFacultyInfo(
                universityId = uniId,
                facultyId = facId,
                label = label,
            )
        }

    internal val subjectCountsBySemesterFlow =
        scheduleDao.observeSubjectCountsBySemester().map { counts ->
            counts.associate { it.semester to it.count }
        }

    private val appearanceSettings =
        combine(
            settingsRepository.themeFlow,
            settingsRepository.selectedThemeFlow,
            _appLanguage,
            settingsRepository.onboardingTooltipsEnabledFlow,
            ::AppearanceSettings,
        )

    private val academicSettings =
        combine(
            settingsRepository.periodConfigFlow,
            subjectCountsBySemesterFlow,
            settingsRepository.scheduleHours(),
            ::AcademicSettings,
        )

    private val syncSettings =
        combine(
            settingsRepository.githubRepoBaseUrlFlow,
            settingsRepository.syncModeFlow,
            linkedFacultyFlow,
            ::SyncSettings,
        )

    private val scheduleUpdateState =
        combine(
            _isCheckingUpdates,
            _pendingDiffs,
            _showDiffBottomSheet,
            ::ScheduleUpdateState,
        )

    val uiState: StateFlow<MoreUiState> =
        combine(
                appearanceSettings,
                settingsRepository.scheduleDisplaySettings(),
                academicSettings,
                syncSettings,
                scheduleUpdateState,
            ) { appearance, display, academics, sync, update ->
                MoreUiState(
                    themeMode = appearance.themeMode,
                    appLanguage = appearance.language,
                    scrollableTabs = display.scrollableTabs,
                    showNowLine = display.showNowLine,
                    nowLineStyle = display.nowLineStyle,
                    highContrast = display.highContrast,
                    selectedTheme = appearance.selectedTheme,
                    githubRepoBaseUrl = sync.repositoryUrl,
                    onboardingTooltipsEnabled = appearance.onboardingTooltipsEnabled,
                    dayStartTime = academics.hours.start,
                    dayEndTime = academics.hours.end,
                    syncMode = sync.mode,
                    isCheckingUpdates = update.isChecking,
                    pendingDiffs = update.diffs,
                    showDiffBottomSheet = update.showDiffBottomSheet,
                    selectedUniversityId = sync.faculty.universityId,
                    selectedFacultyId = sync.faculty.facultyId,
                    linkedFacultyLabel = sync.faculty.label,
                    periodConfig = academics.periodConfig,
                    subjectCountsBySemester = academics.subjectCounts,
                )
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000),
                initialValue = MoreUiState(appLanguage = getCurrentLanguage()),
            )

    private fun getCurrentLanguage(): String {
        val locales = runCatching { AppCompatDelegate.getApplicationLocales() }.getOrNull()
        return if (locales != null && !locales.isEmpty) {
            locales.get(0)?.language ?: "en"
        } else {
            val systemLanguage = Locale.getDefault().language
            if (systemLanguage == "es") "es" else "en"
        }
    }

    fun setThemeMode(theme: String) {
        viewModelScope.launch {
            settingsRepository.setThemeMode(theme)
        }
    }

    fun setAppLanguage(lang: String) {
        val localeList = LocaleListCompat.forLanguageTags(lang)
        AppCompatDelegate.setApplicationLocales(localeList)
        _appLanguage.value = lang
    }

    fun setScrollableTabs(scrollable: Boolean) {
        viewModelScope.launch {
            settingsRepository.setScrollableTabs(scrollable)
        }
    }

    fun setShowNowLine(show: Boolean) {
        viewModelScope.launch {
            settingsRepository.setShowNowLine(show)
            ScheduleWidgetUtils.updateWidget(context)
        }
    }

    fun setNowLineStyle(style: String) {
        viewModelScope.launch {
            settingsRepository.setNowLineStyle(style)
            ScheduleWidgetUtils.updateWidget(context)
        }
    }

    fun setHighContrast(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setHighContrast(enabled)
            ScheduleWidgetUtils.updateWidget(context)
        }
    }

    fun setSelectedTheme(theme: String) {
        viewModelScope.launch {
            settingsRepository.setSelectedTheme(theme)
        }
    }

    fun setPeriodConfig(config: PeriodConfig) {
        viewModelScope.launch {
            settingsRepository.setPeriodConfig(config)
            ScheduleWidgetUtils.updateWidget(context)
        }
    }

    fun setOnboardingTooltipsEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setOnboardingTooltipsEnabled(enabled)
        }
    }

    fun setDayStartTime(time: LocalTime) {
        viewModelScope.launch {
            val snappedTime = snapTo30Minutes(time)
            settingsRepository.setDayStartTime(snappedTime.hour, snappedTime.minute)
            ScheduleWidgetUtils.updateWidget(context)
        }
    }

    fun setDayEndTime(time: LocalTime) {
        viewModelScope.launch {
            val snappedTime = snapTo30Minutes(time)
            settingsRepository.setDayEndTime(snappedTime.hour, snappedTime.minute)
            ScheduleWidgetUtils.updateWidget(context)
        }
    }

    fun setSyncMode(mode: SyncMode) {
        viewModelScope.launch {
            settingsRepository.setSyncMode(mode)
            if (context != null) {
                FcmTopicManager.syncRegistration(context, settingsRepository)
            }
        }
    }

    fun debugShowFcmStatus(onResult: (String) -> Unit) {
        viewModelScope.launch {
            val syncMode = settingsRepository.syncModeFlow.first()
            val gmsAvailable = if (context != null) FcmTopicManager.isGooglePlayServicesAvailable(context) else false
            val uni = settingsRepository.selectedUniversityIdFlow.first()
            val faculty = settingsRepository.selectedFacultyIdFlow.first()
            val fcmTopicPrefix = settingsRepository.selectedFcmTopicPrefixFlow.first()
            val targetTopic =
                if (faculty.isBlank()) {
                    "None (no faculty linked)"
                } else {
                    FcmTopicManager.topicFor(uni, faculty, fcmTopicPrefix.ifBlank { null }) ?: "None (invalid topic)"
                }
            val subscribedTopic = settingsRepository.subscribedFcmTopicFlow.first()
            val periodConfig = settingsRepository.periodConfigFlow.first()
            val periodHashes =
                (1..periodConfig.count).map { sem ->
                    val code = TermCodeParser.formatTermCode(sem, periodConfig.type)
                    val hash = settingsRepository.getLastKnownScheduleHashFlow(sem).first()
                    code to hash
                }
            val report = buildString {
                appendLine("Sync Mode: $syncMode")
                appendLine("GMS Available: $gmsAvailable")
                appendLine("Target Topic: $targetTopic")
                appendLine("Subscribed Topic: ${subscribedTopic ?: "(none)"}")
                periodHashes.forEachIndexed { index, (code, hash) ->
                    val line = "$code Hash: ${hash.take(12).ifBlank { "(empty)" }}"
                    if (index < periodHashes.lastIndex) appendLine(line) else append(line)
                }
            }
            onResult(report)
        }
    }

    fun debugResetScheduleHashes() {
        viewModelScope.launch {
            settingsRepository.resetScheduleHashes()
            if (context != null) {
                importRepository.clearRemoteCache(context)
            }
        }
    }

    fun debugSimulateScheduleDiff() {
        val mockDiffs =
            listOf(
                SlotDiff(
                    subjectCode = "DEBUG101",
                    subjectName = "Debug Systems & Testing",
                    changeType = com.marcoslorcar.clementime.utils.DiffType.MODIFIED,
                    oldSlot =
                        com.marcoslorcar.clementime.utils.DiffSlotSnapshot(
                            dayOfWeek = java.time.DayOfWeek.MONDAY,
                            startTime = LocalTime.of(9, 0),
                            endTime = LocalTime.of(11, 0),
                            entryType = EntryType.THEORY,
                            classroom = "1.1",
                        ),
                    newSlot =
                        com.marcoslorcar.clementime.utils.DiffSlotSnapshot(
                            dayOfWeek = java.time.DayOfWeek.MONDAY,
                            startTime = LocalTime.of(10, 0),
                            endTime = LocalTime.of(12, 0),
                            entryType = EntryType.THEORY,
                            classroom = "2.3",
                        ),
                )
            )
        _pendingDiffs.value = mockDiffs
        _pendingRemoteHash.value = "debug_simulated_hash_${System.currentTimeMillis()}"
        _showDiffBottomSheet.value = true
    }

    fun debugSimulateUpdate(onReady: () -> Unit) {
        viewModelScope.launch {
            settingsRepository.resetWhatsNewForDebug()
            onReady()
        }
    }

    fun debugResetOnboardingAndTooltips() {
        viewModelScope.launch {
            settingsRepository.resetOnboardingAndTooltips()
        }
    }

    fun checkScheduleUpdatesNow(
        onNoUpdatesFound: () -> Unit = {},
        onNoFacultyLinked: () -> Unit = {},
    ) {
        viewModelScope.launch {
            val facultyId = settingsRepository.selectedFacultyIdFlow.first()
            if (facultyId.isBlank()) {
                onNoFacultyLinked()
                return@launch
            }
            if (context == null) {
                onNoUpdatesFound()
                return@launch
            }

            _isCheckingUpdates.value = true
            try {
                // Deliberately not enqueueOneTimeWork(): performSync below does the same
                // check inline and shows the diff sheet. Running the worker too would post
                // a redundant notification for the sheet the user is already looking at.
                val syncResult =
                    ScheduleUpdateWorker.performSync(
                        context = context,
                        settingsRepository = settingsRepository,
                        importRepository = importRepository,
                        apiService = apiService,
                        defaultDispatcher = defaultDispatcher,
                    )
                _isCheckingUpdates.value = false
                if (syncResult.diffs.isNotEmpty()) {
                    _pendingDiffs.value = syncResult.diffs
                    _pendingRemoteSlots.value = syncResult.remoteSlots
                    _pendingRemoteHash.value = syncResult.remoteHash
                    _pendingSemester.value = syncResult.semester ?: settingsRepository.currentSemesterFlow.first()
                    _showDiffBottomSheet.value = true
                } else {
                    onNoUpdatesFound()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _isCheckingUpdates.value = false
                onNoUpdatesFound()
            }
        }
    }

    fun dismissDiffBottomSheet() {
        _showDiffBottomSheet.value = false
    }

    internal suspend fun saveCurrentRemoteSubjectHashes(semester: Int, remoteSlots: List<JsonFlatSlot>) {
        if (remoteSlots.isEmpty()) return
        val activeSubjects = importRepository.getExistingActiveSubjects(semester)
        val subjectHashes =
            withContext(defaultDispatcher) {
                ScheduleDiffChecker.computeRemoteSubjectHashes(
                    existingSubjects = activeSubjects,
                    remoteSlots = remoteSlots,
                    currentSemester = semester,
                )
            }
        settingsRepository.setLastRemoteSubjectHashes(semester, subjectHashes)
    }

    fun ignorePendingSlotDiffs() {
        viewModelScope.launch {
            try {
                val semester = _pendingSemester.value
                if (_pendingRemoteHash.value.isNotBlank()) {
                    settingsRepository.setLastKnownScheduleHash(semester, _pendingRemoteHash.value)
                }
                saveCurrentRemoteSubjectHashes(semester, _pendingRemoteSlots.value)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Dismiss sheet even if saving hashes fails
            }
            _showDiffBottomSheet.value = false
            _pendingDiffs.value = emptyList()
            _pendingRemoteSlots.value = emptyList()
            _pendingRemoteHash.value = ""
        }
    }

    fun applyPendingSlotDiffs(
        selectedSubjectKeys: Set<String>? = null,
        onSuccess: (Int) -> Unit = {},
    ) {
        viewModelScope.launch {
            try {
                val semester = _pendingSemester.value
                val universityId = settingsRepository.selectedUniversityIdFlow.first()
                val facultyId = settingsRepository.selectedFacultyIdFlow.first()
                val rawBaseUrl = settingsRepository.githubRepoBaseUrlFlow.first()
                val periodConfig = settingsRepository.periodConfigFlow.first()
                val applied =
                    importRepository.applySlotDiffs(
                        diffs = _pendingDiffs.value,
                        remoteSlots = _pendingRemoteSlots.value,
                        semester = semester,
                        selectedSubjectKeys = selectedSubjectKeys,
                        facultyId = facultyId,
                        universityId = universityId,
                        context = context,
                        rawBaseUrl = rawBaseUrl,
                        periodType = periodConfig.type,
                    )
                // Only mark the version accepted if something was actually written; otherwise
                // the diff would never resurface even though nothing changed.
                if (applied > 0 && _pendingRemoteHash.value.isNotBlank()) {
                    settingsRepository.setLastKnownScheduleHash(semester, _pendingRemoteHash.value)
                    saveCurrentRemoteSubjectHashes(semester, _pendingRemoteSlots.value)
                }
                ScheduleWidgetUtils.updateWidget(context)
                _showDiffBottomSheet.value = false
                _pendingDiffs.value = emptyList()
                _pendingRemoteSlots.value = emptyList()
                _pendingRemoteHash.value = ""
                onSuccess(applied)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _showDiffBottomSheet.value = false
            }
        }
    }

    fun setGithubRepoBaseUrl(url: String) {
        viewModelScope.launch {
            settingsRepository.setGithubRepoBaseUrl(url)
        }
    }

    internal suspend fun serializeExportJson(): String {
        val subjects = scheduleDao.getAllSubjectsWithSlots().first()
        val periodConfig = settingsRepository.periodConfigFlow.first()
        return withContext(defaultDispatcher) {
            jsonScheduleParser.exportToJson(subjects, periodConfig.type)
        }
    }

    fun exportData(context: Context, customUri: Uri, onResult: (ExportStatus) -> Unit) {
        viewModelScope.launch {
            onResult(ExportStatus.Exporting)
            try {
                val jsonString = serializeExportJson()

                withContext(ioDispatcher) {
                    context.contentResolver.openOutputStream(customUri)?.use { out ->
                        out.write(jsonString.toByteArray())
                    }
                }
                onResult(ExportStatus.Success(context.getString(R.string.export_success_local)))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onResult(ExportStatus.Error(context.getString(R.string.export_error_prefix, e.localizedMessage)))
            }
        }
    }

    internal suspend fun buildIcsExportData(boundaries: List<LocalDate>): List<IcsExporter.SemesterExportData> {
        require(boundaries.size >= 2) { "At least 2 boundary dates are required" }
        val periodCount = boundaries.size - 1
        val subjectsBySemester = scheduleDao.getAllActiveSubjectsWithSlots().groupBy { it.subject.semester }
        return (0 until periodCount).map { idx ->
            val semesterNumber = idx + 1
            val start = boundaries[idx]
            val end =
                if (idx < periodCount - 1) {
                    boundaries[idx + 1].minusDays(1)
                } else {
                    boundaries[idx + 1]
                }
            val activeSubjects = subjectsBySemester[semesterNumber].orEmpty()
            IcsExporter.SemesterExportData(filterIcsSlots(activeSubjects), start, end)
        }
    }

    internal suspend fun generateFullYearIcs(boundaries: List<LocalDate>): String {
        val semesters = buildIcsExportData(boundaries)
        return withContext(defaultDispatcher) {
            IcsExporter.generateIcsContent(semesters)
        }
    }

    fun exportFullYearToIcs(
        context: Context,
        customUri: Uri,
        boundaries: List<LocalDate>,
        onResult: (ExportStatus) -> Unit,
    ) {
        viewModelScope.launch {
            onResult(ExportStatus.Exporting)
            try {
                val icsString = generateFullYearIcs(boundaries)

                withContext(ioDispatcher) {
                    context.contentResolver.openOutputStream(customUri)?.use { out ->
                        out.write(icsString.toByteArray())
                    }
                }
                onResult(ExportStatus.Success(context.getString(R.string.export_success_local)))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onResult(ExportStatus.Error(context.getString(R.string.export_error_prefix, e.localizedMessage)))
            }
        }
    }
}

private const val SNAP_LOWER_BOUND_MINUTE = 14
private const val SNAP_MID_START_MINUTE = 15
private const val SNAP_MID_END_MINUTE = 44
private const val HALF_HOUR_MINUTE = 30

private fun snapTo30Minutes(time: LocalTime): LocalTime {
    return when (time.minute) {
        in 0..SNAP_LOWER_BOUND_MINUTE -> time.withMinute(0)
        in SNAP_MID_START_MINUTE..SNAP_MID_END_MINUTE -> time.withMinute(HALF_HOUR_MINUTE)
        else -> time.plusHours(1).withMinute(0)
    }
}

private fun filterIcsSlots(
    subjects: List<com.marcoslorcar.clementime.data.SubjectWithSlots>
): List<com.marcoslorcar.clementime.data.SubjectWithSlots> {
    return subjects.map { sws ->
        sws.copy(
            slots =
                sws.slots.filter { slot ->
                    !slot.isIgnored &&
                        (slot.entryType == EntryType.THEORY || slot.labGroupName == sws.subject.selectedLabGroup)
                }
        )
    }
}

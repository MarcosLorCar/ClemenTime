package com.marcoslorcar.clementime.ui.screens.schedule

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.marcoslorcar.clementime.data.ClassSlot
import com.marcoslorcar.clementime.data.PeriodConfig
import com.marcoslorcar.clementime.data.ScheduleDao
import com.marcoslorcar.clementime.data.SettingsRepository
import com.marcoslorcar.clementime.data.SubjectWithSlots
import com.marcoslorcar.clementime.ui.model.ClassSlotUiModel
import com.marcoslorcar.clementime.ui.model.ScheduleHours
import com.marcoslorcar.clementime.ui.model.fitScheduleHoursToBounds
import com.marcoslorcar.clementime.ui.model.scheduleDisplaySettings
import com.marcoslorcar.clementime.ui.model.scheduleHours
import com.marcoslorcar.clementime.ui.model.toEntity
import com.marcoslorcar.clementime.ui.widget.ScheduleWidgetUtils
import com.marcoslorcar.clementime.utils.DAY_END_TIME
import com.marcoslorcar.clementime.utils.DAY_START_TIME
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.LocalDate
import java.time.LocalTime
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ScheduleUiState(
    val isLoading: Boolean = true,
    val selectedTab: ScheduleTab = ScheduleTab.MONDAY,
    val selectedSemester: Int = 1,
    val periodConfig: PeriodConfig = PeriodConfig.DEFAULT,
    val subjectsWithSlots: List<SubjectWithSlots> = emptyList(),
    val scrollableTabs: Boolean = false,
    val showNowLine: Boolean = true,
    val nowLineStyle: String = "discrete",
    val highContrast: Boolean = false,
    val hasOverlaps: Boolean = false,
    val isSemesterSwitcherVisible: Boolean = false,
    val hasAnySubjects: Boolean = false,
    val onboardingTooltipsEnabled: Boolean = true,
    val hasSeenOptimizerTooltip: Boolean = false,
    val showAutoChangeTooltip: Boolean = false,
    val dayStartTime: LocalTime = DAY_START_TIME,
    val dayEndTime: LocalTime = DAY_END_TIME,
)

private data class SchedulePeriodState(
    val selectedSemester: Int,
    val config: PeriodConfig,
    val wasAutoChanged: Boolean,
    val hasManuallyChanged: Boolean,
)

private data class ScheduleControls(
    val selectedTab: ScheduleTab,
    val isSwitcherVisible: Boolean,
    val onboardingTooltipsEnabled: Boolean,
    val hasSeenOptimizerTooltip: Boolean,
)

private data class FilteredSemesterSchedule(
    val semester: Int,
    val subjectsWithSlots: List<SubjectWithSlots>,
    val hasOverlaps: Boolean,
)

private data class ActiveScheduleState(
    val semester: Int,
    val subjectsWithSlots: List<SubjectWithSlots>,
    val hasOverlaps: Boolean,
    val effectiveHours: ScheduleHours,
)

private data class ScheduleDataState(
    val effectiveSemester: Int,
    val periodConfig: PeriodConfig,
    val subjectsWithSlots: List<SubjectWithSlots>,
    val hasOverlaps: Boolean,
    val hasAnySubjects: Boolean,
    val showAutoChangeTooltip: Boolean,
    val effectiveHours: ScheduleHours,
)

@HiltViewModel
class ScheduleViewModel
@Inject
constructor(
    private val scheduleDao: ScheduleDao,
    private val settingsRepository: SettingsRepository,
    @param:ApplicationContext private val context: Context? = null,
) : ViewModel() {

    // Opens on today. A "view in schedule" request no longer arrives here at all - it travels as
    // ScheduleFocus, applied to the pager by the screen, which then reports the day back through
    // changeTab. See ScheduleFocus for why it is not carried as navigation arguments.
    private val initialTab: ScheduleTab = run {
        val today = LocalDate.now().dayOfWeek
        ScheduleTab.entries.find { it.dayOfWeek == today } ?: ScheduleTab.MONDAY
    }

    private val _selectedTab = MutableStateFlow(initialTab)
    private val _isSemesterSwitcherVisible = MutableStateFlow(false)

    private val controls =
        combine(
            _selectedTab,
            _isSemesterSwitcherVisible,
            settingsRepository.onboardingTooltipsEnabledFlow,
            settingsRepository.hasSeenOptimizerTooltipFlow,
            ::ScheduleControls,
        )

    private val period =
        combine(
            settingsRepository.currentSemesterFlow,
            settingsRepository.periodConfigFlow,
            settingsRepository.wasSemesterAutoChangedFlow,
            settingsRepository.hasManuallyChangedSemesterFlow,
            ::SchedulePeriodState,
        )

    @OptIn(ExperimentalCoroutinesApi::class)
    private val activeSemesterSubjects =
        period
            .map { it.selectedSemester.coerceIn(1, it.config.count) }
            .distinctUntilChanged()
            .flatMapLatest { semester ->
                scheduleDao.getActiveSubjectsWithSlotsBySemester(semester).map { semesterSubjects ->
                    semester to semesterSubjects
                }
            }

    private val filteredSemesterSchedule = activeSemesterSubjects.map { (semester, semesterSubjects) ->
        val filteredSubjects = semesterSubjects.map { sWithSlots ->
            sWithSlots.copy(slots = sWithSlots.visibleSlots())
        }
        FilteredSemesterSchedule(
            semester = semester,
            subjectsWithSlots = filteredSubjects,
            hasOverlaps = detectAnyOverlap(filteredSubjects),
        )
    }

    private val activeSchedule =
        combine(
            filteredSemesterSchedule,
            settingsRepository.scheduleHours(),
        ) { filtered, hours ->
            ActiveScheduleState(
                semester = filtered.semester,
                subjectsWithSlots = filtered.subjectsWithSlots,
                hasOverlaps = filtered.hasOverlaps,
                effectiveHours = hours.accommodating(filtered.subjectsWithSlots.flatMap { it.slots }),
            )
        }

    private val scheduleData =
        combine(
                activeSchedule,
                scheduleDao.observeSubjectSemesters().distinctUntilChanged(),
                period,
            ) { active, subjectSemesters, period ->
                val effectiveSemester = period.selectedSemester.coerceIn(1, period.config.count)
                // Drop the transient emission while flatMapLatest is still loading the newly selected semester.
                if (active.semester != effectiveSemester) {
                    null
                } else {
                    val hasSubjectsInOtherSemesters =
                        period.config.count > 1 &&
                            subjectSemesters.any {
                                it in 1..period.config.count && it != effectiveSemester
                            }
                    val showAutoChangeTooltip =
                        period.config.count > 1 &&
                            (period.wasAutoChanged || (hasSubjectsInOtherSemesters && !period.hasManuallyChanged))
                    ScheduleDataState(
                        effectiveSemester = effectiveSemester,
                        periodConfig = period.config,
                        subjectsWithSlots = active.subjectsWithSlots,
                        hasOverlaps = active.hasOverlaps,
                        hasAnySubjects = subjectSemesters.isNotEmpty(),
                        showAutoChangeTooltip = showAutoChangeTooltip,
                        effectiveHours = active.effectiveHours,
                    )
                }
            }
            .filterNotNull()

    val uiState: StateFlow<ScheduleUiState> =
        combine(
                scheduleData,
                controls,
                settingsRepository.scheduleDisplaySettings(),
            ) { data, controls, display ->
                ScheduleUiState(
                    isLoading = false,
                    selectedTab = controls.selectedTab,
                    selectedSemester = data.effectiveSemester,
                    periodConfig = data.periodConfig,
                    subjectsWithSlots = data.subjectsWithSlots,
                    scrollableTabs = display.scrollableTabs,
                    showNowLine = display.showNowLine,
                    nowLineStyle = display.nowLineStyle,
                    highContrast = display.highContrast,
                    hasOverlaps = data.hasOverlaps,
                    isSemesterSwitcherVisible = controls.isSwitcherVisible && data.periodConfig.count > 1,
                    hasAnySubjects = data.hasAnySubjects,
                    onboardingTooltipsEnabled = controls.onboardingTooltipsEnabled,
                    hasSeenOptimizerTooltip = controls.hasSeenOptimizerTooltip,
                    showAutoChangeTooltip = data.showAutoChangeTooltip,
                    dayStartTime = data.effectiveHours.start,
                    dayEndTime = data.effectiveHours.end,
                )
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = ScheduleUiState(isLoading = true, selectedTab = initialTab),
            )

    fun changeTab(tab: ScheduleTab) {
        _selectedTab.value = tab
    }

    fun changeSemester(semester: Int) {
        viewModelScope.launch {
            settingsRepository.setCurrentSemester(semester)
            settingsRepository.setHasManuallyChangedSemester(true)
            settingsRepository.setWasSemesterAutoChanged(false)
        }
    }

    fun saveSlot(slot: ClassSlotUiModel) {
        viewModelScope.launch {
            val entity = slot.toEntity(slot.subjectId)
            if (entity != null) {
                scheduleDao.updateSlot(entity)
                settingsRepository.fitScheduleHoursToBounds(scheduleDao.getActiveVisibleSlotTimeBounds())
                ScheduleWidgetUtils.updateWidget(context)
            }
        }
    }

    fun toggleSemesterSwitcher() {
        _isSemesterSwitcherVisible.value = !_isSemesterSwitcherVisible.value
        if (_isSemesterSwitcherVisible.value) {
            viewModelScope.launch {
                settingsRepository.setHasManuallyChangedSemester(true)
                settingsRepository.setWasSemesterAutoChanged(false)
            }
        }
    }

    fun closeSemesterSwitcher() {
        _isSemesterSwitcherVisible.value = false
    }

    fun deleteSlot(slotId: Long) {
        viewModelScope.launch {
            scheduleDao.deleteSlotById(slotId)
            settingsRepository.fitScheduleHoursToBounds(scheduleDao.getActiveVisibleSlotTimeBounds())
            ScheduleWidgetUtils.updateWidget(context)
        }
    }

    fun markOptimizerTooltipSeen() {
        viewModelScope.launch {
            settingsRepository.setHasSeenOptimizerTooltip(true)
        }
    }

    fun markAutoSemesterChangeTooltipSeen() {
        viewModelScope.launch {
            settingsRepository.setWasSemesterAutoChanged(false)
        }
    }
}

internal fun detectAnyOverlap(subjects: List<SubjectWithSlots>): Boolean {
    val slotsByDay =
        subjects
            .asSequence()
            .filterNot { it.subject.isDummy }
            .flatMap { it.slots.asSequence() }
            .filterNot { it.isIgnored }
            .groupBy { it.dayOfWeek }

    for (daySlots in slotsByDay.values) {
        if (daySlots.size < 2) continue
        val sorted = daySlots.sortedWith(compareBy<ClassSlot> { it.startTime }.thenBy { it.endTime })
        var maxEndTime = sorted[0].endTime
        for (i in 1 until sorted.size) {
            val slot = sorted[i]
            if (slot.startTime < maxEndTime) {
                return true
            }
            if (slot.endTime > maxEndTime) {
                maxEndTime = slot.endTime
            }
        }
    }
    return false
}

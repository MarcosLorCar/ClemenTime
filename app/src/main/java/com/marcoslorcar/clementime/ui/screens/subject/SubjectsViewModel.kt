package com.marcoslorcar.clementime.ui.screens.subject

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.marcoslorcar.clementime.data.ExamWithSubject
import com.marcoslorcar.clementime.data.PeriodConfig
import com.marcoslorcar.clementime.data.ScheduleDao
import com.marcoslorcar.clementime.data.SettingsRepository
import com.marcoslorcar.clementime.data.SubjectWithSlots
import com.marcoslorcar.clementime.ui.model.scheduleHours
import com.marcoslorcar.clementime.ui.widget.ScheduleWidgetUtils
import com.marcoslorcar.clementime.utils.DAY_END_TIME
import com.marcoslorcar.clementime.utils.DAY_START_TIME
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.LocalTime
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val SUBSCRIPTION_STOP_TIMEOUT_MS = 5_000L

data class SubjectsUiState(
    val subjects: List<SubjectWithSlots> = emptyList(),
    val activeSubjectsInSelectedSemester: List<SubjectWithSlots> = emptyList(),
    val filteredSubjects: List<SubjectWithSlots> = emptyList(),
    val hasAnySubjects: Boolean = false,
    val hasMultipleSubjects: Boolean = false,
    val selectedSemester: Int = 1,
    val periodConfig: PeriodConfig = PeriodConfig.DEFAULT,
    val searchQuery: String = "",
    val isLoading: Boolean = false,
    val selectedSubjectIds: Set<Long> = emptySet(),
    val isSelectionModeForced: Boolean = false,
    val highContrast: Boolean = false,
    val isSemesterSwitcherVisible: Boolean = false,
    val isToolsVisible: Boolean = false,
    val dayStartTime: LocalTime = DAY_START_TIME,
    val dayEndTime: LocalTime = DAY_END_TIME,
    val showExamCalendarHint: Boolean = false,
    val isExamsMode: Boolean = false,
    val exams: List<ExamWithSubject> = emptyList(),
    val examConvocatorias: List<String> = emptyList(),
    val examConvocatoriaFilter: String? = null,
    val filteredExams: List<ExamWithSubject> = emptyList(),
    val savedExamConvocatoria: String? = null,
    val isFacultyLinked: Boolean = false,
    val hasExamFeed: Boolean = false,
    val examViewMode: ExamViewMode = ExamViewMode.CALENDAR,
) {
    val isInSelectionMode: Boolean
        get() = isSelectionModeForced || selectedSubjectIds.isNotEmpty()
}

private data class SubjectPresence(
    val hasAny: Boolean,
    val hasMultiple: Boolean,
)

private data class SubjectsPeriodState(
    val effectiveSemester: Int,
    val periodConfig: PeriodConfig,
)

private data class SelectionState(
    val selectedSubjectIds: Set<Long> = emptySet(),
    val isSelectionModeForced: Boolean = false,
)

private data class SemesterSubjects(
    val semester: Int,
    val subjects: List<SubjectWithSlots>,
    val activeSubjects: List<SubjectWithSlots>,
)

private data class FilteredSubjectsState(
    val semester: Int,
    val subjects: List<SubjectWithSlots>,
    val activeSubjects: List<SubjectWithSlots>,
    val filteredSubjects: List<SubjectWithSlots>,
    val searchQuery: String,
)

private data class SemesterExams(
    val semester: Int,
    val exams: List<ExamWithSubject>,
    val convocatorias: List<String>,
)

private data class FilteredExamsState(
    val semester: Int,
    val exams: List<ExamWithSubject>,
    val savedExamConvocatoria: String?,
    val examConvocatorias: List<String>,
    val examConvocatoriaFilter: String?,
    val filteredExams: List<ExamWithSubject>,
)

private data class SubjectsDataState(
    val period: SubjectsPeriodState,
    val subjects: FilteredSubjectsState,
    val exams: FilteredExamsState,
    val presence: SubjectPresence,
)

private data class SubjectsSettingsState(
    val highContrast: Boolean,
    val dayStartTime: LocalTime,
    val dayEndTime: LocalTime,
    val showExamCalendarHint: Boolean,
    val isFacultyLinked: Boolean,
    val hasExamFeed: Boolean,
)

private data class SubjectsControlsState(
    val selection: SelectionState,
    val isSemesterSwitcherVisible: Boolean,
    val isToolsVisible: Boolean,
    val isExamsMode: Boolean,
    val examViewMode: ExamViewMode,
)

sealed interface SubjectsUiEvent {
    data class ToggleSubjectActive(val subjectId: Long, val isActive: Boolean) : SubjectsUiEvent

    data class DeleteSubject(val subjectId: Long) : SubjectsUiEvent

    data class SearchQueryChanged(val query: String) : SubjectsUiEvent

    object NukeAllSubjects : SubjectsUiEvent

    data class ToggleSubjectSelection(val subjectId: Long) : SubjectsUiEvent

    object ClearSelection : SubjectsUiEvent

    object DeleteSelectedSubjects : SubjectsUiEvent

    object EnterSelectionMode : SubjectsUiEvent

    data class ToggleGroupSelection(val subjectIds: List<Long>) : SubjectsUiEvent

    object DisableSelectedSubjects : SubjectsUiEvent

    object ToggleSelectedSubjectsActive : SubjectsUiEvent

    data class SemesterChanged(val semester: Int) : SubjectsUiEvent

    object ToggleSemesterSwitcher : SubjectsUiEvent

    object CloseSemesterSwitcher : SubjectsUiEvent

    object ToggleTools : SubjectsUiEvent

    sealed interface ExamEvent : SubjectsUiEvent

    object ToggleExamsMode : ExamEvent

    object OpenExamCalendar : ExamEvent

    object ExamCalendarHintSeen : ExamEvent

    data class SelectExamViewMode(val mode: ExamViewMode) : ExamEvent

    data class SelectExamConvocatoria(val convocatoria: String?) : ExamEvent

    data class SaveManualExam(val draft: ExamDraft) : ExamEvent

    data class DeleteManualExam(val examId: Long) : ExamEvent

    data class HideRemoteExam(val examId: Long) : ExamEvent
}

@HiltViewModel
class SubjectsViewModel
@Inject
constructor(
    private val scheduleDao: ScheduleDao,
    private val settingsRepository: SettingsRepository,
    @ApplicationContext private val context: Context? = null,
) : ViewModel() {

    private val _searchQuery = MutableStateFlow("")
    private val _selectionState = MutableStateFlow(SelectionState())
    private val _isSemesterSwitcherVisible = MutableStateFlow(false)
    private val _isToolsVisible = MutableStateFlow(false)
    private val _isExamsMode = MutableStateFlow(false)
    private val _examViewMode = MutableStateFlow(ExamViewMode.CALENDAR)

    private val periodFlow =
        combine(
                settingsRepository.currentSemesterFlow,
                settingsRepository.periodConfigFlow,
            ) { semester, config ->
                SubjectsPeriodState(
                    effectiveSemester = semester.coerceIn(1, config.count),
                    periodConfig = config,
                )
            }
            .distinctUntilChanged()

    private val effectiveSemesterFlow = periodFlow.map { it.effectiveSemester }.distinctUntilChanged()

    @OptIn(ExperimentalCoroutinesApi::class)
    private val semesterSubjectsFlow = effectiveSemesterFlow.flatMapLatest { semester ->
        scheduleDao.getAllSubjectsWithSlotsBySemester(semester).map { subjects ->
            SemesterSubjects(
                semester = semester,
                subjects = subjects,
                activeSubjects = subjects.filter { it.subject.isActive },
            )
        }
    }

    private val filteredSubjectsFlow =
        combine(
            semesterSubjectsFlow,
            _searchQuery,
        ) { semesterSubjects, query ->
            val filtered =
                if (query.isBlank()) {
                    semesterSubjects.subjects
                } else {
                    semesterSubjects.subjects.filter {
                        it.subject.name.contains(query, ignoreCase = true) ||
                            it.subject.code.contains(query, ignoreCase = true)
                    }
                }
            FilteredSubjectsState(
                semester = semesterSubjects.semester,
                subjects = semesterSubjects.subjects,
                activeSubjects = semesterSubjects.activeSubjects,
                filteredSubjects = filtered,
                searchQuery = query,
            )
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val semesterExamsFlow = effectiveSemesterFlow.flatMapLatest { semester ->
        scheduleDao.observeVisibleExamsBySemester(semester).map { exams ->
            SemesterExams(
                semester = semester,
                exams = exams,
                convocatorias = examConvocatorias(exams),
            )
        }
    }

    private val filteredExamsFlow =
        combine(
            semesterExamsFlow,
            settingsRepository.selectedExamConvocatoriaFlow,
        ) { semesterExams, savedConvocatoria ->
            val filter = resolveConvocatoriaFilter(savedConvocatoria, semesterExams.convocatorias)
            FilteredExamsState(
                semester = semesterExams.semester,
                exams = semesterExams.exams,
                savedExamConvocatoria = savedConvocatoria,
                examConvocatorias = semesterExams.convocatorias,
                examConvocatoriaFilter = filter,
                filteredExams = filterExamsByConvocatoria(semesterExams.exams, filter),
            )
        }

    private val subjectSemestersFlow =
        scheduleDao.observeSubjectSemesters().distinctUntilChanged().onEach { semesters ->
            if (semesters.isEmpty()) {
                _isExamsMode.value = false
            }
        }

    private val semesterDataFlow =
        combine(
                periodFlow,
                filteredSubjectsFlow,
                filteredExamsFlow,
                subjectSemestersFlow,
            ) { period, subjectsState, examsState, subjectSemesters ->
                // Drop transient emissions while flatMapLatest is still loading the newly selected semester.
                if (
                    subjectsState.semester != period.effectiveSemester ||
                        examsState.semester != period.effectiveSemester
                ) {
                    null
                } else {
                    SubjectsDataState(
                        period = period,
                        subjects = subjectsState,
                        exams = examsState,
                        presence =
                            SubjectPresence(
                                hasAny = subjectSemesters.isNotEmpty(),
                                hasMultiple = subjectsState.subjects.size >= 2 || subjectSemesters.size >= 2,
                            ),
                    )
                }
            }
            .filterNotNull()

    private val settingsFlow =
        combine(
            settingsRepository.highContrastFlow,
            settingsRepository.scheduleHours(),
            settingsRepository.showExamCalendarHintFlow,
            settingsRepository.selectedFacultyIdFlow,
            settingsRepository.lastKnownExamsHashFlow,
        ) { highContrast, hours, showExamCalendarHint, facultyId, examsHash ->
            SubjectsSettingsState(
                highContrast = highContrast,
                dayStartTime = hours.start,
                dayEndTime = hours.end,
                showExamCalendarHint = showExamCalendarHint,
                isFacultyLinked = facultyId.isNotBlank(),
                hasExamFeed = examsHash.isNotBlank(),
            )
        }

    private val controlsFlow =
        combine(
            _selectionState,
            _isSemesterSwitcherVisible,
            _isToolsVisible,
            _isExamsMode,
            _examViewMode,
            ::SubjectsControlsState,
        )

    val uiState: StateFlow<SubjectsUiState> =
        combine(
                semesterDataFlow,
                settingsFlow,
                controlsFlow,
            ) { data, settings, controls ->
                SubjectsUiState(
                    subjects = data.subjects.subjects,
                    activeSubjectsInSelectedSemester = data.subjects.activeSubjects,
                    filteredSubjects = data.subjects.filteredSubjects,
                    hasAnySubjects = data.presence.hasAny,
                    hasMultipleSubjects = data.presence.hasMultiple,
                    selectedSemester = data.period.effectiveSemester,
                    periodConfig = data.period.periodConfig,
                    searchQuery = data.subjects.searchQuery,
                    isLoading = false,
                    selectedSubjectIds = controls.selection.selectedSubjectIds,
                    isSelectionModeForced = controls.selection.isSelectionModeForced,
                    highContrast = settings.highContrast,
                    isSemesterSwitcherVisible =
                        controls.isSemesterSwitcherVisible && data.period.periodConfig.count > 1,
                    isToolsVisible = controls.isToolsVisible,
                    dayStartTime = settings.dayStartTime,
                    dayEndTime = settings.dayEndTime,
                    showExamCalendarHint = settings.showExamCalendarHint,
                    isExamsMode = controls.isExamsMode && data.presence.hasAny,
                    exams = data.exams.exams,
                    examConvocatorias = data.exams.examConvocatorias,
                    examConvocatoriaFilter = data.exams.examConvocatoriaFilter,
                    filteredExams = data.exams.filteredExams,
                    savedExamConvocatoria = data.exams.savedExamConvocatoria,
                    isFacultyLinked = settings.isFacultyLinked,
                    hasExamFeed = settings.hasExamFeed,
                    examViewMode = controls.examViewMode,
                )
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(SUBSCRIPTION_STOP_TIMEOUT_MS),
                initialValue = SubjectsUiState(isLoading = true),
            )

    fun onEvent(event: SubjectsUiEvent) {
        when (event) {
            is SubjectsUiEvent.SearchQueryChanged -> {
                _searchQuery.value = event.query
            }
            is SubjectsUiEvent.ToggleSubjectActive -> {
                viewModelScope.launch {
                    scheduleDao.updateSubjectActiveStatus(event.subjectId, event.isActive)
                    ScheduleWidgetUtils.updateWidget(context)
                }
            }
            is SubjectsUiEvent.DeleteSubject -> {
                viewModelScope.launch {
                    scheduleDao.deleteSubjectById(event.subjectId)
                    ScheduleWidgetUtils.updateWidget(context)
                }
            }
            is SubjectsUiEvent.NukeAllSubjects -> {
                viewModelScope.launch {
                    scheduleDao.deleteAllSubjects()
                    ScheduleWidgetUtils.updateWidget(context)
                }
            }
            is SubjectsUiEvent.ToggleSubjectSelection -> {
                _selectionState.update { state ->
                    val updated = state.selectedSubjectIds.toMutableSet()
                    if (updated.contains(event.subjectId)) {
                        updated.remove(event.subjectId)
                    } else {
                        updated.add(event.subjectId)
                    }
                    state.copy(selectedSubjectIds = updated)
                }
            }
            is SubjectsUiEvent.ClearSelection -> {
                clearSelection()
            }
            is SubjectsUiEvent.DeleteSelectedSubjects -> {
                viewModelScope.launch {
                    val idsToDelete = _selectionState.value.selectedSubjectIds.toList()
                    scheduleDao.deleteSubjectsByIds(idsToDelete)
                    ScheduleWidgetUtils.updateWidget(context)
                    clearSelection()
                }
            }
            is SubjectsUiEvent.EnterSelectionMode -> {
                _selectionState.update { it.copy(isSelectionModeForced = true) }
            }
            is SubjectsUiEvent.ToggleGroupSelection -> {
                _selectionState.update { state ->
                    val updated = state.selectedSubjectIds.toMutableSet()
                    val allSelected = event.subjectIds.isNotEmpty() && event.subjectIds.all { updated.contains(it) }
                    if (allSelected) {
                        updated.removeAll(event.subjectIds.toSet())
                    } else {
                        updated.addAll(event.subjectIds)
                    }
                    state.copy(selectedSubjectIds = updated)
                }
            }
            is SubjectsUiEvent.DisableSelectedSubjects -> {
                viewModelScope.launch {
                    val idsToDisable = _selectionState.value.selectedSubjectIds.toList()
                    scheduleDao.updateSubjectsActiveStatus(idsToDisable, false)
                    ScheduleWidgetUtils.updateWidget(context)
                    clearSelection()
                }
            }
            is SubjectsUiEvent.ToggleSelectedSubjectsActive -> {
                viewModelScope.launch {
                    val loadedById = uiState.value.subjects.associateBy { it.subject.id }
                    val selectedSubjects = _selectionState.value.selectedSubjectIds.mapNotNull { loadedById[it] }
                    if (selectedSubjects.isNotEmpty()) {
                        val selectedIds = selectedSubjects.map { it.subject.id }
                        val allActive = selectedSubjects.all { it.subject.isActive }
                        scheduleDao.updateSubjectsActiveStatus(selectedIds, !allActive)
                        ScheduleWidgetUtils.updateWidget(context)
                    }
                    clearSelection()
                }
            }
            is SubjectsUiEvent.SemesterChanged -> {
                clearSelection()
                viewModelScope.launch {
                    settingsRepository.setCurrentSemester(event.semester)
                    settingsRepository.setHasManuallyChangedSemester(true)
                    settingsRepository.setWasSemesterAutoChanged(false)
                }
            }
            is SubjectsUiEvent.ToggleSemesterSwitcher -> {
                val nextVisible = !_isSemesterSwitcherVisible.value
                _isSemesterSwitcherVisible.value = nextVisible
                if (nextVisible) {
                    viewModelScope.launch {
                        settingsRepository.setHasManuallyChangedSemester(true)
                        settingsRepository.setWasSemesterAutoChanged(false)
                    }
                }
            }
            is SubjectsUiEvent.CloseSemesterSwitcher -> {
                _isSemesterSwitcherVisible.value = false
            }
            is SubjectsUiEvent.ToggleTools -> {
                val nextVisible = !_isToolsVisible.value
                _isToolsVisible.value = nextVisible
                if (!nextVisible) {
                    _searchQuery.value = ""
                }
            }
            is SubjectsUiEvent.ExamEvent -> handleExamEvent(event)
        }
    }

    private fun handleExamEvent(event: SubjectsUiEvent.ExamEvent) {
        when (event) {
            SubjectsUiEvent.OpenExamCalendar ->
                viewModelScope.launch {
                    val readyState = uiState.first { !it.isLoading }
                    _isExamsMode.value = readyState.hasAnySubjects
                    _examViewMode.value = ExamViewMode.CALENDAR
                    clearSelection()
                }
            SubjectsUiEvent.ExamCalendarHintSeen -> {
                viewModelScope.launch { settingsRepository.markExamCalendarHintSeen() }
            }
            is SubjectsUiEvent.ToggleExamsMode -> {
                val nextExamsMode = if (_isExamsMode.value) false else uiState.value.hasAnySubjects
                _isExamsMode.value = nextExamsMode
                clearSelection()
            }
            is SubjectsUiEvent.SelectExamViewMode -> {
                _examViewMode.value = event.mode
            }
            is SubjectsUiEvent.SelectExamConvocatoria -> {
                val persisted = event.convocatoria?.trim()?.takeIf { it.isNotEmpty() } ?: EXAM_CONVOCATORIA_ALL
                viewModelScope.launch {
                    settingsRepository.setSelectedExamConvocatoria(persisted)
                }
            }
            is SubjectsUiEvent.SaveManualExam -> {
                viewModelScope.launch { scheduleDao.saveManualExam(event.draft) }
            }
            is SubjectsUiEvent.DeleteManualExam -> {
                viewModelScope.launch { scheduleDao.deleteManualExamById(event.examId) }
            }
            is SubjectsUiEvent.HideRemoteExam -> {
                viewModelScope.launch { scheduleDao.setRemoteExamHidden(event.examId, true) }
            }
        }
    }

    private fun clearSelection() {
        _selectionState.value = SelectionState()
    }
}

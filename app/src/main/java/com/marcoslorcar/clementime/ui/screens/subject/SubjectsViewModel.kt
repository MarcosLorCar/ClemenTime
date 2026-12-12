package com.marcoslorcar.clementime.ui.screens.subject

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.marcoslorcar.clementime.data.ExamWithSubject
import com.marcoslorcar.clementime.data.PeriodConfig
import com.marcoslorcar.clementime.data.ScheduleDao
import com.marcoslorcar.clementime.data.SubjectWithSlots
import com.marcoslorcar.clementime.ui.widget.ScheduleWidgetUtils
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalTime
import javax.inject.Inject

data class SubjectsUiState(
    val subjects: List<SubjectWithSlots> = emptyList(),
    val selectedSemester: Int = 1,
    val periodConfig: PeriodConfig = PeriodConfig.DEFAULT,
    val searchQuery: String = "",
    val isLoading: Boolean = false,
    val selectedSubjectIds: Set<Long> = emptySet(),
    val isSelectionModeForced: Boolean = false,
    val highContrast: Boolean = false,
    val isSemesterSwitcherVisible: Boolean = false,
    val isToolsVisible: Boolean = false,
    val dayStartTime: LocalTime = LocalTime.of(8, 30),
    val dayEndTime: LocalTime = LocalTime.of(21, 30),
    val showExamCalendarHint: Boolean = false,
    val isExamsMode: Boolean = false,
    val exams: List<ExamWithSubject> = emptyList(),
    val savedExamConvocatoria: String? = null,
    val isFacultyLinked: Boolean = false,
    val hasExamFeed: Boolean = false,
    val examViewMode: ExamViewMode = ExamViewMode.CALENDAR
) {
    val isInSelectionMode: Boolean
        get() = isSelectionModeForced || selectedSubjectIds.isNotEmpty()

    val subjectsInSelectedSemester: List<SubjectWithSlots>
        get() = subjects.filter { it.subject.semester == selectedSemester }

    val activeSubjectsInSelectedSemester: List<SubjectWithSlots>
        get() = subjectsInSelectedSemester.filter { it.subject.isActive }

    val examConvocatorias: List<String>
        get() = examConvocatorias(exams)

    val examConvocatoriaFilter: String?
        get() = resolveConvocatoriaFilter(savedExamConvocatoria, examConvocatorias)

    val filteredExams: List<ExamWithSubject>
        get() = filterExamsByConvocatoria(exams, examConvocatoriaFilter)

    val filteredSubjects: List<SubjectWithSlots>
        get() = subjectsInSelectedSemester
            .filter {
                searchQuery.isBlank() ||
                it.subject.name.contains(searchQuery, ignoreCase = true) ||
                it.subject.code.contains(searchQuery, ignoreCase = true)
            }
}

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
class SubjectsViewModel @Inject constructor(
    private val scheduleDao: ScheduleDao,
    private val settingsRepository: com.marcoslorcar.clementime.data.SettingsRepository,
    @ApplicationContext private val context: Context? = null
) : ViewModel() {

    private val _uiState = MutableStateFlow(SubjectsUiState(isLoading = true))
    val uiState: StateFlow<SubjectsUiState> = _uiState.asStateFlow()

    init {
        loadSubjects()
        observeSettings()
        observeExams()
    }

    private fun observeSettings() {
        viewModelScope.launch {
            settingsRepository.showExamCalendarHintFlow.collect { show ->
                _uiState.update { it.copy(showExamCalendarHint = show) }
            }
        }
        viewModelScope.launch {
            settingsRepository.highContrastFlow.collect { hc ->
                _uiState.update { it.copy(highContrast = hc) }
            }
        }
        viewModelScope.launch {
            settingsRepository.currentSemesterFlow.collect { semester ->
                _uiState.update { state ->
                    state.copy(selectedSemester = semester.coerceIn(1, state.periodConfig.count))
                }
            }
        }
        viewModelScope.launch {
            settingsRepository.periodConfigFlow.collect { config ->
                _uiState.update { state ->
                    state.copy(
                        periodConfig = config,
                        selectedSemester = state.selectedSemester.coerceIn(1, config.count),
                        isSemesterSwitcherVisible = if (config.count <= 1) false else state.isSemesterSwitcherVisible
                    )
                }
            }
        }
        viewModelScope.launch {
            settingsRepository.selectedFacultyIdFlow.collect { facultyId ->
                _uiState.update { it.copy(isFacultyLinked = facultyId.isNotBlank()) }
            }
        }
        viewModelScope.launch {
            settingsRepository.lastKnownExamsHashFlow.collect { hash ->
                _uiState.update { it.copy(hasExamFeed = hash.isNotBlank()) }
            }
        }
        viewModelScope.launch {
            settingsRepository.selectedExamConvocatoriaFlow.collect { saved ->
                _uiState.update { it.copy(savedExamConvocatoria = saved) }
            }
        }
        viewModelScope.launch {
            combine(
                settingsRepository.dayStartHourFlow,
                settingsRepository.dayStartMinuteFlow,
                settingsRepository.dayEndHourFlow,
                settingsRepository.dayEndMinuteFlow
            ) { sh, sm, eh, em ->
                LocalTime.of(sh, sm) to LocalTime.of(eh, em)
            }.collect { (start, end) ->
                _uiState.update { it.copy(dayStartTime = start, dayEndTime = end) }
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observeExams() {
        viewModelScope.launch {
            _uiState.map { it.selectedSemester }
                .distinctUntilChanged()
                .flatMapLatest { semester -> scheduleDao.observeVisibleExamsBySemester(semester) }
                .collect { exams ->
                    _uiState.update { state -> state.copy(exams = exams) }
                }
        }
    }

    private fun loadSubjects() {
        viewModelScope.launch {
            scheduleDao.getAllSubjectsWithSlots()
                .collect { list ->
                    _uiState.update { state ->
                        state.copy(
                            subjects = list,
                            isLoading = false,
                            isExamsMode = if (list.isEmpty()) false else state.isExamsMode
                        )
                    }
                }
        }
    }

    fun onEvent(event: SubjectsUiEvent) {
        when (event) {
            is SubjectsUiEvent.SearchQueryChanged -> {
                _uiState.update { it.copy(searchQuery = event.query) }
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
                _uiState.update { state ->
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
                _uiState.update { it.copy(selectedSubjectIds = emptySet(), isSelectionModeForced = false) }
            }
            is SubjectsUiEvent.DeleteSelectedSubjects -> {
                viewModelScope.launch {
                    val idsToDelete = _uiState.value.selectedSubjectIds.toList()
                    scheduleDao.deleteSubjectsByIds(idsToDelete)
                    ScheduleWidgetUtils.updateWidget(context)
                    _uiState.update { it.copy(selectedSubjectIds = emptySet(), isSelectionModeForced = false) }
                }
            }
            is SubjectsUiEvent.EnterSelectionMode -> {
                _uiState.update { it.copy(isSelectionModeForced = true) }
            }
            is SubjectsUiEvent.ToggleGroupSelection -> {
                _uiState.update { state ->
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
                    val idsToDisable = _uiState.value.selectedSubjectIds.toList()
                    scheduleDao.updateSubjectsActiveStatus(idsToDisable, false)
                    ScheduleWidgetUtils.updateWidget(context)
                    _uiState.update { it.copy(selectedSubjectIds = emptySet(), isSelectionModeForced = false) }
                }
            }
            is SubjectsUiEvent.ToggleSelectedSubjectsActive -> {
                viewModelScope.launch {
                    val selectedIds = _uiState.value.selectedSubjectIds.toList()
                    val selectedSubjects = _uiState.value.subjects.filter { selectedIds.contains(it.subject.id) }
                    val allActive = selectedSubjects.all { it.subject.isActive }
                    
                    scheduleDao.updateSubjectsActiveStatus(selectedIds, !allActive)
                    ScheduleWidgetUtils.updateWidget(context)
                    _uiState.update { it.copy(selectedSubjectIds = emptySet(), isSelectionModeForced = false) }
                }
            }
            is SubjectsUiEvent.SemesterChanged -> {
                viewModelScope.launch {
                    settingsRepository.setCurrentSemester(event.semester)
                    settingsRepository.setHasManuallyChangedSemester(true)
                    settingsRepository.setWasSemesterAutoChanged(false)
                }
            }
            is SubjectsUiEvent.ToggleSemesterSwitcher -> {
                _uiState.update { state ->
                    val nextVisible = !state.isSemesterSwitcherVisible
                    if (nextVisible) {
                        viewModelScope.launch {
                            settingsRepository.setHasManuallyChangedSemester(true)
                            settingsRepository.setWasSemesterAutoChanged(false)
                        }
                    }
                    state.copy(isSemesterSwitcherVisible = nextVisible)
                }
            }
            is SubjectsUiEvent.CloseSemesterSwitcher -> {
                _uiState.update { it.copy(isSemesterSwitcherVisible = false) }
            }
            is SubjectsUiEvent.ToggleTools -> {
                _uiState.update { state ->
                    val nextVisible = !state.isToolsVisible
                    state.copy(
                        isToolsVisible = nextVisible,
                        searchQuery = if (!nextVisible) "" else state.searchQuery
                    )
                }
            }
            is SubjectsUiEvent.ExamEvent -> handleExamEvent(event)
        }
    }

    private fun handleExamEvent(event: SubjectsUiEvent.ExamEvent) {
        when (event) {
            SubjectsUiEvent.OpenExamCalendar -> viewModelScope.launch {
                uiState.first { !it.isLoading }
                _uiState.update {
                    it.copy(
                        isExamsMode = it.subjects.isNotEmpty(),
                        examViewMode = ExamViewMode.CALENDAR,
                        selectedSubjectIds = emptySet(),
                        isSelectionModeForced = false
                    )
                }
            }
            SubjectsUiEvent.ExamCalendarHintSeen -> {
                viewModelScope.launch { settingsRepository.markExamCalendarHintSeen() }
            }
            is SubjectsUiEvent.ToggleExamsMode -> {
                _uiState.update {
                    val nextExamsMode = if (it.isExamsMode) false else it.subjects.isNotEmpty()
                    it.copy(
                        isExamsMode = nextExamsMode,
                        selectedSubjectIds = emptySet(),
                        isSelectionModeForced = false
                    )
                }
            }
            is SubjectsUiEvent.SelectExamViewMode -> {
                _uiState.update { it.copy(examViewMode = event.mode) }
            }
            is SubjectsUiEvent.SelectExamConvocatoria -> {
                val persisted = event.convocatoria?.trim()?.takeIf { it.isNotEmpty() } ?: EXAM_CONVOCATORIA_ALL
                _uiState.update { it.copy(savedExamConvocatoria = persisted) }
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
}

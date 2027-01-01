package com.marcoslorcar.clementime.ui.screens.conflictresolver

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.marcoslorcar.clementime.data.ScheduleDao
import com.marcoslorcar.clementime.data.SettingsRepository
import com.marcoslorcar.clementime.data.SubjectWithSlots
import com.marcoslorcar.clementime.ui.widget.ScheduleWidgetUtils
import com.marcoslorcar.clementime.utils.ConflictSolver
import com.marcoslorcar.clementime.utils.ScheduleSolution
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class PreferenceMode {
    FREE_DAYS,
    COMPACTNESS,
}

data class ConflictResolverUiState(
    val isLoading: Boolean = true,
    val solutions: List<ScheduleSolution> = emptyList(),
    val subjects: List<SubjectWithSlots> = emptyList(),
    val preferenceMode: PreferenceMode = PreferenceMode.FREE_DAYS,
    val canUndo: Boolean = false,
    val onboardingTooltipsEnabled: Boolean = true,
    val hasSeenPrioritiesTooltip: Boolean = false,
    val hasSeenApplyTooltip: Boolean = false,
    /** Ids of subjects where the optimizer actually had a lab choice to make. */
    val ambiguousSubjectIds: Set<Long> = emptySet(),
)

private data class SolvedSchedule(
    val subjects: List<SubjectWithSlots>,
    val solutions: List<ScheduleSolution>,
    val ambiguousSubjectIds: Set<Long>,
)

private data class SortedSchedule(
    val subjects: List<SubjectWithSlots>,
    val solutions: List<ScheduleSolution>,
    val preferenceMode: PreferenceMode,
    val ambiguousSubjectIds: Set<Long>,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ConflictResolverViewModel
internal constructor(
    private val dao: ScheduleDao,
    private val settingsRepository: SettingsRepository,
    @ApplicationContext private val context: Context? = null,
    solverDispatcher: CoroutineDispatcher = Dispatchers.Default,
    solveConflicts: ((List<SubjectWithSlots>) -> List<ScheduleSolution>)? = null,
) : ViewModel() {

    @Inject
    constructor(
        dao: ScheduleDao,
        settingsRepository: SettingsRepository,
        @ApplicationContext context: Context?,
    ) : this(dao, settingsRepository, context, Dispatchers.Default, null)

    private val _preferenceMode = MutableStateFlow(PreferenceMode.FREE_DAYS)
    private var lastAppliedLabSelections: Map<Long, String?>? = null

    private val solvedScheduleFlow =
        settingsRepository.currentSemesterFlow
            .distinctUntilChanged()
            .flatMapLatest { semester ->
                dao.getAllSubjectsWithSlotsBySemester(semester)
            }
            .mapLatest { subjects ->
                try {
                    val solverContext = currentCoroutineContext()
                    val solverJob = solverContext[Job]
                    val solutions =
                        if (solveConflicts != null) {
                            solveConflicts(subjects)
                        } else {
                            ConflictSolver.findSolutions(
                                subjects = subjects,
                                maxSolutions = ConflictSolver.DEFAULT_MAX_SOLUTIONS,
                                isCancelled = { solverJob?.isActive == false },
                            )
                        }
                    solverContext.ensureActive()
                    val selectedLabGroupBySubjectId = subjects.associate {
                        it.subject.id to it.subject.selectedLabGroup
                    }
                    val mappedSolutions = solutions.map { solution ->
                        val isCurrent =
                            solution.labSelections.isNotEmpty() &&
                                solution.labSelections.all { (subId, groups) ->
                                    val selected = selectedLabGroupBySubjectId[subId]
                                    selected != null && groups.contains(selected)
                                }
                        solution.copy(isCurrent = isCurrent)
                    }

                    val ambiguousSubjectIds =
                        subjects
                            .filter {
                                !it.subject.isDummy &&
                                    it.subject.selectedLabGroup == null &&
                                    ConflictSolver.labVariantCount(it) > 1
                            }
                            .map { it.subject.id }
                            .toSet()

                    SolvedSchedule(
                        subjects = subjects,
                        solutions = mappedSolutions,
                        ambiguousSubjectIds = ambiguousSubjectIds,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    SolvedSchedule(
                        subjects = subjects,
                        solutions = emptyList(),
                        ambiguousSubjectIds = emptySet(),
                    )
                }
            }
            .flowOn(solverDispatcher)

    private val sortedSolutionsFlow =
        combine(
                solvedScheduleFlow,
                _preferenceMode,
            ) { solved, prefMode ->
                val sortedSolutions =
                    when (prefMode) {
                        PreferenceMode.FREE_DAYS -> solved.solutions.sortedWith(FREE_DAYS_COMPARATOR)
                        PreferenceMode.COMPACTNESS -> solved.solutions.sortedWith(COMPACTNESS_COMPARATOR)
                    }
                SortedSchedule(
                    subjects = solved.subjects,
                    solutions = sortedSolutions,
                    preferenceMode = prefMode,
                    ambiguousSubjectIds = solved.ambiguousSubjectIds,
                )
            }
            .flowOn(solverDispatcher)

    val uiState: StateFlow<ConflictResolverUiState> =
        combine(
                sortedSolutionsFlow,
                settingsRepository.onboardingTooltipsEnabledFlow.distinctUntilChanged(),
                settingsRepository.hasSeenResolverPrioritiesTooltipFlow.distinctUntilChanged(),
                settingsRepository.hasSeenResolverApplyTooltipFlow.distinctUntilChanged(),
            ) { sorted, onboardingEnabled, seenPriorities, seenApply ->
                ConflictResolverUiState(
                    isLoading = false,
                    solutions = sorted.solutions,
                    subjects = sorted.subjects,
                    preferenceMode = sorted.preferenceMode,
                    canUndo = lastAppliedLabSelections != null,
                    onboardingTooltipsEnabled = onboardingEnabled,
                    hasSeenPrioritiesTooltip = seenPriorities,
                    hasSeenApplyTooltip = seenApply,
                    ambiguousSubjectIds = sorted.ambiguousSubjectIds,
                )
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = ConflictResolverUiState(),
            )

    fun setPreferenceMode(mode: PreferenceMode) {
        _preferenceMode.value = mode
    }

    fun applySolution(solution: ScheduleSolution) {
        val currentSubjects = uiState.value.subjects
        lastAppliedLabSelections = currentSubjects.associate {
            it.subject.id to it.subject.selectedLabGroup
        }

        viewModelScope.launch {
            val selections = solution.labSelections.mapValues { it.value.first() }
            dao.updateSelectedLabGroups(selections)
            ScheduleWidgetUtils.updateWidget(context)
        }
    }

    fun undoLastApply() {
        val previous = lastAppliedLabSelections ?: return
        viewModelScope.launch {
            dao.updateSelectedLabGroups(previous)
            ScheduleWidgetUtils.updateWidget(context)
            lastAppliedLabSelections = null
        }
    }

    fun toggleSlotIgnored(slotId: Long, isIgnored: Boolean) {
        viewModelScope.launch {
            dao.updateSlotIgnoredStatus(slotId, isIgnored)
            ScheduleWidgetUtils.updateWidget(context)
        }
    }

    fun selectLabGroup(subjectId: Long, labGroupName: String?) {
        viewModelScope.launch {
            dao.updateSelectedLabGroup(subjectId, labGroupName)
            ScheduleWidgetUtils.updateWidget(context)
        }
    }

    fun markPrioritiesTooltipSeen() {
        viewModelScope.launch {
            settingsRepository.setHasSeenResolverPrioritiesTooltip(true)
        }
    }

    fun markApplyTooltipSeen() {
        viewModelScope.launch {
            settingsRepository.setHasSeenResolverApplyTooltip(true)
        }
    }

    private companion object {
        val FREE_DAYS_COMPARATOR: Comparator<ScheduleSolution> =
            compareByDescending<ScheduleSolution> { it.isCurrent }
                .thenBy { it.overlappingSlotIds.size }
                .thenBy { it.overlapsCount }
                .thenByDescending { it.freeDaysCount }
                .thenByDescending { it.compactnessScore }

        val COMPACTNESS_COMPARATOR: Comparator<ScheduleSolution> =
            compareByDescending<ScheduleSolution> { it.isCurrent }
                .thenBy { it.overlappingSlotIds.size }
                .thenBy { it.overlapsCount }
                .thenByDescending { it.compactnessScore }
                .thenByDescending { it.freeDaysCount }
    }
}

package com.marcoslorcar.clementime.ui.screens.scheduleimport

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.marcoslorcar.clementime.R
import com.marcoslorcar.clementime.data.EntryType
import com.marcoslorcar.clementime.data.PeriodConfig
import com.marcoslorcar.clementime.data.SettingsRepository
import com.marcoslorcar.clementime.data.Subject
import com.marcoslorcar.clementime.data.SubjectWithSlots
import com.marcoslorcar.clementime.data.TermCodeParser
import com.marcoslorcar.clementime.data.importing.model.ImportFile
import com.marcoslorcar.clementime.data.importing.model.ImportSourceType
import com.marcoslorcar.clementime.data.importing.model.JsonFlatSlot
import com.marcoslorcar.clementime.data.importing.model.JsonSubject
import com.marcoslorcar.clementime.data.importing.model.RemoteImportFaculty
import com.marcoslorcar.clementime.data.importing.model.ScheduleCatalog
import com.marcoslorcar.clementime.data.importing.model.ScheduleJsonSchema
import com.marcoslorcar.clementime.data.importing.model.SelectedSubject
import com.marcoslorcar.clementime.data.importing.parser.JsonScheduleParser
import com.marcoslorcar.clementime.data.importing.repository.CacheMetadata
import com.marcoslorcar.clementime.data.importing.repository.ImportRepository
import com.marcoslorcar.clementime.data.importing.repository.RemoteCacheSnapshot
import com.marcoslorcar.clementime.ui.screens.scheduleimport.model.ConflictDetail
import com.marcoslorcar.clementime.ui.screens.scheduleimport.model.ConflictStatus
import com.marcoslorcar.clementime.ui.screens.scheduleimport.model.TheoryOverlap
import com.marcoslorcar.clementime.ui.widget.ScheduleWidgetUtils
import com.marcoslorcar.clementime.utils.ConflictSolver
import com.marcoslorcar.clementime.utils.ScheduleDiffChecker
import com.marcoslorcar.clementime.worker.FcmTopicManager
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface ImportUiState {
    object LoadingLibrary : ImportUiState

    data class Library(
        val files: List<ImportFile>,
        val error: String? = null,
        val searchQuery: String = "",
    ) : ImportUiState

    object Parsing : ImportUiState

    data class Selection(
        val schema: ScheduleJsonSchema,
        val selectedSubjects: Set<SelectedSubject>,
        val searchQuery: String = "",
        val selectedFile: ImportFile,
        val conflictStatus: ConflictStatus = ConflictStatus.None,
        val existingSubjects: List<SubjectWithSlots> = emptyList(),
        val linkedFacultyToReplace: String? = null,
        val onboardingEnabled: Boolean = true,
        val hasSeenConflictTooltip: Boolean = false,
        val hasSeenPreviewTooltip: Boolean = false,
    ) : ImportUiState

    object Importing : ImportUiState

    object Success : ImportUiState

    data class Error(val message: String) : ImportUiState
}

@HiltViewModel
class ImportViewModel
internal constructor(
    private val repository: ImportRepository,
    private val parser: JsonScheduleParser,
    @ApplicationContext private val context: Context? = null,
    private val settingsRepository: SettingsRepository,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {

    @Inject
    constructor(
        repository: ImportRepository,
        parser: JsonScheduleParser,
        @ApplicationContext context: Context?,
        settingsRepository: SettingsRepository,
    ) : this(repository, parser, context, settingsRepository, Dispatchers.IO, Dispatchers.Default)

    private val _uiState = MutableStateFlow<ImportUiState>(ImportUiState.LoadingLibrary)
    val uiState: StateFlow<ImportUiState> = _uiState.asStateFlow()

    private var conflictCalculationJob: Job? = null

    init {
        viewModelScope.launch {
            kotlinx.coroutines.flow
                .combine(
                    settingsRepository.onboardingTooltipsEnabledFlow,
                    settingsRepository.hasSeenImportConflictTooltipFlow,
                    settingsRepository.hasSeenImportPreviewTooltipFlow,
                ) { enabled, seenConflict, seenPreview ->
                    Triple(enabled, seenConflict, seenPreview)
                }
                .collect { (enabled, seenConflict, seenPreview) ->
                    // update{} rather than read-then-write: this collector fires independently of user
                    // interaction, so a plain `_uiState.value = current.copy(...)` could publish a
                    // snapshot captured before a concurrent edit and silently discard it (it was
                    // wiping freshly-computed conflictStatus).
                    _uiState.update { current ->
                        if (current is ImportUiState.Selection) {
                            current.copy(
                                onboardingEnabled = enabled,
                                hasSeenConflictTooltip = seenConflict,
                                hasSeenPreviewTooltip = seenPreview,
                            )
                        } else {
                            current
                        }
                    }
                }
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun <T> Flow<T>.firstOrDefault(default: T): T =
        try {
            first()
        } catch (e: CancellationException) {
            throw e
        } catch (ignore: Exception) {
            default
        }

    fun loadLibrary(context: Context) {
        loadLibraryInternal(
            loadLocalFiles = { repository.listAvailableImportFiles(context) },
            loadCacheSnapshot = { repository.readRemoteCacheSnapshot(context) },
            offlineCachedMessage = { context.getString(R.string.import_offline_cached_schedules) },
            onlineUnreachableMessage = { context.getString(R.string.import_library_online_unreachable) },
            loadErrorMessage = { message -> context.getString(R.string.import_error_load_library, message) },
        )
    }

    @Suppress("TooGenericExceptionCaught")
    internal fun loadLibraryInternal(
        loadLocalFiles: suspend () -> List<ImportFile>,
        loadCacheSnapshot: suspend () -> RemoteCacheSnapshot,
        offlineCachedMessage: () -> String = { "offline_cached" },
        onlineUnreachableMessage: () -> String = { "online_unreachable" },
        loadErrorMessage: (String) -> String = { "error:$it" },
    ) {
        viewModelScope.launch {
            _uiState.value = ImportUiState.LoadingLibrary
            try {
                val prefs = settingsRepository.readImportLibraryPreferences()
                val baseUrl = repository.normalizeGitHubUrl(prefs.githubRepoBaseUrl)

                val (catalogResult, localFiles, cacheSnapshot) =
                    coroutineScope {
                        val catalogDeferred = async { repository.fetchRemoteCatalog(baseUrl) }
                        val localFilesDeferred = async { loadLocalFiles() }
                        val cacheSnapshotDeferred = async { loadCacheSnapshot() }
                        Triple(
                            catalogDeferred.await(),
                            localFilesDeferred.await(),
                            cacheSnapshotDeferred.await(),
                        )
                    }

                val activeUniId = prefs.selectedUniversityId
                val activeFacId = prefs.selectedFacultyId
                val activeFaculty = RemoteImportFaculty(activeUniId, activeFacId)
                val remoteFiles =
                    catalogResult.fold(
                        onSuccess = { (effectiveBaseUrl, catalog, isLegacyFallback) ->
                            mapCatalogToImportFiles(
                                effectiveBaseUrl = effectiveBaseUrl,
                                catalog = catalog,
                                cacheMetadata = cacheSnapshot.metadata,
                                cachedScheduleIds = cacheSnapshot.cachedScheduleIds,
                                activeFaculty = activeFaculty,
                                isLegacyFallback = isLegacyFallback,
                            )
                        },
                        onFailure = { _ ->
                            mapOfflineCacheToImportFiles(
                                cacheMetadata = cacheSnapshot.metadata,
                                cachedScheduleIds = cacheSnapshot.cachedScheduleIds,
                                activeUniId = activeUniId,
                                activeFacId = activeFacId,
                            )
                        },
                    )

                val combined = remoteFiles + localFiles
                val errorMsg =
                    if (catalogResult.isFailure && remoteFiles.isNotEmpty()) {
                        offlineCachedMessage()
                    } else if (catalogResult.isFailure) {
                        onlineUnreachableMessage()
                    } else {
                        null
                    }

                _uiState.value = ImportUiState.Library(combined, errorMsg)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.value = ImportUiState.Library(emptyList(), loadErrorMessage(e.localizedMessage.orEmpty()))
            }
        }
    }

    internal fun mapCatalogToImportFiles(
        effectiveBaseUrl: String,
        catalog: ScheduleCatalog,
        cacheMetadata: List<CacheMetadata>,
        cachedScheduleIds: Set<String>,
        activeFaculty: RemoteImportFaculty = RemoteImportFaculty("", ""),
        isLegacyFallback: Boolean = false,
    ): List<ImportFile> =
        buildCatalogImportFiles(
            effectiveBaseUrl = effectiveBaseUrl,
            catalog = catalog,
            cacheMetadata = cacheMetadata,
            cachedScheduleIds = cachedScheduleIds,
            activeFaculty = activeFaculty,
            isLegacyFallback = isLegacyFallback,
            resolveScheduleUrl = repository::resolveScheduleUrl,
        )

    internal fun mapOfflineCacheToImportFiles(
        cacheMetadata: List<CacheMetadata>,
        cachedScheduleIds: Set<String>,
        activeUniId: String,
        activeFacId: String,
    ): List<ImportFile> =
        buildOfflineCacheImportFiles(
            cacheMetadata = cacheMetadata,
            cachedScheduleIds = cachedScheduleIds,
            activeUniId = activeUniId,
            activeFacId = activeFacId,
        )

    fun loadFile(context: Context, file: ImportFile) {
        cancelConflictCalculation()
        viewModelScope.launch {
            _uiState.value = ImportUiState.Parsing
            try {
                val schemaResult: Result<ScheduleJsonSchema> =
                    when (file.sourceType) {
                        ImportSourceType.REMOTE -> {
                            repository.fetchRemoteScheduleSchema(context, file)
                        }
                        ImportSourceType.CUSTOM -> {
                            val filePath = file.fileUri
                            if (filePath.isNullOrBlank()) {
                                Result.failure(
                                    IllegalArgumentException(context.getString(R.string.file_not_found_message))
                                )
                            } else {
                                parseCustomScheduleFile(filePath)
                            }
                        }
                    }

                val parsedSchema = schemaResult.getOrNull()
                val candidateSemesters =
                    when {
                        parsedSchema?.semester != null -> listOf(parsedSchema.semester)
                        parsedSchema != null ->
                            (parsedSchema.subjects.mapNotNull { it.semester } +
                                    parsedSchema.years.flatMap { y ->
                                        y.subjects.mapNotNull { it.semester } +
                                            y.groups.flatMap { g -> g.subjects.mapNotNull { it.semester } }
                                    })
                                .distinct()
                                .ifEmpty {
                                    listOf(TermCodeParser.parseTermIndex(file.termId ?: file.id) ?: 1)
                                }
                        else -> listOf(1)
                    }
                val prevUniId = settingsRepository.selectedUniversityIdFlow.firstOrDefault("")
                val prevFacId = settingsRepository.selectedFacultyIdFlow.firstOrDefault("")
                val isSwitchingFaculty = isSwitchingFaculty(prevUniId, prevFacId, file)
                val linkedFacultyToReplace =
                    if (isSwitchingFaculty && repository.hasAnyStoredSubjects()) {
                        settingsRepository.selectedFacultyNameFlow.firstOrDefault("").ifBlank { prevFacId.uppercase() }
                    } else {
                        null
                    }
                val existing = loadExistingActiveSubjects(candidateSemesters, isSwitchingFaculty)
                val onboardingEnabled = settingsRepository.onboardingTooltipsEnabledFlow.first()
                val hasSeenConflictTooltip = settingsRepository.hasSeenImportConflictTooltipFlow.first()
                val hasSeenPreviewTooltip = settingsRepository.hasSeenImportPreviewTooltipFlow.first()

                schemaResult.fold(
                    onSuccess = { schema ->
                        _uiState.value =
                            ImportUiState.Selection(
                                schema = schema,
                                selectedSubjects = emptySet(),
                                selectedFile = file,
                                conflictStatus = ConflictStatus.None,
                                existingSubjects = existing,
                                linkedFacultyToReplace = linkedFacultyToReplace,
                                onboardingEnabled = onboardingEnabled,
                                hasSeenConflictTooltip = hasSeenConflictTooltip,
                                hasSeenPreviewTooltip = hasSeenPreviewTooltip,
                            )
                    },
                    onFailure = { error ->
                        _uiState.value =
                            ImportUiState.Error(
                                context.getString(
                                    R.string.import_error_invalid_format,
                                    error.localizedMessage.orEmpty(),
                                )
                            )
                    },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.value =
                    ImportUiState.Error(
                        context.getString(R.string.import_error_load_schedule, e.localizedMessage.orEmpty())
                    )
            }
        }
    }

    internal suspend fun parseCustomScheduleFile(filePath: String): Result<ScheduleJsonSchema> {
        val jsonString =
            withContext(ioDispatcher) {
                File(filePath).readText()
            }
        return repository.parseJsonString(jsonString)
    }

    internal suspend fun loadExistingActiveSubjects(
        candidateSemesters: List<Int>,
        isSwitchingFaculty: Boolean,
    ): List<SubjectWithSlots> {
        if (isSwitchingFaculty || candidateSemesters.isEmpty()) return emptyList()
        val subjectsBySemester = repository.getAllExistingActiveSubjectsBySemester()
        return candidateSemesters.flatMap { subjectsBySemester[it].orEmpty() }
    }

    internal suspend fun computeRemoteSubjectHashesForSemester(
        semester: Int,
        cachedSlots: List<JsonFlatSlot>,
        activeSubjects: List<SubjectWithSlots>,
    ): Map<String, String> =
        withContext(defaultDispatcher) {
            ScheduleDiffChecker.computeRemoteSubjectHashes(
                existingSubjects = activeSubjects,
                remoteSlots = cachedSlots,
                currentSemester = semester,
            )
        }

    internal suspend fun collectRemoteImportHashes(
        targetSemesters: List<Int>,
        remoteHash: String?,
        includeSubjectHashes: Boolean,
        loadCachedSlotsById: suspend () -> List<JsonFlatSlot>,
        loadCachedSlotsForSemester: suspend (Int) -> List<JsonFlatSlot>,
    ): Pair<Map<Int, String>, Map<Int, Map<String, String>>> {
        if (targetSemesters.isEmpty()) return emptyMap<Int, String>() to emptyMap()

        val scheduleHashesBySemester = LinkedHashMap<Int, String>(targetSemesters.size)
        val subjectHashesBySemester = LinkedHashMap<Int, Map<String, String>>()

        val cachedSlotsById = if (includeSubjectHashes) loadCachedSlotsById() else emptyList()
        var activeBySemester: Map<Int, List<SubjectWithSlots>>? = null

        for (sem in targetSemesters) {
            if (!remoteHash.isNullOrBlank()) {
                scheduleHashesBySemester[sem] = remoteHash
            }
            if (includeSubjectHashes) {
                val cachedSlots = cachedSlotsById.ifEmpty { loadCachedSlotsForSemester(sem) }
                if (cachedSlots.isNotEmpty()) {
                    val activeMap =
                        activeBySemester
                            ?: repository.getAllExistingActiveSubjectsBySemester().also { activeBySemester = it }
                    val subjectHashes =
                        computeRemoteSubjectHashesForSemester(
                            semester = sem,
                            cachedSlots = cachedSlots,
                            activeSubjects = activeMap[sem].orEmpty(),
                        )
                    if (subjectHashes.isNotEmpty()) {
                        subjectHashesBySemester[sem] = subjectHashes
                    }
                }
            }
        }

        return scheduleHashesBySemester to subjectHashesBySemester
    }

    fun selectAndSaveNewFile(context: Context, uri: Uri) {
        viewModelScope.launch {
            _uiState.value = ImportUiState.Parsing
            val result = repository.saveJsonFile(context, uri)
            result.fold(
                onSuccess = { importFile ->
                    loadFile(context, importFile)
                },
                onFailure = { error ->
                    _uiState.value =
                        ImportUiState.Error(
                            context.getString(R.string.import_error_save_file, error.localizedMessage.orEmpty())
                        )
                },
            )
        }
    }

    fun deleteFile(context: Context, file: ImportFile) {
        viewModelScope.launch {
            if (file.sourceType == ImportSourceType.CUSTOM) {
                repository.deleteCustomImportFile(context, file.id)
                loadLibrary(context)
            }
        }
    }

    fun resetToLibrary(context: Context) {
        cancelConflictCalculation()
        loadLibrary(context)
    }

    fun toggleSubjectSelection(subject: JsonSubject, groupName: String) {
        val selectedSubject = SelectedSubject(subject, groupName)
        updateSelection { updatedSelection ->
            if (updatedSelection.contains(selectedSubject)) {
                updatedSelection.remove(selectedSubject)
            } else {
                updatedSelection.add(selectedSubject)
            }
        }
    }

    fun toggleAllSubjects(targetSubjects: Collection<SelectedSubject>) {
        updateSelection { updatedSelection ->
            val allSelected = targetSubjects.isNotEmpty() && targetSubjects.all { updatedSelection.contains(it) }
            if (allSelected) {
                updatedSelection.removeAll(targetSubjects.toSet())
            } else {
                updatedSelection.addAll(targetSubjects)
            }
        }
    }

    private fun updateSelection(mutate: (MutableSet<SelectedSubject>) -> Unit) {
        var selectionToEvaluate: Set<SelectedSubject>? = null
        var existingToEvaluate: List<SubjectWithSlots> = emptyList()

        _uiState.update { currentState ->
            if (currentState is ImportUiState.Selection) {
                val updatedSelection = currentState.selectedSubjects.toMutableSet()
                mutate(updatedSelection)
                val immutableSelection = updatedSelection.toSet()
                selectionToEvaluate = immutableSelection
                existingToEvaluate = currentState.existingSubjects
                currentState.copy(
                    selectedSubjects = immutableSelection,
                    conflictStatus =
                        if (immutableSelection.isEmpty()) {
                            ConflictStatus.None
                        } else {
                            currentState.conflictStatus
                        },
                )
            } else {
                selectionToEvaluate = null
                currentState
            }
        }

        selectionToEvaluate?.let { selected ->
            scheduleConflictCalculation(selected, existingToEvaluate)
        }
    }

    fun toggleSectionSubjects(sectionSubjects: Collection<SelectedSubject>) {
        toggleAllSubjects(sectionSubjects)
    }

    fun deselectAll() {
        cancelConflictCalculation()
        _uiState.update { currentState ->
            if (currentState is ImportUiState.Selection) {
                currentState.copy(
                    selectedSubjects = emptySet(),
                    conflictStatus = ConflictStatus.None,
                )
            } else {
                currentState
            }
        }
    }

    private fun cancelConflictCalculation() {
        conflictCalculationJob?.cancel()
        conflictCalculationJob = null
    }

    private fun scheduleConflictCalculation(
        selected: Set<SelectedSubject>,
        existing: List<SubjectWithSlots>,
    ) {
        cancelConflictCalculation()
        if (selected.isEmpty()) return

        conflictCalculationJob =
            viewModelScope.launch(defaultDispatcher) {
                val job = coroutineContext[Job]
                val computedStatus = calculateConflictStatus(selected, existing) { job?.isActive == false }
                ensureActive()
                _uiState.update { current ->
                    if (
                        current is ImportUiState.Selection &&
                            current.selectedSubjects == selected &&
                            current.existingSubjects == existing
                    ) {
                        current.copy(conflictStatus = computedStatus)
                    } else {
                        current
                    }
                }
            }
    }

    @JvmName("calculateConflictStatus")
    internal fun calculateConflictStatus(
        selected: Set<SelectedSubject>,
        existing: List<SubjectWithSlots>,
    ): ConflictStatus = calculateConflictStatus(selected, existing) { false }

    internal fun calculateConflictStatus(
        selected: Set<SelectedSubject>,
        existing: List<SubjectWithSlots>,
        isCancelled: () -> Boolean,
    ): ConflictStatus {
        if (selected.isEmpty() || isCancelled()) return ConflictStatus.None

        var slotIdCounter = 1L
        val subjectsWithSlots = selected.mapIndexed { index, selectedSubject ->
            val jsonSubject = selectedSubject.subject
            val semester = jsonSubject.semester ?: 1
            val subjectId = (jsonSubject.code + semester).hashCode().toLong()
            val subject =
                Subject(
                    id = subjectId,
                    code = jsonSubject.code,
                    name = jsonSubject.name,
                    color = jsonSubject.color ?: Subject.PRESET_COLORS[index % Subject.PRESET_COLORS.size],
                    isActive = true,
                    semester = semester,
                )
            val slots = with(parser) { jsonSubject.toClassSlots(subjectId) { slotIdCounter++ } }
            SubjectWithSlots(subject, slots)
        }

        val mappedExisting = existing.map { sWithSlots ->
            val activeSlots =
                sWithSlots.visibleSlots().map { slot ->
                    slot.copy(id = slotIdCounter++)
                }
            sWithSlots.copy(slots = activeSlots)
        }

        val allSubjectsWithSlots = subjectsWithSlots + mappedExisting

        val solutions =
            ConflictSolver.findSolutions(
                subjects = allSubjectsWithSlots,
                maxSolutions = 1,
                isCancelled = isCancelled,
            )
        val optimal = solutions.firstOrNull() ?: return ConflictStatus.None

        val theoryOverlaps = mutableListOf<TheoryOverlap>()
        val theorySlots = allSubjectsWithSlots.flatMap { s ->
            s.slots.filter { it.entryType == EntryType.THEORY }.map { s.subject to it }
        }

        for (i in theorySlots.indices) {
            for (j in i + 1 until theorySlots.size) {
                val (subj1, slot1) = theorySlots[i]
                val (subj2, slot2) = theorySlots[j]
                if (
                    slot1.dayOfWeek == slot2.dayOfWeek &&
                        slot1.startTime < slot2.endTime &&
                        slot2.startTime < slot1.endTime
                ) {
                    theoryOverlaps.add(
                        TheoryOverlap(
                            subject1Code = subj1.code,
                            subject1Name = subj1.name,
                            subject2Code = subj2.code,
                            subject2Name = subj2.name,
                            slots = listOf(slot1 to slot2),
                        )
                    )
                }
            }
        }

        val hasTheoryConflict = theoryOverlaps.isNotEmpty()
        val hasLabConflict = optimal.overlapsCount > 0

        return if (!hasTheoryConflict && !hasLabConflict) {
            ConflictStatus.Valid
        } else {
            val theoryOverlappingSlots =
                theoryOverlaps
                    .flatMap { overlap ->
                        overlap.slots.flatMap { pair ->
                            val s1 = allSubjectsWithSlots.find { it.subject.code == overlap.subject1Code }?.subject
                            val s2 = allSubjectsWithSlots.find { it.subject.code == overlap.subject2Code }?.subject
                            listOfNotNull(s1?.let { it to pair.first }, s2?.let { it to pair.second })
                        }
                    }
                    .distinctBy { it.second.id }

            ConflictStatus.Conflict(
                ConflictDetail(
                    selectedSubjects = selected.toList(),
                    theoryOverlaps = theoryOverlaps,
                    hasLabCombinationWithZeroOverlaps = !hasLabConflict,
                    theoryOverlappingSlots = theoryOverlappingSlots,
                    labOverlappingSlots = if (hasLabConflict) optimal.totalSlots else emptyList(),
                    labOverlappingSlotIds = if (hasLabConflict) optimal.overlappingSlotIds else emptySet(),
                )
            )
        }
    }

    private fun isSwitchingFaculty(prevUniId: String, prevFacId: String, file: ImportFile): Boolean {
        if (file.sourceType != ImportSourceType.REMOTE || file.facultyId.isNullOrBlank()) return false
        if (prevFacId.isBlank()) return false
        val newUniId = file.universityId.orEmpty()
        return !prevFacId.equals(file.facultyId, ignoreCase = true) ||
            (prevUniId.isNotBlank() && newUniId.isNotBlank() && !prevUniId.equals(newUniId, ignoreCase = true))
    }

    fun confirmImport() {
        val currentState = _uiState.value
        if (currentState is ImportUiState.Selection) {
            cancelConflictCalculation()
            viewModelScope.launch {
                _uiState.value = ImportUiState.Importing
                try {
                    val importedSubjects = currentState.selectedSubjects.toList()
                    val selectedFile = currentState.selectedFile
                    val targetFacultyId =
                        selectedFile.facultyId?.takeIf {
                            selectedFile.sourceType == ImportSourceType.REMOTE && it.isNotBlank()
                        }
                    val prevUniId =
                        if (targetFacultyId != null) settingsRepository.selectedUniversityIdFlow.first() else ""
                    val prevFacId =
                        if (targetFacultyId != null) settingsRepository.selectedFacultyIdFlow.first() else ""
                    val switchingFaculty = isSwitchingFaculty(prevUniId, prevFacId, selectedFile)

                    if (switchingFaculty) {
                        // Wipe previous faculty subjects/exams and hashes before linking and importing the new faculty
                        // so no hybrid subjects remain and the new faculty's exams hash isn't cleared afterwards.
                        repository.clearAllSubjects()
                    }
                    if (targetFacultyId != null) {
                        settingsRepository.setSelectedFaculty(
                            universityId = selectedFile.universityId.orEmpty(),
                            facultyId = targetFacultyId,
                            universityName = selectedFile.universityName,
                            facultyName = selectedFile.facultyName,
                            fcmTopicPrefix = selectedFile.fcmTopicPrefix,
                            resetScheduleHashes = switchingFaculty,
                        )
                    }

                    repository.importSubjects(
                        selectedSubjects = importedSubjects,
                        sourceFile = selectedFile,
                        context = context,
                    )

                    val maxImportedSemester =
                        (listOfNotNull(currentState.schema.semester) +
                                importedSubjects.mapNotNull { it.subject.semester })
                            .maxOrNull() ?: 1
                    val currentPeriodConfig = settingsRepository.periodConfigFlow.first()
                    val periodConfigToSave =
                        if (
                            selectedFile.sourceType == ImportSourceType.REMOTE &&
                                selectedFile.facultyPeriodConfig != null
                        ) {
                            selectedFile.facultyPeriodConfig.expandToInclude(maxImportedSemester).takeIf {
                                it != currentPeriodConfig
                            }
                        } else if (maxImportedSemester > currentPeriodConfig.count) {
                            currentPeriodConfig.expandToInclude(maxImportedSemester)
                        } else {
                            null
                        }
                    val effectivePeriodConfig = periodConfigToSave ?: currentPeriodConfig

                    val currentSemester = settingsRepository.currentSemesterFlow.first()
                    val effectiveCurrentSemester =
                        if (periodConfigToSave != null) {
                            val normalized = PeriodConfig.normalized(periodConfigToSave.type, periodConfigToSave.count)
                            currentSemester.coerceIn(PeriodConfig.MIN_PERIOD_COUNT, normalized.count)
                        } else {
                            currentSemester
                        }

                    // 1. Check if the schema explicitly defines a semester
                    // 2. Even if schema doesn't define it, if ALL imported subjects are for a different semester,
                    // switch
                    val targetSemester =
                        currentState.schema.semester?.takeIf { it != effectiveCurrentSemester }
                            ?: importedSubjects
                                .map { it.subject.semester ?: 1 }
                                .distinct()
                                .singleOrNull()
                                ?.takeIf { it != effectiveCurrentSemester }

                    val markSemesterAutoChanged =
                        targetSemester != null && !settingsRepository.hasManuallyChangedSemesterFlow.first()
                    val finalCurrentSemester = targetSemester ?: effectiveCurrentSemester

                    val (scheduleHashesBySemester, subjectHashesBySemester) =
                        if (selectedFile.sourceType == ImportSourceType.REMOTE) {
                            val semesterKey = selectedFile.termId ?: selectedFile.id
                            val inferredTermSemester = TermCodeParser.parseTermIndex(semesterKey)

                            val targetSemesters =
                                (listOfNotNull(currentState.schema.semester ?: inferredTermSemester) +
                                        importedSubjects.mapNotNull { it.subject.semester })
                                    .distinct()
                                    .ifEmpty { listOf(finalCurrentSemester) }

                            val remoteHash =
                                selectedFile.remoteHash
                                    ?: context?.let { ctx ->
                                        repository
                                            .getCachedRemoteSchedules(ctx)
                                            .find {
                                                it.id == selectedFile.id ||
                                                    (!selectedFile.termId.isNullOrBlank() &&
                                                        it.id == selectedFile.termId)
                                            }
                                            ?.hash
                                    }

                            collectRemoteImportHashes(
                                targetSemesters = targetSemesters,
                                remoteHash = remoteHash,
                                includeSubjectHashes = context != null,
                                loadCachedSlotsById = {
                                    context?.let { repository.getCachedRemoteSlotsById(it, selectedFile.id) }.orEmpty()
                                },
                                loadCachedSlotsForSemester = { sem ->
                                    if (context != null) {
                                        repository.getCachedRemoteSlotsForSemester(
                                            context = context,
                                            semester = sem,
                                            universityId = selectedFile.universityId,
                                            facultyId = selectedFile.facultyId,
                                            periodType = effectivePeriodConfig.type,
                                        )
                                    } else {
                                        emptyList()
                                    }
                                },
                            )
                        } else {
                            emptyMap<Int, String>() to emptyMap<Int, Map<String, String>>()
                        }

                    settingsRepository.commitImportSettings(
                        periodConfig = periodConfigToSave,
                        currentSemester = targetSemester,
                        wasSemesterAutoChanged = if (markSemesterAutoChanged) true else null,
                        scheduleHashesBySemester = scheduleHashesBySemester,
                        subjectHashesBySemester = subjectHashesBySemester,
                    )

                    if (targetFacultyId != null && context != null) {
                        FcmTopicManager.syncRegistration(context, settingsRepository)
                    }

                    ScheduleWidgetUtils.updateWidget(context)
                    _uiState.value = ImportUiState.Success
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val detail = e.localizedMessage.orEmpty()
                    _uiState.value =
                        ImportUiState.Error(context?.getString(R.string.import_error_failed, detail) ?: detail)
                }
            }
        }
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { currentState ->
            when (currentState) {
                is ImportUiState.Selection -> currentState.copy(searchQuery = query)
                is ImportUiState.Library -> currentState.copy(searchQuery = query)
                else -> currentState
            }
        }
    }

    fun markConflictTooltipSeen() {
        viewModelScope.launch {
            settingsRepository.setHasSeenImportConflictTooltip(true)
        }
    }

    fun markPreviewTooltipSeen() {
        viewModelScope.launch {
            settingsRepository.setHasSeenImportPreviewTooltip(true)
        }
    }
}

@Suppress("LongParameterList")
private fun buildCatalogImportFiles(
    effectiveBaseUrl: String,
    catalog: ScheduleCatalog,
    cacheMetadata: List<CacheMetadata>,
    cachedScheduleIds: Set<String>,
    activeFaculty: RemoteImportFaculty,
    isLegacyFallback: Boolean,
    resolveScheduleUrl: (String, String) -> String,
): List<ImportFile> =
    catalog.universities
        .flatMap { uni ->
            uni.faculties.flatMap { faculty ->
                val isLinked =
                    activeFaculty.facultyId.isNotBlank() &&
                        faculty.id.equals(activeFaculty.facultyId, ignoreCase = true) &&
                        (activeFaculty.universityId.isBlank() ||
                            uni.id.equals(activeFaculty.universityId, ignoreCase = true))
                val inferredFacultyPeriodConfig =
                    PeriodConfig.inferFromCatalog(
                        periodTypeRaw = faculty.periodType,
                        periodCountRaw = faculty.periodCount,
                        termIds = faculty.terms.map { it.id },
                    )

                faculty.terms.map { term ->
                    val scopedId = "${uni.id}_${faculty.id}_${term.id}"
                    val fullPath = resolveScheduleUrl(effectiveBaseUrl, term.path)
                    val cachedEntry =
                        cacheMetadata.find { it.id == scopedId }
                            ?: cacheMetadata.find {
                                it.id == term.id &&
                                    (it.facultyId.isNullOrBlank() || it.facultyId.equals(faculty.id, ignoreCase = true))
                            }
                    val cacheId = cachedEntry?.id ?: scopedId
                    val cacheExists = cacheId in cachedScheduleIds
                    val isCached = cachedEntry != null && cachedEntry.hash == term.hash && cacheExists
                    val isUpdateAvailable =
                        cachedEntry != null && term.hash != null && cachedEntry.hash != term.hash && cacheExists

                    ImportFile(
                        id = scopedId,
                        title = term.name,
                        fileUri = null,
                        sourceType = ImportSourceType.REMOTE,
                        remotePath = fullPath,
                        description = term.description,
                        isCached = isCached,
                        isUpdateAvailable = isUpdateAvailable,
                        updatedTime = term.updatedTime,
                        remoteHash = term.hash ?: cachedEntry?.hash,
                        universityId = uni.id,
                        universityName = uni.name,
                        facultyId = faculty.id,
                        facultyName = faculty.name,
                        fcmTopicPrefix = faculty.fcmTopicPrefix,
                        termId = term.id,
                        isLinkedFaculty = isLinked,
                        facultyPeriodConfig = inferredFacultyPeriodConfig,
                        examsEntry = faculty.exams,
                        effectiveBaseUrl = effectiveBaseUrl,
                        isOfflineFallback = false,
                        isLegacyFallback = isLegacyFallback,
                    )
                }
            }
        }
        .sortedByDescending { it.isLinkedFaculty }

private fun buildOfflineCacheImportFiles(
    cacheMetadata: List<CacheMetadata>,
    cachedScheduleIds: Set<String>,
    activeUniId: String,
    activeFacId: String,
): List<ImportFile> =
    cacheMetadata
        .filter { entry ->
            entry.id in cachedScheduleIds || (!entry.termId.isNullOrBlank() && entry.termId in cachedScheduleIds)
        }
        .map { entry ->
            val isLinked =
                activeFacId.isNotBlank() &&
                    entry.facultyId.equals(activeFacId, ignoreCase = true) &&
                    (activeUniId.isBlank() ||
                        entry.universityId.isNullOrBlank() ||
                        entry.universityId.equals(activeUniId, ignoreCase = true))

            ImportFile(
                id = entry.id,
                title = entry.title,
                fileUri = null,
                sourceType = ImportSourceType.REMOTE,
                remotePath = entry.remotePath,
                description = entry.description,
                isCached = true,
                updatedTime = entry.updatedTime,
                remoteHash = entry.hash,
                universityId = entry.universityId,
                universityName = entry.universityName,
                facultyId = entry.facultyId,
                facultyName = entry.facultyName,
                fcmTopicPrefix = entry.fcmTopicPrefix,
                termId = entry.termId,
                isLinkedFaculty = isLinked,
                examsEntry = null,
                effectiveBaseUrl = null,
                isOfflineFallback = true,
            )
        }
        .sortedByDescending { it.isLinkedFaculty }

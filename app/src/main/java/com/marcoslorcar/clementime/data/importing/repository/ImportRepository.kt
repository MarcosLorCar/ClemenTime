package com.marcoslorcar.clementime.data.importing.repository

import android.content.Context
import android.net.Uri
import com.marcoslorcar.clementime.data.ClassSlot
import com.marcoslorcar.clementime.data.EntryType
import com.marcoslorcar.clementime.data.PeriodType
import com.marcoslorcar.clementime.data.ScheduleDao
import com.marcoslorcar.clementime.data.SettingsRepository
import com.marcoslorcar.clementime.data.Subject
import com.marcoslorcar.clementime.data.SubjectWithSlots
import com.marcoslorcar.clementime.data.TermCodeParser
import com.marcoslorcar.clementime.data.api.GitHubScheduleApiService
import com.marcoslorcar.clementime.data.importing.model.ExamsCatalogEntry
import com.marcoslorcar.clementime.data.importing.model.ImportFile
import com.marcoslorcar.clementime.data.importing.model.JsonFlatSlot
import com.marcoslorcar.clementime.data.importing.model.RemoteImportFaculty
import com.marcoslorcar.clementime.data.importing.model.RemoteScheduleSummary
import com.marcoslorcar.clementime.data.importing.model.ScheduleCatalog
import com.marcoslorcar.clementime.data.importing.model.ScheduleJsonSchema
import com.marcoslorcar.clementime.data.importing.model.SelectedSubject
import com.marcoslorcar.clementime.data.importing.parser.JsonScheduleParser
import com.marcoslorcar.clementime.data.importing.parser.isLab
import com.marcoslorcar.clementime.data.importing.parser.normalizeGroup
import com.marcoslorcar.clementime.data.importing.parser.parseDayOfWeek
import com.marcoslorcar.clementime.data.importing.parser.parseRemoteTime
import com.marcoslorcar.clementime.ui.model.fitScheduleHoursToBounds
import com.marcoslorcar.clementime.utils.ScheduleDiffChecker
import com.marcoslorcar.clementime.utils.SlotDiff
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

class ImportRepository
internal constructor(
    private val dao: ScheduleDao,
    private val parser: JsonScheduleParser = JsonScheduleParser(),
    apiService: GitHubScheduleApiService? = null,
    json: Json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        encodeDefaults = true
    },
    private val settingsRepository: SettingsRepository? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val cacheDirOverride: File? = null,
) {
    @Inject
    constructor(
        dao: ScheduleDao,
        parser: JsonScheduleParser,
        apiService: GitHubScheduleApiService?,
        json: Json,
        settingsRepository: SettingsRepository?,
    ) : this(
        dao = dao,
        parser = parser,
        apiService = apiService,
        json = json,
        settingsRepository = settingsRepository,
        ioDispatcher = Dispatchers.IO,
        defaultDispatcher = Dispatchers.Default,
    )

    internal val remoteCache = RemoteScheduleCache(json, ioDispatcher)
    internal val remoteFetcher = RemoteScheduleFetcher(apiService, parser, json, remoteCache, ioDispatcher)

    suspend fun parseJsonString(jsonContent: String): Result<ScheduleJsonSchema> =
        withContext(defaultDispatcher) {
            parser.parseJson(jsonContent)
        }

    suspend fun listAvailableImportFiles(context: Context): List<ImportFile> =
        withContext(ioDispatcher) {
            val list = mutableListOf<ImportFile>()

            // Check local imports directory
            val dir = File(context.filesDir, "imports")
            if (dir.exists()) {
                dir.listFiles { _, name -> name.endsWith(".json") }
                    ?.forEach { file ->
                        try {
                            val jsonString = file.readText()
                            val schema = parser.parseJson(jsonString).getOrNull()
                            val title = schema?.title ?: file.name
                            list.add(ImportFile(id = file.name, title = title, fileUri = file.absolutePath))
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            // Skip invalid files
                        }
                    }
            }

            list
        }

    suspend fun saveJsonFile(context: Context, uri: Uri): Result<ImportFile> =
        withContext(ioDispatcher) {
            try {
                val jsonString =
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        stream.bufferedReader().readText()
                    } ?: throw IOException("Could not open file stream")

                val schema = parser.parseJson(jsonString).getOrThrow()
                val title = schema.title ?: "Custom Import"
                val fileHash = jsonString.sha256()

                val filename = "import_$fileHash.json"
                val dir = File(context.filesDir, "imports")
                if (!dir.exists()) dir.mkdirs()

                val destFile = File(dir, filename)
                destFile.writeText(jsonString)

                Result.success(ImportFile(id = filename, title = title, fileUri = destFile.absolutePath))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun deleteCustomImportFile(context: Context, filename: String): Boolean =
        withContext(ioDispatcher) {
            val file = File(File(context.filesDir, "imports"), filename)
            if (file.exists() && !filename.contains("/") && !filename.contains("..")) {
                file.delete()
            } else {
                false
            }
        }

    suspend fun importSubjects(
        selectedSubjects: List<SelectedSubject>,
        sourceFile: ImportFile? = null,
        context: Context? = null,
    ) {
        importTimetableSubjects(selectedSubjects)
        val faculty = selectedSubjects.map { it.subject.remoteFaculty }.distinct().singleOrNull() ?: return
        importFacultyExams(faculty, sourceFile, context)
    }

    private suspend fun importFacultyExams(
        faculty: RemoteImportFaculty,
        sourceFile: ImportFile?,
        context: Context?,
    ) {
        val settings = settingsRepository ?: return
        val previousFaculty = settings.getLinkedExamFaculty()
        val previousHash = settings.getLastKnownExamsHash()
        val cacheDir = cacheDirOverride ?: context?.let { remoteCache.getCacheDir(it) }

        val resolvedExams =
            when (val decision = resolveExamCatalogDecision(settings, faculty, sourceFile)) {
                ExamCatalogDecision.NoExamFeed -> return
                ExamCatalogDecision.Unavailable -> null
                ExamCatalogDecision.OfflineCachedImport ->
                    cacheDir?.let {
                        remoteCache.readVerifiedFacultyExamsInDir(
                            cacheDir = it,
                            universityId = faculty.universityId,
                            facultyId = faculty.facultyId,
                        )
                    }
                is ExamCatalogDecision.Available ->
                    loadOrDownloadFacultyExams(
                        cacheDir = cacheDir,
                        faculty = faculty,
                        baseUrl = decision.baseUrl,
                        entry = decision.entry,
                    )
            }

        settings.examSyncMutex.withLock {
            val currentFaculty = settings.getLinkedExamFaculty()
            if (
                !previousFaculty.matches(currentFaculty) ||
                    (faculty.matches(currentFaculty) && previousHash != settings.getLastKnownExamsHash())
            ) {
                return@withLock
            }
            val importedHash =
                try {
                    // Reconcile all stored subjects before advancing the faculty-wide hash.
                    if (resolvedExams != null) {
                        dao.reconcileRemoteExams(resolvedExams.exams, LocalDate.now())
                        resolvedExams.hash
                    } else {
                        null
                    }
                } catch (_: DateTimeParseException) {
                    // An invalid exam date or time rolls back only the exam transaction.
                    null
                }
            settings.recordExamImport(faculty, importedHash)
        }
    }

    internal suspend fun syncRemoteExams(
        settings: SettingsRepository,
        faculty: RemoteImportFaculty,
        baseUrl: String,
        entry: ExamsCatalogEntry,
        previousHash: String,
        apiServiceOverride: GitHubScheduleApiService?,
        today: LocalDate = LocalDate.now(),
        context: Context? = null,
    ): Result<List<String>> {
        if (previousHash.equals(entry.hash, ignoreCase = true) && !settings.examsImportNeedsSyncFlow.first()) {
            return Result.success(emptyList())
        }
        val cacheDir = cacheDirOverride ?: context?.let { remoteCache.getCacheDir(it) }
        val cached = cacheDir?.let {
            remoteCache.readVerifiedFacultyExamsInDir(
                cacheDir = it,
                universityId = faculty.universityId,
                facultyId = faculty.facultyId,
                expectedHash = entry.hash,
            )
        }
        val exams =
            if (cached != null) {
                cached.exams
            } else {
                val download =
                    remoteFetcher.downloadExamsVerifiedPayload(baseUrl, entry, apiServiceOverride).getOrElse {
                        return Result.failure(it)
                    }
                if (cacheDir != null) {
                    remoteCache.cacheFacultyExamsInDir(
                        cacheDir = cacheDir,
                        universityId = faculty.universityId,
                        facultyId = faculty.facultyId,
                        rawBytes = download.rawBytes,
                        expectedHash = entry.hash,
                    )
                }
                download.exams
            }
        return settings.examSyncMutex.withLock {
            if (
                !settings.getLinkedExamFaculty().matches(faculty) ||
                    settings.getLastKnownExamsHash() != previousHash ||
                    settings.hasPendingExamImportForAnotherFaculty(faculty)
            ) {
                return@withLock Result.success(emptyList())
            }
            val changes =
                try {
                    dao.reconcileRemoteExams(exams, today)
                } catch (e: DateTimeParseException) {
                    return@withLock Result.failure(e)
                }
            settings.setLastKnownExamsHash(entry.hash)
            Result.success(if (previousHash.isBlank()) emptyList() else changes)
        }
    }

    private suspend fun importTimetableSubjects(selectedSubjects: List<SelectedSubject>) {
        val existingSubjects = dao.getAllSubjectsWithSlots().first()
        val usedColors = existingSubjects.map { it.subject.color }.toMutableSet()

        val availableColors = Subject.PRESET_COLORS.filter { it !in usedColors }.toMutableList()
        availableColors.shuffle()

        val pendingUpserts = selectedSubjects.map { selected ->
            val jsonSubject = selected.subject

            // Find existing subject with same code (or name) AND semester to replace it
            val targetSemester = jsonSubject.semester ?: 1
            val existing =
                existingSubjects
                    .find {
                        it.subject.semester == targetSemester &&
                            ((it.subject.code.isNotBlank() &&
                                it.subject.code.equals(jsonSubject.code, ignoreCase = true)) ||
                                (it.subject.code.isBlank() &&
                                    it.subject.name.equals(jsonSubject.name, ignoreCase = true)))
                    }
                    ?.subject

            // Auto-select lab group if only one variant exists
            val labGroups = jsonSubject.labVariants.keys
            val autoSelectedLabGroup = if (labGroups.size == 1) labGroups.first() else existing?.selectedLabGroup

            val chosenColor =
                existing?.color
                    ?: when {
                        jsonSubject.color != null -> jsonSubject.color
                        availableColors.isNotEmpty() -> availableColors.removeAt(0)
                        else -> Subject.PRESET_COLORS.random()
                    }
            if (existing == null) {
                usedColors.add(chosenColor)
            }

            // upsertSubjectWithSlots runs an @Update over every column, so any field left at
            // its default here silently overwrites what the user had. Carry the
            // user-authored ones across; only schedule data comes from the import.
            val subject =
                Subject(
                    id = existing?.id ?: 0L,
                    code = jsonSubject.code,
                    name = jsonSubject.name,
                    color = chosenColor,
                    courseGroup = selected.courseGroup,
                    isActive = true,
                    defaultDurationMinutes = existing?.defaultDurationMinutes ?: 90,
                    notes = existing?.notes.orEmpty(),
                    attachedFiles = existing?.attachedFiles.orEmpty(),
                    selectedLabGroup = autoSelectedLabGroup,
                    semester = jsonSubject.semester ?: 1,
                    isDummy = jsonSubject.isDummy,
                )

            val slots = with(parser) { jsonSubject.toClassSlots() }

            subject to slots
        }
        if (pendingUpserts.isNotEmpty()) {
            dao.upsertSubjectsWithSlots(pendingUpserts)
        }
        settingsRepository?.fitScheduleHoursToBounds(dao.getActiveVisibleSlotTimeBounds())
    }

    /** Returns how many subjects were actually updated. */
    suspend fun applySlotDiffs(
        diffs: List<SlotDiff>,
        remoteSlots: List<JsonFlatSlot> = emptyList(),
        semester: Int,
        selectedSubjectKeys: Set<String>? = null,
        facultyId: String? = null,
        universityId: String = SettingsRepository.LEGACY_FALLBACK_UNIVERSITY_ID,
        context: Context? = null,
        rawBaseUrl: String = SettingsRepository.DEFAULT_GITHUB_REPO_BASE_URL,
        periodType: PeriodType = PeriodType.SEMESTERS,
    ): Int =
        withContext(ioDispatcher) {
            val diffsToApply =
                if (selectedSubjectKeys != null) {
                    diffs.filter { diff ->
                        val groupKey = diff.subjectKey.ifBlank { diff.subjectCode.ifBlank { diff.subjectName } }
                        groupKey in selectedSubjectKeys || diff.subjectCode in selectedSubjectKeys
                    }
                } else {
                    diffs
                }
            if (diffsToApply.isEmpty()) return@withContext 0

            val effectiveFacultyId = facultyId ?: SettingsRepository.LEGACY_FALLBACK_FACULTY_ID
            var slotsToUse = remoteSlots
            var downloadedSchedule: RemoteScheduleFetcher.FlatScheduleDownload? = null

            if (slotsToUse.isEmpty()) {
                val (effectiveBaseUrl, summaries) =
                    fetchRemoteSchedules(
                            rawBaseUrl = rawBaseUrl,
                            facultyId = effectiveFacultyId,
                            cacheBust = false,
                            universityId = universityId,
                        )
                        .getOrNull() ?: Pair(rawBaseUrl, emptyList())
                val summary = summaries.find { TermCodeParser.matchesSummary(it, semester) }

                if (summary != null) {
                    val download = remoteFetcher.downloadFlatScheduleVerified(effectiveBaseUrl, summary).getOrNull()
                    if (download != null) {
                        slotsToUse = download.slots
                        downloadedSchedule = download
                    }
                }

                if (slotsToUse.isEmpty() && context != null) {
                    slotsToUse =
                        getCachedRemoteSlotsForSemester(
                            context = context,
                            semester = semester,
                            universityId = universityId,
                            facultyId = effectiveFacultyId,
                            periodType = periodType,
                        )
                }
            }

            if (slotsToUse.isEmpty()) return@withContext 0

            var appliedCount = 0
            val pendingUpserts = mutableListOf<Pair<Subject, List<ClassSlot>>>()
            val deactivatedSubjectIds = mutableListOf<Long>()
            val diffsBySubject = diffsToApply.groupBy { diff ->
                diff.subjectKey.ifBlank { diff.subjectCode.ifBlank { diff.subjectName }.trim() }
            }
            val existingSubjects = dao.getAllSubjectsWithSlotsBySemester(semester).first()
            val subjectIndex = SubjectLookupIndex.from(existingSubjects)
            val remoteSlotIndex = RemoteSlotIndex.from(slotsToUse, semester)

            for ((_, subjectDiffs) in diffsBySubject) {
                val representative = subjectDiffs.first()
                val existingSws =
                    subjectIndex.findMatch(
                        subjectKey = representative.subjectKey,
                        code = representative.subjectCode,
                        name = representative.subjectName,
                    ) ?: continue

                val subject = existingSws.subject
                val previouslyIgnored = existingSws.slots.filter { it.isIgnored }
                val subjectCourseGroupBlank = subject.courseGroup.isNullOrBlank()
                val subjectGroup = if (subjectCourseGroupBlank) "" else normalizeGroup(subject.courseGroup)

                val matchedJsonSlots =
                    remoteSlotIndex
                        .candidatesFor(
                            codeKey = subject.code.trim().lowercase(Locale.ROOT),
                            nameKey = subject.name.trim().lowercase(Locale.ROOT),
                        )
                        .filter { entry ->
                            subjectCourseGroupBlank ||
                                entry.slot.grupo.isBlank() ||
                                subjectGroup == entry.normalizedGroup()
                        }

                val newClassSlots = matchedJsonSlots.map { entry ->
                    val rSlot = entry.slot
                    val entryType = if (rSlot.isLab()) EntryType.LAB else EntryType.THEORY
                    val dayOfWeek = parseDayOfWeek(rSlot.dia)
                    val startTime = parseRemoteTime(rSlot.horaInicio)
                    val endTime = parseRemoteTime(rSlot.horaFin)
                    val wasIgnored = previouslyIgnored.any { old ->
                        old.dayOfWeek == dayOfWeek &&
                            old.startTime == startTime &&
                            old.endTime == endTime &&
                            old.entryType == entryType
                    }

                    ClassSlot(
                        subjectId = subject.id,
                        dayOfWeek = dayOfWeek,
                        startTime = startTime,
                        endTime = endTime,
                        classroom = rSlot.aula.trim().ifEmpty { null },
                        labGroupName = rSlot.grupoPracticas.trim().ifEmpty { null },
                        entryType = entryType,
                        professor = rSlot.profesor.trim().ifEmpty { null },
                        isIgnored = wasIgnored,
                    )
                }

                // upsertSubjectWithSlots deletes every existing slot before inserting. If matching
                // produced nothing, never wipe slots. When the diff explicitly flagged the subject as
                // missing from a non-empty remote semester (e.g., syllabus rollover), archive it by
                // deactivating so notes and attached files stay intact and sync advances cleanly.
                if (newClassSlots.isEmpty()) {
                    val isMarkedMissingUpstream = subjectDiffs.all { it.isSubjectMissingUpstream }
                    if (isMarkedMissingUpstream && remoteSlotIndex.hasSemesterSlots) {
                        deactivatedSubjectIds.add(subject.id)
                        appliedCount++
                    }
                    continue
                }

                pendingUpserts.add(subject to newClassSlots)
                appliedCount++
            }
            if (pendingUpserts.isNotEmpty() || deactivatedSubjectIds.isNotEmpty()) {
                dao.applySubjectSlotUpdates(
                    upserts = pendingUpserts,
                    deactivatedSubjectIds = deactivatedSubjectIds,
                )
            }
            if (appliedCount > 0) {
                settingsRepository?.fitScheduleHoursToBounds(dao.getActiveVisibleSlotTimeBounds())
            }

            if (appliedCount > 0 && context != null && downloadedSchedule != null) {
                cacheDownloadedSchedule(
                    context = context,
                    download = downloadedSchedule,
                    semester = semester,
                    periodType = periodType,
                    universityId = universityId,
                    facultyId = effectiveFacultyId,
                )
            }

            appliedCount
        }

    suspend fun getExistingActiveSubjects(semester: Int): List<SubjectWithSlots> =
        withContext(ioDispatcher) {
            dao.getActiveSubjectsWithSlotsBySemester(semester).first()
        }

    suspend fun getAllExistingActiveSubjectsBySemester(): Map<Int, List<SubjectWithSlots>> =
        withContext(ioDispatcher) {
            dao.getAllActiveSubjectsWithSlots().groupBy { it.subject.semester }
        }

    suspend fun hasAnyStoredSubjects(): Boolean =
        withContext(ioDispatcher) {
            dao.hasAnySubjects()
        }

    suspend fun clearAllSubjects() {
        dao.deleteAllSubjects()
    }

    fun normalizeGitHubUrl(url: String): String = remoteFetcher.normalizeGitHubUrl(url)

    fun resolveScheduleUrl(baseUrl: String, relativePath: String): String =
        remoteFetcher.resolveScheduleUrl(baseUrl, relativePath)

    internal suspend fun downloadFlatScheduleVerified(
        baseUrl: String,
        summary: RemoteScheduleSummary,
        apiServiceOverride: GitHubScheduleApiService? = null,
    ): Result<RemoteScheduleFetcher.FlatScheduleDownload> =
        remoteFetcher.downloadFlatScheduleVerified(baseUrl, summary, apiServiceOverride)

    suspend fun fetchRemoteSchedules(
        rawBaseUrl: String = SettingsRepository.DEFAULT_GITHUB_REPO_BASE_URL,
        facultyId: String? = null,
        cacheBust: Boolean = false,
        universityId: String? = null,
    ): Result<Pair<String, List<RemoteScheduleSummary>>> =
        fetchFacultySchedules(rawBaseUrl, facultyId, cacheBust, universityId).map { it.baseUrl to it.terms }

    internal suspend fun fetchFacultySchedules(
        rawBaseUrl: String,
        facultyId: String?,
        cacheBust: Boolean = false,
        universityId: String?,
    ): Result<RemoteScheduleFetcher.FacultySchedules> =
        remoteFetcher.fetchFacultySchedules(rawBaseUrl, facultyId, cacheBust, universityId)

    suspend fun fetchRemoteCatalog(
        rawBaseUrl: String = SettingsRepository.DEFAULT_GITHUB_REPO_BASE_URL,
        cacheBust: Boolean = false,
    ): Result<Pair<String, ScheduleCatalog>> = remoteFetcher.fetchRemoteCatalog(rawBaseUrl, cacheBust)

    suspend fun fetchRemoteScheduleSchema(context: Context, file: ImportFile): Result<ScheduleJsonSchema> =
        remoteFetcher.fetchRemoteScheduleSchema(context, file).map { it.withRemoteFaculty(file) }

    internal suspend fun fetchRemoteScheduleSchemaInDir(
        cacheDir: File,
        file: ImportFile,
    ): Result<ScheduleJsonSchema> =
        remoteFetcher.fetchRemoteScheduleSchemaInDir(cacheDir, file).map { it.withRemoteFaculty(file) }

    suspend fun getCachedRemoteSchedules(context: Context): List<CacheMetadata> = remoteCache.readCacheMetadata(context)

    suspend fun hasCachedRemoteSchedule(context: Context, fileId: String): Boolean =
        remoteCache.hasCachedSchedule(context, fileId)

    suspend fun getCachedRemoteScheduleIds(context: Context): Set<String> = remoteCache.getCachedScheduleIds(context)

    suspend fun getCachedRemoteSlotsById(context: Context, fileId: String): List<JsonFlatSlot> =
        remoteCache.getCachedRemoteSlotsById(context, fileId)

    suspend fun getCachedRemoteSlotsForSemester(
        context: Context?,
        semester: Int,
        universityId: String? = null,
        facultyId: String? = null,
        periodType: PeriodType = PeriodType.SEMESTERS,
    ): List<JsonFlatSlot> =
        remoteCache.getCachedRemoteSlotsForSemester(
            context,
            semester,
            universityId,
            facultyId,
            periodType,
        )

    suspend fun clearRemoteCache(context: Context) = remoteCache.clearRemoteCache(context)

    internal suspend fun cacheDownloadedSchedule(
        context: Context,
        download: RemoteScheduleFetcher.FlatScheduleDownload,
        semester: Int,
        periodType: PeriodType = PeriodType.SEMESTERS,
        universityId: String? = null,
        facultyId: String? = null,
    ) =
        remoteCache.cacheDownloadedSchedule(
            context = context,
            download = download,
            semester = semester,
            periodType = periodType,
            universityId = universityId,
            facultyId = facultyId,
        )

    suspend fun cacheRemoteSlots(
        context: Context,
        fileId: String,
        title: String,
        description: String? = null,
        remotePath: String,
        rawJson: String,
        updatedTime: String? = null,
        universityId: String? = null,
        universityName: String? = null,
        facultyId: String? = null,
        facultyName: String? = null,
        fcmTopicPrefix: String? = null,
        termId: String? = null,
    ) =
        remoteCache.cacheRemoteSlots(
            context = context,
            fileId = fileId,
            title = title,
            description = description,
            remotePath = remotePath,
            rawJson = rawJson,
            updatedTime = updatedTime,
            universityId = universityId,
            universityName = universityName,
            facultyId = facultyId,
            facultyName = facultyName,
            fcmTopicPrefix = fcmTopicPrefix,
            termId = termId,
        )
}

internal fun ByteArray.sha256(): String {
    val md = MessageDigest.getInstance("SHA-256")
    val digest = md.digest(this)
    return digest.joinToString("") { "%02x".format(Locale.ROOT, it) }
}

internal fun String.sha256(): String = this.toByteArray(Charsets.UTF_8).sha256()

private sealed interface ExamCatalogDecision {
    data object NoExamFeed : ExamCatalogDecision

    data object OfflineCachedImport : ExamCatalogDecision

    data object Unavailable : ExamCatalogDecision

    data class Available(val baseUrl: String, val entry: ExamsCatalogEntry) : ExamCatalogDecision
}

private suspend fun ImportRepository.resolveExamCatalogDecision(
    settings: SettingsRepository,
    faculty: RemoteImportFaculty,
    sourceFile: ImportFile?,
): ExamCatalogDecision {
    val matchingFile = sourceFile?.takeIf { file ->
        file.facultyId.isNullOrBlank() ||
            RemoteImportFaculty(file.universityId.orEmpty(), file.facultyId).matches(faculty)
    }
    if (matchingFile != null) {
        if (matchingFile.isOfflineFallback) {
            return ExamCatalogDecision.OfflineCachedImport
        }
        val baseUrl = matchingFile.effectiveBaseUrl?.takeIf { it.isNotBlank() }
        if (baseUrl != null) {
            return matchingFile.examsEntry?.let { ExamCatalogDecision.Available(baseUrl, it) }
                ?: ExamCatalogDecision.NoExamFeed
        }
    }
    val fetched =
        fetchFacultySchedules(
                rawBaseUrl = settings.githubRepoBaseUrlFlow.first(),
                facultyId = faculty.facultyId,
                universityId = faculty.universityId,
            )
            .getOrNull()
    return when {
        fetched == null || fetched.isLegacyFallback -> ExamCatalogDecision.Unavailable
        fetched.exams == null -> ExamCatalogDecision.NoExamFeed
        else -> ExamCatalogDecision.Available(fetched.baseUrl, fetched.exams)
    }
}

private suspend fun ImportRepository.loadOrDownloadFacultyExams(
    cacheDir: File?,
    faculty: RemoteImportFaculty,
    baseUrl: String,
    entry: ExamsCatalogEntry,
): RemoteScheduleCache.CachedFacultyExams? {
    val cached = cacheDir?.let {
        remoteCache.readVerifiedFacultyExamsInDir(
            cacheDir = it,
            universityId = faculty.universityId,
            facultyId = faculty.facultyId,
            expectedHash = entry.hash,
        )
    }
    if (cached != null) return cached

    val downloaded = remoteFetcher.downloadExamsVerifiedPayload(baseUrl, entry).getOrNull() ?: return null
    if (cacheDir != null) {
        remoteCache.cacheFacultyExamsInDir(
            cacheDir = cacheDir,
            universityId = faculty.universityId,
            facultyId = faculty.facultyId,
            rawBytes = downloaded.rawBytes,
            expectedHash = entry.hash,
        )
    }
    return RemoteScheduleCache.CachedFacultyExams(hash = entry.hash, exams = downloaded.exams)
}

private class IndexedSubject(
    val priorityIndex: Int,
    val subjectWithSlots: SubjectWithSlots,
)

private class SubjectLookupIndex(
    private val byKey: Map<String, SubjectWithSlots>,
    private val byCode: Map<String, IndexedSubject>,
    private val byName: Map<String, IndexedSubject>,
) {
    fun findMatch(subjectKey: String, code: String, name: String): SubjectWithSlots? {
        if (subjectKey.isNotBlank()) {
            byKey[subjectKey]?.let {
                return it
            }
        }
        val codeMatch = code.trim().takeIf { it.isNotEmpty() }?.let { byCode[it.lowercase(Locale.ROOT)] }
        val nameMatch = name.trim().takeIf { it.isNotEmpty() }?.let { byName[it.lowercase(Locale.ROOT)] }
        return when {
            codeMatch == null -> nameMatch?.subjectWithSlots
            nameMatch == null -> codeMatch.subjectWithSlots
            codeMatch.priorityIndex <= nameMatch.priorityIndex -> codeMatch.subjectWithSlots
            else -> nameMatch.subjectWithSlots
        }
    }

    companion object {
        fun from(existingSubjects: List<SubjectWithSlots>): SubjectLookupIndex {
            val prioritizedSubjects = existingSubjects.sortedByDescending { it.subject.isActive }
            val byKey = HashMap<String, SubjectWithSlots>(prioritizedSubjects.size)
            val byCode = HashMap<String, IndexedSubject>(prioritizedSubjects.size)
            val byName = HashMap<String, IndexedSubject>(prioritizedSubjects.size)

            prioritizedSubjects.forEachIndexed { index, sws ->
                val subject = sws.subject
                val key = ScheduleDiffChecker.subjectKey(subject.code, subject.name, subject.courseGroup)
                byKey.putIfAbsent(key, sws)

                val indexed = IndexedSubject(priorityIndex = index, subjectWithSlots = sws)
                val codeKey = subject.code.trim().lowercase(Locale.ROOT)
                if (codeKey.isNotEmpty()) {
                    byCode.putIfAbsent(codeKey, indexed)
                }
                val nameKey = subject.name.trim().lowercase(Locale.ROOT)
                if (nameKey.isNotEmpty()) {
                    byName.putIfAbsent(nameKey, indexed)
                }
            }

            return SubjectLookupIndex(byKey = byKey, byCode = byCode, byName = byName)
        }
    }
}

private class IndexedRemoteSlot(
    val originalIndex: Int,
    val slot: JsonFlatSlot,
) {
    private var cachedNormalizedGroup: String? = null

    fun normalizedGroup(): String =
        cachedNormalizedGroup ?: normalizeGroup(slot.grupo).also { cachedNormalizedGroup = it }
}

private class RemoteSlotIndex(
    private val byCode: Map<String, List<IndexedRemoteSlot>>,
    private val byAsignatura: Map<String, List<IndexedRemoteSlot>>,
    val hasSemesterSlots: Boolean,
) {
    fun candidatesFor(codeKey: String, nameKey: String): List<IndexedRemoteSlot> {
        val codeMatches = if (codeKey.isNotEmpty()) byCode[codeKey] else null
        val asignaturaByCodeMatches = if (codeKey.isNotEmpty()) byAsignatura[codeKey] else null
        val asignaturaByNameMatches =
            if (nameKey.isNotEmpty() && nameKey != codeKey) {
                byAsignatura[nameKey]
            } else {
                null
            }

        val nonEmptyCount =
            (if (codeMatches != null) 1 else 0) +
                (if (asignaturaByCodeMatches != null) 1 else 0) +
                (if (asignaturaByNameMatches != null) 1 else 0)

        if (nonEmptyCount <= 1) {
            return codeMatches ?: asignaturaByCodeMatches ?: asignaturaByNameMatches.orEmpty()
        }

        val totalSize =
            (codeMatches?.size ?: 0) + (asignaturaByCodeMatches?.size ?: 0) + (asignaturaByNameMatches?.size ?: 0)
        val seenIndices = HashSet<Int>(totalSize)
        val merged = ArrayList<IndexedRemoteSlot>(totalSize)

        fun addBucket(bucket: List<IndexedRemoteSlot>?) {
            if (bucket == null) return
            for (entry in bucket) {
                if (seenIndices.add(entry.originalIndex)) {
                    merged.add(entry)
                }
            }
        }

        addBucket(codeMatches)
        addBucket(asignaturaByCodeMatches)
        addBucket(asignaturaByNameMatches)
        merged.sortBy { it.originalIndex }
        return merged
    }

    companion object {
        fun from(slots: List<JsonFlatSlot>, semester: Int): RemoteSlotIndex {
            val byCode = HashMap<String, MutableList<IndexedRemoteSlot>>()
            val byAsignatura = HashMap<String, MutableList<IndexedRemoteSlot>>()
            var semesterIndex = 0

            for (slot in slots) {
                if (!TermCodeParser.matchesSemester(slot.cuatrimestre, semester)) continue
                val entry = IndexedRemoteSlot(originalIndex = semesterIndex++, slot = slot)
                val codeKey = slot.codigo?.trim()?.lowercase(Locale.ROOT).orEmpty()
                val asignaturaKey = slot.asignatura.trim().lowercase(Locale.ROOT)
                if (codeKey.isNotEmpty()) {
                    byCode.getOrPut(codeKey) { mutableListOf() }.add(entry)
                }
                if (asignaturaKey.isNotEmpty()) {
                    byAsignatura.getOrPut(asignaturaKey) { mutableListOf() }.add(entry)
                }
            }

            return RemoteSlotIndex(
                byCode = byCode,
                byAsignatura = byAsignatura,
                hasSemesterSlots = semesterIndex > 0,
            )
        }
    }
}

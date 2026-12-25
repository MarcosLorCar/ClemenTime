package com.marcoslorcar.clementime.worker

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.graphics.toColorInt
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.marcoslorcar.clementime.MainActivity
import com.marcoslorcar.clementime.R
import com.marcoslorcar.clementime.data.SettingsRepository
import com.marcoslorcar.clementime.data.SubjectWithSlots
import com.marcoslorcar.clementime.data.SyncMode
import com.marcoslorcar.clementime.data.TermCodeParser
import com.marcoslorcar.clementime.data.api.GitHubScheduleApiService
import com.marcoslorcar.clementime.data.importing.model.JsonFlatSlot
import com.marcoslorcar.clementime.data.importing.model.RemoteScheduleSummary
import com.marcoslorcar.clementime.data.importing.repository.ImportRepository
import com.marcoslorcar.clementime.data.importing.repository.RemoteScheduleFetcher
import com.marcoslorcar.clementime.data.importing.repository.ScheduleHashMismatchException
import com.marcoslorcar.clementime.utils.ScheduleDiffChecker
import com.marcoslorcar.clementime.utils.SlotDiff
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

data class SyncResult(
    val diffs: List<SlotDiff> = emptyList(),
    val remoteSlots: List<JsonFlatSlot> = emptyList(),
    val remoteHash: String = "",
    val semester: Int? = null,
    val hasTransientMismatch: Boolean = false,
)

@HiltWorker
class ScheduleUpdateWorker
@AssistedInject
constructor(
    @Assisted private val context: Context,
    @Assisted params: WorkerParameters,
    private val settingsRepository: SettingsRepository,
    private val importRepository: ImportRepository,
    private val apiService: GitHubScheduleApiService?,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        return try {
            val facultyId = settingsRepository.selectedFacultyIdFlow.first()
            if (facultyId.isBlank()) {
                android.util.Log.d(WORK_TAG, "Skipping schedule update check: no faculty linked yet.")
                return Result.success()
            }

            runBackgroundSync(
                context = context,
                settingsRepository = settingsRepository,
                importRepository = importRepository,
                apiService = apiService,
                onExamChanges = { subjects ->
                    val message = context.getString(R.string.exam_updates_found, subjects.joinToString(", "))
                    postNotification(context, message, showScheduleDiff = false)
                },
                onTimetableChanges = ::notifyTimetableChanges,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            Result.failure()
        }
    }

    private suspend fun notifyTimetableChanges(syncResult: SyncResult) {
        // The accepted version stays available for the diff sheet. De-duplicate alerts separately.
        val semester = syncResult.semester ?: settingsRepository.currentSemesterFlow.first()
        val alreadyNotified = settingsRepository.getLastNotifiedScheduleHashFlow(semester).first()
        if (syncResult.remoteHash.isBlank() || syncResult.remoteHash != alreadyNotified) {
            val changedSubjects = syncResult.diffs.map { it.subjectCode.ifBlank { it.subjectName } }.distinct()
            val message = context.getString(R.string.schedule_updates_found, changedSubjects.joinToString(", "))
            postNotification(context, message)
            if (syncResult.remoteHash.isNotBlank()) {
                settingsRepository.setLastNotifiedScheduleHash(semester, syncResult.remoteHash)
            }
        }
    }

    companion object {
        const val CHANNEL_ID = "CLEMENTIME_SCHEDULE_UPDATE_CHANNEL"
        const val EXTRA_SHOW_SCHEDULE_DIFF = "SHOW_SCHEDULE_DIFF"
        const val WORK_TAG = "ScheduleUpdateWorkerTag"
        const val UNIQUE_WORK_NAME = "ScheduleUpdateWork"
        const val ONE_TIME_WORK_NAME = "ScheduleUpdateWork_OneTime"
        private const val MAX_CONCURRENT_SCHEDULE_DOWNLOADS = 4

        private data class SemesterSyncCandidate(
            val semester: Int,
            val summary: RemoteScheduleSummary?,
            val existingActiveSubjects: List<SubjectWithSlots>,
            val lastKnownHash: String,
        ) {
            val remoteHash: String
                get() = summary?.hash.orEmpty()

            val needsDownload: Boolean
                get() =
                    summary != null &&
                        existingActiveSubjects.isNotEmpty() &&
                        !(lastKnownHash.isNotBlank() && lastKnownHash == remoteHash)
        }

        fun enqueueOneTimeWork(context: Context, expedited: Boolean = false) {
            val workManager = WorkManager.getInstance(context)
            val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

            val requestBuilder =
                OneTimeWorkRequestBuilder<ScheduleUpdateWorker>().setConstraints(constraints).addTag(WORK_TAG)

            if (expedited) {
                requestBuilder.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            }

            workManager.enqueueUniqueWork(
                ONE_TIME_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                requestBuilder.build(),
            )
        }

        /**
         * Re-arms periodic fallback work on app start or when FCM is unavailable. Uses KEEP rather than
         * CANCEL_AND_REENQUEUE so frequent launches do not reset the interval.
         */
        fun ensurePeriodicWorkScheduled(context: Context, intervalMinutes: Int) {
            val workManager = WorkManager.getInstance(context)
            if (intervalMinutes <= 0) {
                workManager.cancelUniqueWork(UNIQUE_WORK_NAME)
            } else {
                val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

                val request =
                    PeriodicWorkRequestBuilder<ScheduleUpdateWorker>(
                            intervalMinutes.toLong(),
                            TimeUnit.MINUTES,
                        )
                        .setConstraints(constraints)
                        .addTag(WORK_TAG)
                        .build()

                workManager.enqueueUniquePeriodicWork(
                    UNIQUE_WORK_NAME,
                    ExistingPeriodicWorkPolicy.KEEP,
                    request,
                )
            }
        }

        fun cancelPeriodicWork(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_WORK_NAME)
        }

        internal suspend fun runBackgroundSync(
            context: Context?,
            settingsRepository: SettingsRepository,
            importRepository: ImportRepository,
            apiService: GitHubScheduleApiService?,
            onExamChanges: (List<String>) -> Unit,
            onTimetableChanges: suspend (SyncResult) -> Unit,
            defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
        ): Result {
            val result =
                performLinkedSync(
                    context = context,
                    settingsRepository = settingsRepository,
                    importRepository = importRepository,
                    apiService = apiService,
                    onExamChanges = onExamChanges,
                    defaultDispatcher = defaultDispatcher,
                )
            if (result.diffs.isNotEmpty()) onTimetableChanges(result)
            return if (result.hasTransientMismatch) Result.retry() else Result.success()
        }

        suspend fun performSync(
            context: Context?,
            settingsRepository: SettingsRepository,
            importRepository: ImportRepository,
            apiService: GitHubScheduleApiService?,
            defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
        ): SyncResult =
            performLinkedSync(
                context = context,
                settingsRepository = settingsRepository,
                importRepository = importRepository,
                apiService = apiService,
                defaultDispatcher = defaultDispatcher,
            )

        private suspend fun performLinkedSync(
            context: Context?,
            settingsRepository: SettingsRepository,
            importRepository: ImportRepository,
            apiService: GitHubScheduleApiService?,
            onExamChanges: ((List<String>) -> Unit)? = null,
            defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
        ): SyncResult {
            val syncMode = settingsRepository.syncModeFlow.first()
            if (syncMode == SyncMode.OFFLINE) return SyncResult()

            val faculty = settingsRepository.getLinkedExamFaculty()
            if (faculty.facultyId.isBlank()) return SyncResult()

            val previousExamHash = settingsRepository.getLastKnownExamsHash()
            val baseUrl = settingsRepository.githubRepoBaseUrlFlow.first()
            val fetched =
                importRepository
                    .fetchFacultySchedules(
                        rawBaseUrl = baseUrl,
                        facultyId = faculty.facultyId,
                        cacheBust = true,
                        universityId = faculty.universityId,
                    )
                    .getOrNull() ?: return SyncResult()

            val (examResult, timetableResult) =
                coroutineScope {
                    val examDeferred =
                        fetched.exams?.let { examsEntry ->
                            async {
                                importRepository.syncRemoteExams(
                                    settingsRepository,
                                    faculty,
                                    fetched.baseUrl,
                                    examsEntry,
                                    previousExamHash,
                                    apiService,
                                )
                            }
                        }
                    val timetableDeferred = async {
                        performTimetableSync(
                            context = context,
                            settingsRepository = settingsRepository,
                            importRepository = importRepository,
                            apiService = apiService,
                            effectiveBaseUrl = fetched.baseUrl,
                            summaries = fetched.terms,
                            universityId = faculty.universityId,
                            facultyId = faculty.facultyId,
                            defaultDispatcher = defaultDispatcher,
                        )
                    }
                    examDeferred?.await() to timetableDeferred.await()
                }

            if (onExamChanges != null) {
                examResult?.getOrNull()?.takeIf { it.isNotEmpty() }?.let(onExamChanges)
            }
            val examMismatch = examResult?.exceptionOrNull() is ScheduleHashMismatchException
            return timetableResult.copy(hasTransientMismatch = timetableResult.hasTransientMismatch || examMismatch)
        }

        private suspend fun performTimetableSync(
            context: Context?,
            settingsRepository: SettingsRepository,
            importRepository: ImportRepository,
            apiService: GitHubScheduleApiService?,
            effectiveBaseUrl: String,
            summaries: List<RemoteScheduleSummary>,
            universityId: String,
            facultyId: String,
            defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
        ): SyncResult {
            val currentSemester = settingsRepository.currentSemesterFlow.first()
            val periodConfig = settingsRepository.periodConfigFlow.first()
            val semestersToCheck =
                (listOf(currentSemester) +
                        (1..periodConfig.count) +
                        summaries.mapNotNull { TermCodeParser.parseTermIndex(it.id) })
                    .distinct()

            val activeSubjectsBySemester = importRepository.getAllExistingActiveSubjectsBySemester()
            val candidates = semestersToCheck.map { semester ->
                // No fallback to summaries.first(): diffing against another semester's schedule
                // would mark every subject as changed.
                val summary = summaries.find { TermCodeParser.matchesSummary(it, semester) }
                val existingActiveSubjects = activeSubjectsBySemester[semester].orEmpty()
                val lastKnownHash =
                    if (summary != null) {
                        settingsRepository.getLastKnownScheduleHashFlow(semester).first()
                    } else {
                        ""
                    }
                SemesterSyncCandidate(
                    semester = semester,
                    summary = summary,
                    existingActiveSubjects = existingActiveSubjects,
                    lastKnownHash = lastKnownHash,
                )
            }

            val candidatesToDownload =
                if (apiService != null) {
                    candidates.filter { it.needsDownload }
                } else {
                    emptyList()
                }

            val downloadsBySemester: Map<Int, kotlin.Result<RemoteScheduleFetcher.FlatScheduleDownload>> =
                if (candidatesToDownload.isEmpty()) {
                    emptyMap()
                } else {
                    val downloadSemaphore = Semaphore(MAX_CONCURRENT_SCHEDULE_DOWNLOADS)
                    coroutineScope {
                        candidatesToDownload
                            .map { candidate ->
                                async {
                                    val summary = requireNotNull(candidate.summary)
                                    val downloadResult = downloadSemaphore.withPermit {
                                        importRepository.downloadFlatScheduleVerified(
                                            baseUrl = effectiveBaseUrl,
                                            summary = summary,
                                            apiServiceOverride = apiService,
                                        )
                                    }
                                    candidate.semester to downloadResult
                                }
                            }
                            .awaitAll()
                            .toMap()
                    }
                }

            var hadTransientMismatch = false
            for (candidate in candidates) {
                val result =
                    performSyncForSemester(
                        context = context,
                        settingsRepository = settingsRepository,
                        importRepository = importRepository,
                        candidate = candidate,
                        downloadResult = downloadsBySemester[candidate.semester],
                        universityId = universityId,
                        facultyId = facultyId,
                        periodType = periodConfig.type,
                        defaultDispatcher = defaultDispatcher,
                    )
                if (result?.hasTransientMismatch == true) {
                    hadTransientMismatch = true
                }
                if (result != null && result.diffs.isNotEmpty()) {
                    settingsRepository.setLastScheduleSyncTimestamp(System.currentTimeMillis())
                    return result
                }
            }

            if (hadTransientMismatch) {
                return SyncResult(semester = currentSemester, hasTransientMismatch = true)
            }

            settingsRepository.setLastScheduleSyncTimestamp(System.currentTimeMillis())
            return SyncResult(semester = currentSemester)
        }

        private suspend fun performSyncForSemester(
            context: Context?,
            settingsRepository: SettingsRepository,
            importRepository: ImportRepository,
            candidate: SemesterSyncCandidate,
            downloadResult: kotlin.Result<RemoteScheduleFetcher.FlatScheduleDownload>?,
            universityId: String,
            facultyId: String,
            periodType: com.marcoslorcar.clementime.data.PeriodType,
            defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
        ): SyncResult? {
            val summary = candidate.summary ?: return null
            val semester = candidate.semester
            val existingActiveSubjects = candidate.existingActiveSubjects
            val remoteHash = candidate.remoteHash
            val lastKnownHash = candidate.lastKnownHash

            if (existingActiveSubjects.isEmpty()) {
                if (remoteHash.isNotBlank() && lastKnownHash != remoteHash) {
                    settingsRepository.setLastKnownScheduleHash(semester, remoteHash)
                }
                return null
            }

            if (lastKnownHash.isNotBlank() && lastKnownHash == remoteHash) {
                return null
            }

            if (downloadResult == null) return null

            val download = downloadResult.getOrElse { error ->
                if (error is ScheduleHashMismatchException) {
                    return SyncResult(semester = semester, hasTransientMismatch = true)
                }
                return null
            }
            val fullUrl = download.url
            val jsonString = download.rawJson
            val remoteSlots = download.slots

            var previousSubjectHashes = settingsRepository.getLastRemoteSubjectHashesFlow(semester).first()
            if (previousSubjectHashes.isEmpty()) {
                val cachedSlots =
                    importRepository.getCachedRemoteSlotsForSemester(
                        context = context,
                        semester = semester,
                        universityId = universityId,
                        facultyId = facultyId,
                        periodType = periodType,
                    )
                if (cachedSlots.isNotEmpty()) {
                    previousSubjectHashes =
                        withContext(defaultDispatcher) {
                            ScheduleDiffChecker.computeRemoteSubjectHashes(
                                existingSubjects = existingActiveSubjects,
                                remoteSlots = cachedSlots,
                                currentSemester = semester,
                            )
                        }
                    settingsRepository.setLastRemoteSubjectHashes(semester, previousSubjectHashes)
                }
            }

            val evaluation =
                withContext(defaultDispatcher) {
                    ScheduleDiffChecker.evaluateRemoteSchedule(
                        existingSubjects = existingActiveSubjects,
                        remoteSlots = remoteSlots,
                        currentSemester = semester,
                        previousRemoteSubjectHashes = previousSubjectHashes,
                    )
                }
            val currentSubjectHashes = evaluation.currentSubjectHashes
            val diffs = evaluation.diffs

            // The published schedule changed, but not for any subject this user follows
            // (or only for subjects whose upstream schedule didn't change since manual edits).
            if (diffs.isEmpty() && remoteHash.isNotBlank()) {
                settingsRepository.setLastKnownScheduleHash(semester, remoteHash)
                settingsRepository.setLastRemoteSubjectHashes(semester, currentSubjectHashes)
                val resolvedTermId = summary.id.ifBlank { TermCodeParser.formatTermCode(semester, periodType) }
                val scopedId =
                    if (universityId.isNotBlank() && facultyId.isNotBlank()) {
                        "${universityId}_${facultyId}_$resolvedTermId"
                    } else {
                        resolvedTermId
                    }
                if (context != null) {
                    importRepository.cacheRemoteSlots(
                        context = context,
                        fileId = scopedId,
                        title = summary.title,
                        description = summary.description,
                        remotePath = fullUrl,
                        rawJson = jsonString,
                        updatedTime = summary.updatedTime,
                        universityId = universityId.ifBlank { null },
                        facultyId = facultyId.ifBlank { null },
                        termId = resolvedTermId,
                    )
                }
            }

            return SyncResult(
                diffs = diffs,
                remoteSlots = remoteSlots,
                remoteHash = remoteHash,
                semester = semester,
            )
        }

        @SuppressLint("MissingPermission")
        private fun postNotification(context: Context, contentText: String, showScheduleDiff: Boolean = true) {
            val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel =
                    NotificationChannel(
                            CHANNEL_ID,
                            context.getString(R.string.schedule_updates_channel_name),
                            NotificationManager.IMPORTANCE_DEFAULT,
                        )
                        .apply {
                            description = context.getString(R.string.schedule_updates_channel_desc)
                        }
                notificationManager.createNotificationChannel(channel)
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val permission =
                    androidx.core.content.ContextCompat.checkSelfPermission(
                        context,
                        android.Manifest.permission.POST_NOTIFICATIONS,
                    )
                if (permission != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    return
                }
            }

            val intent =
                Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    if (showScheduleDiff) putExtra(EXTRA_SHOW_SCHEDULE_DIFF, true)
                }
            val notificationId = if (showScheduleDiff) 1001 else 1002
            val pendingIntent =
                PendingIntent.getActivity(
                    context,
                    notificationId,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )

            val notification =
                NotificationCompat.Builder(context, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setColor("#f8981d".toColorInt())
                    .setContentTitle(context.getString(R.string.app_name))
                    .setContentText(contentText)
                    .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                    .setContentIntent(pendingIntent)
                    .setAutoCancel(true)
                    .build()

            try {
                notificationManager.notify(notificationId, notification)
            } catch (_: SecurityException) {
                // Ignore missing POST_NOTIFICATIONS permission gracefully
            }
        }
    }
}

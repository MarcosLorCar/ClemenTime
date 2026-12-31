package com.marcoslorcar.clementime.data.importing.repository

import android.content.Context
import com.marcoslorcar.clementime.data.PeriodType
import com.marcoslorcar.clementime.data.TermCodeParser
import com.marcoslorcar.clementime.data.importing.model.JsonFlatSlot
import com.marcoslorcar.clementime.data.importing.model.RemoteExamItem
import java.io.File
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

@Serializable
data class CacheMetadata(
    val id: String,
    val title: String,
    val description: String?,
    val remotePath: String,
    val lastUsed: Long,
    val hash: String,
    val updatedTime: String? = null,
    val universityId: String? = null,
    val universityName: String? = null,
    val facultyId: String? = null,
    val facultyName: String? = null,
    val fcmTopicPrefix: String? = null,
    val termId: String? = null,
)

@Serializable data class RemoteCacheList(val entries: List<CacheMetadata> = emptyList())

data class RemoteCacheSnapshot(
    val metadata: List<CacheMetadata> = emptyList(),
    val cachedScheduleIds: Set<String> = emptySet(),
)

internal class RemoteScheduleCache(
    private val json: Json,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    companion object {
        // Must exceed PeriodConfig.MAX_PERIOD_COUNT (8) so all periods in an N-period academic year
        // stay cached without evicting earlier periods.
        const val MAX_CACHED_REMOTE_SCHEDULES = 12
        private const val CACHE_FILE_PREFIX = "cache_"
        private const val CACHE_FILE_SUFFIX = ".json"
    }

    internal data class CachedFacultyExams(
        val hash: String,
        val exams: List<RemoteExamItem>,
    )

    internal suspend fun getCacheDir(context: Context): File =
        withContext(ioDispatcher) {
            getCacheDirSync(context)
        }

    private fun getCacheDirSync(context: Context): File {
        val dir = File(context.filesDir, "remote_cache")
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return dir
    }

    suspend fun readCacheSnapshot(context: Context): RemoteCacheSnapshot =
        withContext(ioDispatcher) {
            readCacheSnapshotInDirSync(getCacheDirSync(context))
        }

    internal suspend fun readCacheSnapshotInDir(cacheDir: File): RemoteCacheSnapshot =
        withContext(ioDispatcher) {
            readCacheSnapshotInDirSync(cacheDir)
        }

    private fun readCacheSnapshotInDirSync(cacheDir: File): RemoteCacheSnapshot =
        RemoteCacheSnapshot(
            metadata = readCacheMetadataInDirSync(cacheDir),
            cachedScheduleIds = getCachedScheduleIdsInDirSync(cacheDir),
        )

    suspend fun getCachedScheduleIds(context: Context): Set<String> =
        withContext(ioDispatcher) {
            getCachedScheduleIdsInDirSync(getCacheDirSync(context))
        }

    internal suspend fun getCachedScheduleIdsInDir(cacheDir: File): Set<String> =
        withContext(ioDispatcher) {
            getCachedScheduleIdsInDirSync(cacheDir)
        }

    private fun getCachedScheduleIdsInDirSync(cacheDir: File): Set<String> {
        if (!cacheDir.exists()) return emptySet()
        val minLength = CACHE_FILE_PREFIX.length + CACHE_FILE_SUFFIX.length
        return cacheDir
            .list()
            .orEmpty()
            .mapNotNull { name ->
                if (name.startsWith(CACHE_FILE_PREFIX) && name.endsWith(CACHE_FILE_SUFFIX) && name.length > minLength) {
                    name.substring(CACHE_FILE_PREFIX.length, name.length - CACHE_FILE_SUFFIX.length)
                } else {
                    null
                }
            }
            .toSet()
    }

    private fun cacheFile(cacheDir: File, fileId: String): File =
        File(cacheDir, "$CACHE_FILE_PREFIX$fileId$CACHE_FILE_SUFFIX")

    suspend fun getCachedRemoteSlotsById(context: Context, fileId: String): List<JsonFlatSlot> =
        withContext(ioDispatcher) {
            getCachedRemoteSlotsByIdInDirSync(getCacheDirSync(context), fileId)
        }

    private fun getCachedRemoteSlotsByIdInDirSync(cacheDir: File, fileId: String): List<JsonFlatSlot> {
        val cacheFile = cacheFile(cacheDir, fileId)
        if (!cacheFile.exists()) return emptyList()
        return runCatching {
                json.decodeFromString<List<JsonFlatSlot>>(cacheFile.readText())
            }
            .getOrDefault(emptyList())
    }

    suspend fun getCachedRemoteSlotsForSemester(
        context: Context?,
        semester: Int,
        universityId: String? = null,
        facultyId: String? = null,
        periodType: PeriodType = PeriodType.SEMESTERS,
    ): List<JsonFlatSlot> {
        if (context == null) return emptyList()
        return withContext(ioDispatcher) {
            getCachedRemoteSlotsForSemesterInDirSync(
                cacheDir = getCacheDirSync(context),
                semester = semester,
                universityId = universityId,
                facultyId = facultyId,
                periodType = periodType,
            )
        }
    }

    internal suspend fun getCachedRemoteSlotsForSemesterInDir(
        cacheDir: File,
        semester: Int,
        universityId: String? = null,
        facultyId: String? = null,
        periodType: PeriodType = PeriodType.SEMESTERS,
    ): List<JsonFlatSlot> =
        withContext(ioDispatcher) {
            getCachedRemoteSlotsForSemesterInDirSync(
                cacheDir = cacheDir,
                semester = semester,
                universityId = universityId,
                facultyId = facultyId,
                periodType = periodType,
            )
        }

    private fun getCachedRemoteSlotsForSemesterInDirSync(
        cacheDir: File,
        semester: Int,
        universityId: String? = null,
        facultyId: String? = null,
        periodType: PeriodType = PeriodType.SEMESTERS,
    ): List<JsonFlatSlot> {
        val metadataEntries = readCacheMetadataInDirSync(cacheDir)
        val metadataMatch = metadataEntries.firstOrNull { entry ->
            val termMatches = TermCodeParser.parseTermIndex(entry.termId ?: entry.id) == semester
            val uniMatches =
                universityId.isNullOrBlank() ||
                    entry.universityId.isNullOrBlank() ||
                    entry.universityId.equals(universityId, ignoreCase = true)
            val facMatches =
                facultyId.isNullOrBlank() ||
                    entry.facultyId.isNullOrBlank() ||
                    entry.facultyId.equals(facultyId, ignoreCase = true)
            termMatches && uniMatches && facMatches
        }
        val metadataSlots =
            metadataMatch?.let { getCachedRemoteSlotsByIdInDirSync(cacheDir, it.id) }?.takeIf { it.isNotEmpty() }
        if (metadataSlots != null) return metadataSlots

        val candidateTermIds = buildList {
            add(TermCodeParser.formatTermCode(semester, periodType))
            for (type in PeriodType.entries) {
                add(TermCodeParser.formatTermCode(semester, type))
            }
        }
            .distinct()

        val candidateIds = buildList {
            for (termId in candidateTermIds) {
                if (!universityId.isNullOrBlank() && !facultyId.isNullOrBlank()) {
                    add("${universityId}_${facultyId}_$termId")
                }
                if (!facultyId.isNullOrBlank()) {
                    add("${facultyId}_$termId")
                }
                add(termId)
            }
        }
        val candidateSlots = candidateIds.firstNotNullOfOrNull { id ->
            getCachedRemoteSlotsByIdInDirSync(cacheDir, id).takeIf { it.isNotEmpty() }
        }
        if (candidateSlots != null) return candidateSlots

        return if (universityId.isNullOrBlank() && facultyId.isNullOrBlank()) {
            val matchingEntry = metadataEntries.firstOrNull { entry ->
                TermCodeParser.parseTermIndex(entry.termId ?: entry.id) == semester
            }
            matchingEntry?.let { getCachedRemoteSlotsByIdInDirSync(cacheDir, it.id) }.orEmpty()
        } else {
            emptyList()
        }
    }

    suspend fun clearRemoteCache(context: Context) {
        withContext(ioDispatcher) {
            val dir = getCacheDirSync(context)
            dir.listFiles()?.forEach { it.delete() }
        }
    }

    suspend fun readCacheMetadata(context: Context): List<CacheMetadata> =
        withContext(ioDispatcher) {
            readCacheMetadataInDirSync(getCacheDirSync(context))
        }

    internal suspend fun readCacheMetadataInDir(cacheDir: File): List<CacheMetadata> =
        withContext(ioDispatcher) {
            readCacheMetadataInDirSync(cacheDir)
        }

    private fun readCacheMetadataInDirSync(cacheDir: File): List<CacheMetadata> {
        val file = File(cacheDir, "metadata.json")
        if (!file.exists()) return emptyList()
        return try {
            val jsonString = file.readText()
            json.decodeFromString<RemoteCacheList>(jsonString).entries
        } catch (ignore: Exception) {
            emptyList()
        }
    }

    internal suspend fun writeCacheMetadataInDir(cacheDir: File, entries: List<CacheMetadata>) {
        withContext(ioDispatcher) {
            writeCacheMetadataInDirSync(cacheDir, entries)
        }
    }

    private fun writeCacheMetadataInDirSync(cacheDir: File, entries: List<CacheMetadata>) {
        val file = File(cacheDir, "metadata.json")
        try {
            val jsonString = json.encodeToString(RemoteCacheList(entries))
            file.writeText(jsonString)
        } catch (ignore: Exception) {
            // Ignore
        }
    }

    suspend fun cacheDownloadedSchedule(
        context: Context,
        download: RemoteScheduleFetcher.FlatScheduleDownload,
        semester: Int,
        periodType: PeriodType = PeriodType.SEMESTERS,
        universityId: String? = null,
        facultyId: String? = null,
    ) {
        withContext(ioDispatcher) {
            cacheDownloadedScheduleInDirSync(
                cacheDir = getCacheDirSync(context),
                download = download,
                semester = semester,
                periodType = periodType,
                universityId = universityId,
                facultyId = facultyId,
            )
        }
    }

    internal suspend fun cacheDownloadedScheduleInDir(
        cacheDir: File,
        download: RemoteScheduleFetcher.FlatScheduleDownload,
        semester: Int,
        periodType: PeriodType = PeriodType.SEMESTERS,
        universityId: String? = null,
        facultyId: String? = null,
        nowMillis: Long = System.currentTimeMillis(),
    ) {
        withContext(ioDispatcher) {
            cacheDownloadedScheduleInDirSync(
                cacheDir = cacheDir,
                download = download,
                semester = semester,
                periodType = periodType,
                universityId = universityId,
                facultyId = facultyId,
                nowMillis = nowMillis,
            )
        }
    }

    private fun cacheDownloadedScheduleInDirSync(
        cacheDir: File,
        download: RemoteScheduleFetcher.FlatScheduleDownload,
        semester: Int,
        periodType: PeriodType = PeriodType.SEMESTERS,
        universityId: String? = null,
        facultyId: String? = null,
        nowMillis: Long = System.currentTimeMillis(),
    ) {
        val summary = download.summary
        val resolvedTermId = summary.id.ifBlank { TermCodeParser.formatTermCode(semester, periodType) }
        val normalizedUniversityId = universityId?.takeIf { it.isNotBlank() }
        val normalizedFacultyId = facultyId?.takeIf { it.isNotBlank() }
        val scopedId =
            if (normalizedUniversityId != null && normalizedFacultyId != null) {
                "${normalizedUniversityId}_${normalizedFacultyId}_$resolvedTermId"
            } else {
                resolvedTermId
            }
        cacheRemoteSlotsInDirSync(
            cacheDir = cacheDir,
            fileId = scopedId,
            title = summary.title,
            description = summary.description,
            remotePath = download.url,
            rawJson = download.rawJson,
            updatedTime = summary.updatedTime,
            universityId = normalizedUniversityId,
            facultyId = normalizedFacultyId,
            termId = resolvedTermId,
            nowMillis = nowMillis,
        )
    }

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
    ) {
        withContext(ioDispatcher) {
            cacheRemoteSlotsInDirSync(
                cacheDir = getCacheDirSync(context),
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
    }

    internal suspend fun cacheRemoteSlotsInDir(
        cacheDir: File,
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
        nowMillis: Long = System.currentTimeMillis(),
    ) {
        withContext(ioDispatcher) {
            cacheRemoteSlotsInDirSync(
                cacheDir = cacheDir,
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
                nowMillis = nowMillis,
            )
        }
    }

    private fun cacheRemoteSlotsInDirSync(
        cacheDir: File,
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
        nowMillis: Long = System.currentTimeMillis(),
    ) {
        if (!cacheDir.exists()) {
            cacheDir.mkdirs()
        }
        val cacheFile = cacheFile(cacheDir, fileId)
        val metadataList = readCacheMetadataInDirSync(cacheDir).toMutableList()
        val existingEntry = metadataList.find { it.id == fileId }
        val newHash = rawJson.sha256()

        val updatedEntry =
            CacheMetadata(
                id = fileId,
                title = title,
                description = description ?: existingEntry?.description,
                remotePath = remotePath,
                lastUsed = nowMillis,
                hash = newHash,
                updatedTime = updatedTime ?: existingEntry?.updatedTime,
                universityId = universityId ?: existingEntry?.universityId,
                universityName = universityName ?: existingEntry?.universityName,
                facultyId = facultyId ?: existingEntry?.facultyId,
                facultyName = facultyName ?: existingEntry?.facultyName,
                fcmTopicPrefix = fcmTopicPrefix ?: existingEntry?.fcmTopicPrefix,
                termId = termId ?: existingEntry?.termId,
            )

        val needsWrite =
            existingEntry == null ||
                !existingEntry.hash.equals(newHash, ignoreCase = true) ||
                !cacheFileMatchesHash(cacheFile, newHash)

        if (needsWrite) {
            cacheFile.writeText(rawJson)
            metadataList.removeAll { it.id == fileId }
            metadataList.add(updatedEntry)

            if (metadataList.size > MAX_CACHED_REMOTE_SCHEDULES) {
                metadataList.sortBy { it.lastUsed }
                while (metadataList.size > MAX_CACHED_REMOTE_SCHEDULES) {
                    val oldest = metadataList.removeAt(0)
                    val oldestFile = cacheFile(cacheDir, oldest.id)
                    if (oldestFile.exists()) {
                        oldestFile.delete()
                    }
                }
            }
        } else {
            metadataList.removeAll { it.id == fileId }
            metadataList.add(updatedEntry)
        }

        writeCacheMetadataInDirSync(cacheDir, metadataList)
    }

    private fun cacheFileMatchesHash(cacheFile: File, expectedHash: String): Boolean {
        if (!cacheFile.exists()) return false
        return try {
            cacheFile.readText().sha256().equals(expectedHash, ignoreCase = true)
        } catch (ignore: IOException) {
            false
        }
    }

    internal suspend fun readCachedScheduleInDir(cacheDir: File, fileId: String): String? =
        withContext(ioDispatcher) {
            val file = cacheFile(cacheDir, fileId)
            if (file.exists()) file.readText() else null
        }

    internal suspend fun cacheFacultyExamsInDir(
        cacheDir: File,
        universityId: String,
        facultyId: String,
        rawBytes: ByteArray,
        expectedHash: String,
    ) {
        withContext(ioDispatcher) {
            val normalizedExpected = expectedHash.trim()
            if (facultyId.isBlank() || normalizedExpected.isEmpty()) return@withContext
            val actualHash = rawBytes.sha256()
            if (!actualHash.equals(normalizedExpected, ignoreCase = true)) return@withContext

            if (!cacheDir.exists()) {
                cacheDir.mkdirs()
            }
            val key = facultyExamCacheKey(universityId, facultyId)
            try {
                examPayloadFile(cacheDir, key).writeBytes(rawBytes)
                examHashFile(cacheDir, key).writeText(actualHash.lowercase(Locale.ROOT))
            } catch (ignore: IOException) {
                // Disk cache writes are best-effort; remote exams are still reconciled in memory.
            }
        }
    }

    internal suspend fun readVerifiedFacultyExamsInDir(
        cacheDir: File,
        universityId: String,
        facultyId: String,
        expectedHash: String? = null,
    ): CachedFacultyExams? =
        withContext(ioDispatcher) {
            if (facultyId.isBlank()) return@withContext null
            val key = facultyExamCacheKey(universityId, facultyId)
            val payloadFile = examPayloadFile(cacheDir, key)
            if (!payloadFile.exists()) return@withContext null

            val targetHash =
                if (expectedHash != null) {
                    expectedHash.trim().takeIf { it.isNotEmpty() } ?: return@withContext null
                } else {
                    val hashFile = examHashFile(cacheDir, key)
                    if (!hashFile.exists()) return@withContext null
                    try {
                        hashFile.readText().trim().takeIf { it.isNotEmpty() } ?: return@withContext null
                    } catch (ignore: IOException) {
                        return@withContext null
                    }
                }

            val rawBytes =
                try {
                    payloadFile.readBytes()
                } catch (ignore: IOException) {
                    return@withContext null
                }
            val actualHash = rawBytes.sha256()
            if (!actualHash.equals(targetHash, ignoreCase = true)) return@withContext null

            val exams =
                try {
                    json.decodeFromString<List<RemoteExamItem>>(rawBytes.toString(Charsets.UTF_8))
                } catch (ignore: SerializationException) {
                    return@withContext null
                } catch (ignore: IllegalArgumentException) {
                    return@withContext null
                }
            CachedFacultyExams(hash = actualHash, exams = exams)
        }
}

private const val EXAM_CACHE_FILE_PREFIX = "exams_"
private const val EXAM_CACHE_FILE_SUFFIX = ".json"
private const val EXAM_HASH_FILE_SUFFIX = ".sha256"
private val SAFE_EXAM_KEY_SEGMENT_REGEX = Regex("[^a-z0-9_-]")

private fun facultyExamCacheKey(universityId: String, facultyId: String): String {
    val uniPart = universityId.trim().lowercase(Locale.ROOT).replace(SAFE_EXAM_KEY_SEGMENT_REGEX, "_")
    val facPart = facultyId.trim().lowercase(Locale.ROOT).replace(SAFE_EXAM_KEY_SEGMENT_REGEX, "_")
    return if (uniPart.isEmpty()) facPart else "${uniPart}_$facPart"
}

private fun examPayloadFile(cacheDir: File, key: String): File =
    File(cacheDir, "$EXAM_CACHE_FILE_PREFIX$key$EXAM_CACHE_FILE_SUFFIX")

private fun examHashFile(cacheDir: File, key: String): File =
    File(cacheDir, "$EXAM_CACHE_FILE_PREFIX$key$EXAM_HASH_FILE_SUFFIX")

package com.marcoslorcar.clementime.data.importing.repository

import android.content.Context
import com.marcoslorcar.clementime.data.SettingsRepository
import com.marcoslorcar.clementime.data.api.GitHubScheduleApiService
import com.marcoslorcar.clementime.data.importing.model.ExamsCatalogEntry
import com.marcoslorcar.clementime.data.importing.model.FacultyCatalogEntry
import com.marcoslorcar.clementime.data.importing.model.ImportFile
import com.marcoslorcar.clementime.data.importing.model.JsonFlatSlot
import com.marcoslorcar.clementime.data.importing.model.JsonSubject
import com.marcoslorcar.clementime.data.importing.model.RemoteExamItem
import com.marcoslorcar.clementime.data.importing.model.RemoteImportFaculty
import com.marcoslorcar.clementime.data.importing.model.RemoteScheduleSummary
import com.marcoslorcar.clementime.data.importing.model.ScheduleCatalog
import com.marcoslorcar.clementime.data.importing.model.ScheduleJsonSchema
import com.marcoslorcar.clementime.data.importing.model.TermCatalogEntry
import com.marcoslorcar.clementime.data.importing.model.UniversityCatalogEntry
import com.marcoslorcar.clementime.data.importing.parser.JsonScheduleParser
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

class ScheduleHashMismatchException(
    val expectedHash: String,
    val actualHash: String,
) : IllegalStateException("Downloaded schedule SHA-256 ($actualHash) did not match catalog hash ($expectedHash)")

internal class RemoteScheduleFetcher(
    private val apiService: GitHubScheduleApiService?,
    private val parser: JsonScheduleParser,
    private val json: Json,
    private val cache: RemoteScheduleCache,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private companion object {
        const val CACHE_BUST_WINDOW_MS = 10_000L
        const val CATALOG_FILE_NAME = "schedules_catalog.json"
        const val INDEX_FILE_NAME = "schedules_index.json"
    }

    fun normalizeGitHubUrl(url: String): String {
        var trimmed = url.trim()
        if (trimmed.startsWith("https://github.com/")) {
            trimmed =
                trimmed
                    .replace("https://github.com/", "https://raw.githubusercontent.com/")
                    .replace("/tree/", "/")
                    .replace("/blob/", "/")
        }
        return trimmed
    }

    fun resolveScheduleUrl(baseUrl: String, relativePath: String): String {
        val trimmedPath = relativePath.trim()
        if (trimmedPath.startsWith("http://") || trimmedPath.startsWith("https://")) {
            return normalizeGitHubUrl(trimmedPath)
        }
        val normalizedBase = normalizeGitHubUrl(baseUrl)
        val folderUrl =
            when {
                normalizedBase.endsWith("schedules_catalog.json") -> normalizedBase.substringBeforeLast("/") + "/"
                normalizedBase.endsWith("schedules_index.json") -> normalizedBase.substringBeforeLast("/") + "/"
                normalizedBase.endsWith("/") -> normalizedBase
                else -> "$normalizedBase/"
            }
        return "$folderUrl${trimmedPath.removePrefix("/")}"
    }

    private fun appendQueryParam(url: String, key: String, value: String): String {
        val separator = if (url.contains("?")) "&" else "?"
        return "$url$separator$key=$value"
    }

    private fun createCacheBustToken(cacheBust: Boolean): String? =
        if (cacheBust) (System.currentTimeMillis() / CACHE_BUST_WINDOW_MS).toString() else null

    private fun buildEndpointUrl(
        baseUrl: String,
        fileName: String,
        cacheBustToken: String? = null,
    ): String {
        val endpointUrl =
            when {
                baseUrl.endsWith(fileName) -> baseUrl
                baseUrl.endsWith("/") -> "$baseUrl$fileName"
                else -> "$baseUrl/$fileName"
            }
        return if (cacheBustToken != null) {
            appendQueryParam(endpointUrl, "t", cacheBustToken)
        } else {
            endpointUrl
        }
    }

    private suspend fun <T> withFallbackHostRetry(
        rawBaseUrl: String,
        shouldRetry: (Throwable) -> Boolean = { true },
        attempt: suspend (baseUrl: String) -> Result<T>,
    ): Result<T> {
        val primaryBaseUrl = normalizeGitHubUrl(rawBaseUrl)
        val fallbackBaseUrl = normalizeGitHubUrl(SettingsRepository.FALLBACK_GITHUB_REPO_BASE_URL)
        val primaryResult = runAttempt { attempt(primaryBaseUrl) }
        val error = primaryResult.exceptionOrNull()
        val canRetry =
            primaryResult.isFailure && primaryBaseUrl != fallbackBaseUrl && (error == null || shouldRetry(error))
        return if (canRetry) {
            runAttempt { attempt(fallbackBaseUrl) }
        } else {
            primaryResult
        }
    }

    private suspend fun <T> runAttempt(block: suspend () -> Result<T>): Result<T> =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }

    private fun fallbackUrlFor(fullUrl: String): String? {
        val fallbackUrl = normalizeGitHubUrl(SettingsRepository.FALLBACK_GITHUB_REPO_BASE_URL)
        val defaultUrl = normalizeGitHubUrl(SettingsRepository.DEFAULT_GITHUB_REPO_BASE_URL)
        return if (defaultUrl != fallbackUrl && fullUrl.contains(defaultUrl)) {
            fullUrl.replace(defaultUrl, fallbackUrl)
        } else {
            null
        }
    }

    /**
     * Downloads raw schedule bytes and verifies their SHA-256 against [expectedHash] when present.
     *
     * Because catalog and term JSON files are fetched over separate HTTPS requests (not an atomic snapshot), a CDN edge
     * may briefly serve a schedule revision older than the catalog. On hash mismatch we retry once with a fresh
     * cache-busting query parameter and, if configured, the fallback host. Persistent mismatch fails with
     * [ScheduleHashMismatchException] rather than accepting mismatched bytes.
     */
    internal suspend fun downloadVerifiedRawSchedule(
        fullUrl: String,
        expectedHash: String?,
        apiServiceOverride: GitHubScheduleApiService? = null,
        retryTokenProvider: () -> String = { System.currentTimeMillis().toString() },
    ): Result<ByteArray> {
        val service =
            apiServiceOverride ?: apiService ?: return Result.failure(Exception("Network service unavailable"))
        val expected = expectedHash?.trim()?.takeIf { it.isNotEmpty() }
        val primaryUrl = if (expected != null) appendQueryParam(fullUrl, "v", expected) else fullUrl

        var lastMismatch: ScheduleHashMismatchException? = null
        var lastError: Throwable? = null

        suspend fun tryFetch(requestUrl: String): ByteArray? {
            val response =
                try {
                    service.getRawScheduleSchema(requestUrl)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastError = e
                    return null
                }
            if (!response.isSuccessful) {
                lastError = Exception("Failed to fetch remote schema: ${response.code()} ${response.message()}")
                return null
            }
            val rawBytes =
                try {
                    response.body()?.use { it.bytes() }
                } catch (e: IOException) {
                    lastError = e
                    return null
                }
            if (rawBytes == null || rawBytes.isEmpty()) {
                lastError = Exception("Response body is empty")
                return null
            }
            if (expected != null) {
                val actualHash = rawBytes.sha256()
                if (!actualHash.equals(expected, ignoreCase = true)) {
                    lastMismatch = ScheduleHashMismatchException(expected, actualHash)
                    return null
                }
            }
            return rawBytes
        }

        tryFetch(primaryUrl)?.let {
            return Result.success(it)
        }

        if (lastMismatch != null) {
            val cacheBustedRetryUrl = appendQueryParam(primaryUrl, "cb", retryTokenProvider())
            tryFetch(cacheBustedRetryUrl)?.let {
                return Result.success(it)
            }
        }

        val fallbackBase = fallbackUrlFor(fullUrl)
        if (fallbackBase != null) {
            val fallbackRequestUrl =
                if (expected != null) appendQueryParam(fallbackBase, "v", expected) else fallbackBase
            tryFetch(fallbackRequestUrl)?.let {
                return Result.success(it)
            }
        }

        return Result.failure(lastMismatch ?: lastError ?: Exception("Failed to fetch remote schema"))
    }

    data class FacultySchedules(
        val baseUrl: String,
        val terms: List<RemoteScheduleSummary>,
        val exams: ExamsCatalogEntry? = null,
        val isLegacyFallback: Boolean = false,
    )

    suspend fun fetchFacultySchedules(
        rawBaseUrl: String = SettingsRepository.DEFAULT_GITHUB_REPO_BASE_URL,
        facultyId: String? = null,
        cacheBust: Boolean = false,
        universityId: String? = null,
    ): Result<FacultySchedules> =
        withContext(ioDispatcher) {
            val service = apiService ?: return@withContext Result.failure(Exception("Network service unavailable"))
            withFallbackHostRetry(
                rawBaseUrl = rawBaseUrl,
                shouldRetry = { it !is NoSuchElementException },
            ) { baseUrl ->
                fetchFacultySchedulesFromBase(
                    service = service,
                    baseUrl = baseUrl,
                    facultyId = facultyId,
                    cacheBustToken = createCacheBustToken(cacheBust),
                    universityId = universityId,
                )
            }
        }

    @Suppress("TooGenericExceptionCaught")
    private inline fun <T> fetchOrNull(block: () -> T): T? =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (ignore: Exception) {
            null
        }

    private suspend fun fetchFacultySchedulesFromBase(
        service: GitHubScheduleApiService,
        baseUrl: String,
        facultyId: String?,
        cacheBustToken: String?,
        universityId: String?,
    ): Result<FacultySchedules> {
        // 1. Try fetching 3-level schedules_catalog.json first
        val catalogUrl = buildEndpointUrl(baseUrl, CATALOG_FILE_NAME, cacheBustToken)
        val catalogResponse = fetchOrNull { service.getScheduleCatalog(catalogUrl) }
        val catalog = catalogResponse?.body()
        if (catalog != null && catalogResponse.isSuccessful) {
            val targetFaculty =
                if (!facultyId.isNullOrBlank()) {
                    catalog.universities
                        .filter { universityId.isNullOrBlank() || it.id.equals(universityId, ignoreCase = true) }
                        .flatMap { it.faculties }
                        .firstOrNull { it.id.equals(facultyId, ignoreCase = true) }
                } else {
                    null
                }

            return if (targetFaculty == null) {
                Result.failure(NoSuchElementException("Faculty $universityId/$facultyId not found in remote catalog"))
            } else {
                val summaries = targetFaculty.terms.map { it.toRemoteSummary() }
                Result.success(FacultySchedules(baseUrl, summaries, targetFaculty.exams))
            }
        }

        // 2. Fall back to legacy flat schedules_index.json only when catalog failed and ESI is requested
        val canFallbackToLegacyIndex =
            facultyId.equals(SettingsRepository.LEGACY_FALLBACK_FACULTY_ID, ignoreCase = true) &&
                (universityId.isNullOrBlank() ||
                    universityId.equals(SettingsRepository.LEGACY_FALLBACK_UNIVERSITY_ID, ignoreCase = true))

        val legacyResult =
            if (canFallbackToLegacyIndex) {
                val indexUrl = buildEndpointUrl(baseUrl, INDEX_FILE_NAME, cacheBustToken)
                val response = service.getScheduleIndex(indexUrl)
                val indexBody = response.body()
                if (response.isSuccessful && indexBody != null) {
                    Result.success(FacultySchedules(baseUrl, indexBody, exams = null, isLegacyFallback = true))
                } else {
                    null
                }
            } else {
                null
            }

        return legacyResult
            ?: run {
                val code = catalogResponse?.code() ?: 0
                val msg = catalogResponse?.message() ?: "Unknown error"
                Result.failure(Exception("Failed to fetch remote schedules: $code $msg"))
            }
    }

    suspend fun fetchRemoteCatalog(
        rawBaseUrl: String = SettingsRepository.DEFAULT_GITHUB_REPO_BASE_URL,
        cacheBust: Boolean = false,
    ): Result<Pair<String, ScheduleCatalog>> =
        withContext(Dispatchers.IO) {
            val service = apiService ?: return@withContext Result.failure(Exception("Network service unavailable"))
            withFallbackHostRetry(rawBaseUrl = rawBaseUrl) { baseUrl ->
                fetchRemoteCatalogFromBase(
                    service = service,
                    baseUrl = baseUrl,
                    cacheBustToken = createCacheBustToken(cacheBust),
                )
            }
        }

    private suspend fun fetchRemoteCatalogFromBase(
        service: GitHubScheduleApiService,
        baseUrl: String,
        cacheBustToken: String?,
    ): Result<Pair<String, ScheduleCatalog>> {
        val catalogUrl = buildEndpointUrl(baseUrl, CATALOG_FILE_NAME, cacheBustToken)
        val response = fetchOrNull { service.getScheduleCatalog(catalogUrl) }
        val catalogBody = response?.body()
        if (response != null && response.isSuccessful && catalogBody != null) {
            return Result.success(Pair(baseUrl, catalogBody))
        }

        // Fall back to legacy schedules_index.json wrapped into a synthetic ScheduleCatalog
        val indexUrl = buildEndpointUrl(baseUrl, INDEX_FILE_NAME, cacheBustToken)
        val indexResponse = fetchOrNull { service.getScheduleIndex(indexUrl) }
        val indexBody = indexResponse?.body()
        return if (indexResponse != null && indexResponse.isSuccessful && indexBody != null) {
            val terms = indexBody.map { summary ->
                TermCatalogEntry(
                    id = summary.id,
                    name = summary.title,
                    description = summary.description,
                    path = summary.path,
                    hash = summary.hash,
                    updatedTime = summary.updatedTime,
                )
            }
            val syntheticCatalog =
                ScheduleCatalog(
                    universities =
                        listOf(
                            UniversityCatalogEntry(
                                id = SettingsRepository.LEGACY_FALLBACK_UNIVERSITY_ID,
                                name = "UCLM",
                                faculties =
                                    listOf(
                                        FacultyCatalogEntry(
                                            id = SettingsRepository.LEGACY_FALLBACK_FACULTY_ID,
                                            name = "Escuela Superior de Informática (ESI)",
                                            fcmTopicPrefix =
                                                "${SettingsRepository.LEGACY_FALLBACK_UNIVERSITY_ID}_" +
                                                    SettingsRepository.LEGACY_FALLBACK_FACULTY_ID,
                                            terms = terms,
                                        )
                                    ),
                            )
                        )
                )
            Result.success(Pair(baseUrl, syntheticCatalog))
        } else {
            val code = response?.code() ?: indexResponse?.code() ?: 0
            val msg = response?.message() ?: indexResponse?.message() ?: "Unknown error"
            Result.failure(Exception("Failed to fetch catalog: $code $msg"))
        }
    }

    data class FlatScheduleDownload(
        val summary: RemoteScheduleSummary,
        val url: String,
        val rawJson: String,
        val slots: List<JsonFlatSlot>,
    )

    class VerifiedExamsDownload(
        val rawBytes: ByteArray,
        val exams: List<RemoteExamItem>,
    )

    suspend fun downloadExamsVerifiedPayload(
        baseUrl: String,
        entry: ExamsCatalogEntry,
        apiServiceOverride: GitHubScheduleApiService? = null,
    ): Result<VerifiedExamsDownload> =
        withContext(ioDispatcher) {
            if (entry.hash.isBlank()) {
                return@withContext Result.failure(IllegalArgumentException("Exam catalog hash is empty"))
            }
            downloadVerifiedRawSchedule(
                    fullUrl = resolveScheduleUrl(baseUrl, entry.path),
                    expectedHash = entry.hash,
                    apiServiceOverride = apiServiceOverride,
                )
                .mapCatching { bytes ->
                    val exams = json.decodeFromString<List<RemoteExamItem>>(bytes.toString(Charsets.UTF_8))
                    VerifiedExamsDownload(rawBytes = bytes, exams = exams)
                }
        }

    suspend fun downloadExamsVerified(
        baseUrl: String,
        entry: ExamsCatalogEntry,
        apiServiceOverride: GitHubScheduleApiService? = null,
    ): Result<List<RemoteExamItem>> = downloadExamsVerifiedPayload(baseUrl, entry, apiServiceOverride).map { it.exams }

    suspend fun downloadFlatScheduleVerified(
        baseUrl: String,
        summary: RemoteScheduleSummary,
        apiServiceOverride: GitHubScheduleApiService? = null,
    ): Result<FlatScheduleDownload> =
        withContext(Dispatchers.IO) {
            val fullUrl = resolveScheduleUrl(baseUrl, summary.path)
            val rawBytes =
                downloadVerifiedRawSchedule(
                        fullUrl = fullUrl,
                        expectedHash = summary.hash,
                        apiServiceOverride = apiServiceOverride,
                    )
                    .getOrElse { error ->
                        return@withContext Result.failure(error)
                    }
            val rawJson = rawBytes.toString(Charsets.UTF_8)
            val slots =
                try {
                    json.decodeFromString<List<JsonFlatSlot>>(rawJson)
                } catch (e: SerializationException) {
                    return@withContext Result.failure(e)
                } catch (e: IllegalArgumentException) {
                    return@withContext Result.failure(e)
                }
            if (slots.isEmpty()) {
                Result.failure(IllegalStateException("Downloaded schedule contained no slots"))
            } else {
                Result.success(FlatScheduleDownload(summary, fullUrl, rawJson, slots))
            }
        }

    suspend fun fetchRemoteScheduleSchema(
        context: Context,
        file: ImportFile,
    ): Result<ScheduleJsonSchema> =
        withContext(Dispatchers.IO) {
            fetchRemoteScheduleSchemaInDir(cache.getCacheDir(context), file)
        }

    internal suspend fun fetchRemoteScheduleSchemaInDir(
        cacheDir: File,
        file: ImportFile,
    ): Result<ScheduleJsonSchema> =
        withContext(Dispatchers.IO) {
            val metadataList = cache.readCacheMetadataInDir(cacheDir).toMutableList()
            val existingEntry = findExistingCacheEntry(metadataList, file)
            val expectedHash = file.remoteHash?.trim()?.takeIf { it.isNotEmpty() }

            if (
                expectedHash != null &&
                    existingEntry != null &&
                    existingEntry.hash.equals(expectedHash, ignoreCase = true)
            ) {
                readVerifiedCachedSchedule(cacheDir, existingEntry, expectedHash, metadataList)?.let {
                    return@withContext Result.success(it)
                }
            }

            try {
                val fullUrl = normalizeGitHubUrl(requireNotNull(file.remotePath) { "Remote path is null" })
                val rawBytes =
                    downloadVerifiedRawSchedule(
                            fullUrl = fullUrl,
                            expectedHash = expectedHash,
                        )
                        .getOrThrow()
                val jsonBody = rawBytes.toString(Charsets.UTF_8)
                val schema = parser.parseJson(jsonBody).getOrThrow()

                cache.cacheRemoteSlotsInDir(
                    cacheDir = cacheDir,
                    fileId = file.id,
                    title = schema.title ?: file.title,
                    description = file.description,
                    remotePath = file.remotePath,
                    rawJson = jsonBody,
                    updatedTime = file.updatedTime,
                    universityId = file.universityId,
                    universityName = file.universityName,
                    facultyId = file.facultyId,
                    facultyName = file.facultyName,
                    fcmTopicPrefix = file.fcmTopicPrefix,
                    termId = file.termId,
                )
                Result.success(schema)
            } catch (e: CancellationException) {
                throw e
            } catch (e: ScheduleHashMismatchException) {
                // Do not silently substitute a stale or corrupted cached revision when the remote
                // file's hash disagrees with the catalog; only reuse cache if disk content matches.
                if (existingEntry != null && existingEntry.hash.equals(e.expectedHash, ignoreCase = true)) {
                    readVerifiedCachedSchedule(cacheDir, existingEntry, e.expectedHash, metadataList)?.let {
                        Result.success(it)
                    } ?: Result.failure(e)
                } else {
                    Result.failure(e)
                }
            } catch (e: Exception) {
                val offlineEntry = existingEntry?.takeIf { isSafeOfflineFallback(it, file) }
                recoverCachedSchedule(cacheDir, offlineEntry, metadataList, e)
            }
        }

    private fun findExistingCacheEntry(
        metadataList: List<CacheMetadata>,
        file: ImportFile,
    ): CacheMetadata? {
        val exactMatch = metadataList.find { it.id == file.id }
        if (exactMatch != null) return exactMatch
        val termId = file.termId?.takeIf { it.isNotBlank() } ?: return null
        return metadataList.find { entry ->
            entry.id == termId &&
                (entry.universityId.isNullOrBlank() ||
                    entry.universityId.equals(file.universityId, ignoreCase = true)) &&
                (entry.facultyId.isNullOrBlank() || entry.facultyId.equals(file.facultyId, ignoreCase = true))
        }
    }

    private fun isSafeOfflineFallback(entry: CacheMetadata, file: ImportFile): Boolean =
        entry.id == file.id ||
            (!entry.facultyId.isNullOrBlank() &&
                entry.facultyId.equals(file.facultyId, ignoreCase = true) &&
                (entry.universityId.isNullOrBlank() || entry.universityId.equals(file.universityId, ignoreCase = true)))

    private suspend fun readVerifiedCachedSchedule(
        cacheDir: File,
        existingEntry: CacheMetadata,
        expectedHash: String,
        metadataList: MutableList<CacheMetadata>,
    ): ScheduleJsonSchema? {
        val jsonBody =
            try {
                cache.readCachedScheduleInDir(cacheDir, existingEntry.id)
            } catch (ignore: IOException) {
                null
            } ?: return null
        if (!jsonBody.sha256().equals(expectedHash, ignoreCase = true)) return null
        val schema = parser.parseJson(jsonBody).getOrNull() ?: return null
        touchCacheEntry(cacheDir, existingEntry, metadataList)
        return schema
    }

    private suspend fun touchCacheEntry(
        cacheDir: File,
        existingEntry: CacheMetadata,
        metadataList: MutableList<CacheMetadata>,
    ) {
        metadataList.removeAll { it.id == existingEntry.id }
        metadataList.add(existingEntry.copy(lastUsed = System.currentTimeMillis()))
        cache.writeCacheMetadataInDir(cacheDir, metadataList)
    }

    private suspend fun recoverCachedSchedule(
        cacheDir: File,
        existingEntry: CacheMetadata?,
        metadataList: MutableList<CacheMetadata>,
        originalError: Exception,
    ): Result<ScheduleJsonSchema> {
        if (existingEntry == null) return Result.failure(originalError)
        return try {
            val jsonBody = cache.readCachedScheduleInDir(cacheDir, existingEntry.id)
            if (jsonBody == null) {
                Result.failure(originalError)
            } else {
                val schema = parser.parseJson(jsonBody).getOrThrow()
                touchCacheEntry(cacheDir, existingEntry, metadataList)
                Result.success(schema)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            Result.failure(originalError)
        }
    }
}

internal fun ScheduleJsonSchema.withRemoteFaculty(file: ImportFile): ScheduleJsonSchema {
    val facultyId = file.facultyId?.takeIf { it.isNotBlank() } ?: return this
    val faculty = RemoteImportFaculty(file.universityId.orEmpty(), facultyId)
    fun List<JsonSubject>.withFaculty() = map { it.copy(remoteFaculty = faculty) }
    return copy(
        subjects = subjects.withFaculty(),
        years =
            years.map { year ->
                year.copy(
                    subjects = year.subjects.withFaculty(),
                    groups = year.groups.map { it.copy(subjects = it.subjects.withFaculty()) },
                )
            },
    )
}

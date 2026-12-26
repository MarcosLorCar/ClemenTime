package com.marcoslorcar.clementime.data.importing.repository

import com.marcoslorcar.clementime.data.SettingsRepository
import com.marcoslorcar.clementime.data.api.GitHubScheduleApiService
import com.marcoslorcar.clementime.data.importing.model.FacultyCatalogEntry
import com.marcoslorcar.clementime.data.importing.model.ImportFile
import com.marcoslorcar.clementime.data.importing.model.RemoteScheduleSummary
import com.marcoslorcar.clementime.data.importing.model.ScheduleCatalog
import com.marcoslorcar.clementime.data.importing.model.TermCatalogEntry
import com.marcoslorcar.clementime.data.importing.model.UniversityCatalogEntry
import com.marcoslorcar.clementime.data.importing.parser.JsonScheduleParser
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response

class RemoteScheduleFetcherTest {

    private val customBase = "https://example.test/schedules"
    private val fallbackBase = SettingsRepository.FALLBACK_GITHUB_REPO_BASE_URL.trimEnd('/')

    private val sampleTerm =
        TermCatalogEntry(
            id = "1C",
            name = "Primer Cuatrimestre",
            path = "uclm/esi/1C.json",
            hash = "abc123",
        )

    private val sampleCatalog =
        ScheduleCatalog(
            universities =
                listOf(
                    UniversityCatalogEntry(
                        id = "uclm",
                        name = "UCLM",
                        faculties =
                            listOf(
                                FacultyCatalogEntry(
                                    id = "esi",
                                    name = "ESI",
                                    terms = listOf(sampleTerm),
                                )
                            ),
                    )
                )
        )

    private val validFlatScheduleJson =
        """[{"cuatrimestre":"1C","dia":"Lunes","hora_inicio":"09:00","hora_fin":"10:30",""" +
            """"asignatura":"Sistemas Operativos","codigo":"SO","tipo":"teoría","grupo":"1A"}]"""

    private fun createFetcher(
        api: GitHubScheduleApiService,
        cache: RemoteScheduleCache = RemoteScheduleCache(Json),
    ): RemoteScheduleFetcher =
        RemoteScheduleFetcher(
            apiService = api,
            parser = JsonScheduleParser(),
            json = Json,
            cache = cache,
        )

    @Test
    fun fetchFacultySchedules_retriesFallbackHostWhenPrimaryFails() = runTest {
        val requestedUrls = mutableListOf<String>()
        val api =
            FakeGitHubApi(
                onCatalog = { url ->
                    requestedUrls.add(url)
                    if (url.startsWith(fallbackBase)) {
                        Response.success(sampleCatalog)
                    } else {
                        Response.error(500, "".toResponseBody())
                    }
                },
                onIndex = { url ->
                    requestedUrls.add(url)
                    Response.error(404, "".toResponseBody())
                },
            )

        val result =
            createFetcher(api)
                .fetchFacultySchedules(
                    rawBaseUrl = customBase,
                    facultyId = "esi",
                    universityId = "uclm",
                )

        assertTrue(result.isSuccess)
        val schedules = result.getOrThrow()
        assertEquals(SettingsRepository.FALLBACK_GITHUB_REPO_BASE_URL, schedules.baseUrl)
        assertEquals(listOf(sampleTerm.toRemoteSummary()), schedules.terms)
        assertFalse(schedules.isLegacyFallback)
        assertEquals(
            listOf(
                "$customBase/schedules_catalog.json",
                "$customBase/schedules_index.json",
                "$fallbackBase/schedules_catalog.json",
            ),
            requestedUrls,
        )
    }

    @Test
    fun fetchFacultySchedules_retriesFallbackHostWhenLegacyIndexThrows() = runTest {
        val requestedUrls = mutableListOf<String>()
        val api =
            FakeGitHubApi(
                onCatalog = { url ->
                    requestedUrls.add(url)
                    if (url.startsWith(fallbackBase)) {
                        Response.success(sampleCatalog)
                    } else {
                        Response.error(404, "".toResponseBody())
                    }
                },
                onIndex = { url ->
                    requestedUrls.add(url)
                    throw IOException("Network timeout")
                },
            )

        val result =
            createFetcher(api)
                .fetchFacultySchedules(
                    rawBaseUrl = customBase,
                    facultyId = "esi",
                    universityId = "uclm",
                )

        assertTrue(result.isSuccess)
        assertEquals(SettingsRepository.FALLBACK_GITHUB_REPO_BASE_URL, result.getOrThrow().baseUrl)
        assertEquals(
            listOf(
                "$customBase/schedules_catalog.json",
                "$customBase/schedules_index.json",
                "$fallbackBase/schedules_catalog.json",
            ),
            requestedUrls,
        )
    }

    @Test
    fun fetchFacultySchedules_doesNotRetryFallbackHostOnNoSuchElementException() = runTest {
        val requestedUrls = mutableListOf<String>()
        val api =
            FakeGitHubApi(
                onCatalog = { url ->
                    requestedUrls.add(url)
                    Response.success(sampleCatalog)
                }
            )

        val result =
            createFetcher(api)
                .fetchFacultySchedules(
                    rawBaseUrl = customBase,
                    facultyId = "missing_faculty",
                    universityId = "uclm",
                )

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is NoSuchElementException)
        assertEquals(listOf("$customBase/schedules_catalog.json"), requestedUrls)
    }

    @Test
    fun fetchFacultySchedules_appendsConsistentCacheBustTokenAcrossCatalogAndIndex() = runTest {
        val requestedUrls = mutableListOf<String>()
        val legacySummary =
            RemoteScheduleSummary(
                id = "1C",
                title = "Primer Cuatrimestre",
                path = "1C.json",
                hash = "hash1",
            )
        val api =
            FakeGitHubApi(
                onCatalog = { url ->
                    requestedUrls.add(url)
                    Response.error(404, "".toResponseBody())
                },
                onIndex = { url ->
                    requestedUrls.add(url)
                    Response.success(listOf(legacySummary))
                },
            )

        val result =
            createFetcher(api)
                .fetchFacultySchedules(
                    rawBaseUrl = "$customBase/",
                    facultyId = SettingsRepository.LEGACY_FALLBACK_FACULTY_ID,
                    cacheBust = true,
                    universityId = SettingsRepository.LEGACY_FALLBACK_UNIVERSITY_ID,
                )

        assertTrue(result.isSuccess)
        assertTrue(result.getOrThrow().isLegacyFallback)
        assertEquals(2, requestedUrls.size)
        val catalogToken = requestedUrls[0].substringAfter("$customBase/schedules_catalog.json?t=", "")
        val indexToken = requestedUrls[1].substringAfter("$customBase/schedules_index.json?t=", "")
        assertTrue(
            "Catalog URL missing numeric t param: ${requestedUrls[0]}",
            catalogToken.isNotEmpty() && catalogToken.all { it.isDigit() },
        )
        assertEquals(catalogToken, indexToken)
    }

    @Test
    fun fetchRemoteCatalog_appendsCacheBustWithAmpersandWhenUrlAlreadyHasQuery() = runTest {
        val requestedUrls = mutableListOf<String>()
        val api =
            FakeGitHubApi(
                onCatalog = { url ->
                    requestedUrls.add(url)
                    Response.success(sampleCatalog)
                }
            )

        val urlWithQuery = "$customBase/fetch?file=schedules_catalog.json"
        val result =
            createFetcher(api)
                .fetchRemoteCatalog(
                    rawBaseUrl = urlWithQuery,
                    cacheBust = true,
                )

        assertTrue(result.isSuccess)
        assertEquals(1, requestedUrls.size)
        val token = requestedUrls.single().substringAfter("$urlWithQuery&t=", "")
        assertTrue(
            "Expected numeric t param appended with &: ${requestedUrls.single()}",
            token.isNotEmpty() && token.all { it.isDigit() },
        )
    }

    @Test
    fun fetchRemoteCatalog_doesNotDuplicateCatalogFileNameWhenAlreadyPresent() = runTest {
        val requestedUrls = mutableListOf<String>()
        val api =
            FakeGitHubApi(
                onCatalog = { url ->
                    requestedUrls.add(url)
                    Response.success(sampleCatalog)
                }
            )

        val explicitCatalogUrl = "$customBase/schedules_catalog.json"
        val result =
            createFetcher(api)
                .fetchRemoteCatalog(
                    rawBaseUrl = explicitCatalogUrl,
                    cacheBust = true,
                )

        assertTrue(result.isSuccess)
        assertEquals(1, requestedUrls.size)
        val token = requestedUrls.single().substringAfter("$explicitCatalogUrl?t=", "")
        assertTrue(
            "Expected numeric t param without duplicated filename: ${requestedUrls.single()}",
            token.isNotEmpty() && token.all { it.isDigit() },
        )
    }

    @Test
    fun fetchRemoteCatalog_retriesFallbackHostWhenPrimaryFailsAndSharesCacheBustTokenPerAttempt() = runTest {
        val requestedUrls = mutableListOf<String>()
        val api =
            FakeGitHubApi(
                onCatalog = { url ->
                    requestedUrls.add(url)
                    if (url.startsWith(fallbackBase)) {
                        Response.success(sampleCatalog)
                    } else {
                        throw IOException("Primary unreachable")
                    }
                },
                onIndex = { url ->
                    requestedUrls.add(url)
                    Response.error(503, "".toResponseBody())
                },
            )

        val result =
            createFetcher(api)
                .fetchRemoteCatalog(
                    rawBaseUrl = customBase,
                    cacheBust = true,
                )

        assertTrue(result.isSuccess)
        val (effectiveBase, catalog) = result.getOrThrow()
        assertEquals(SettingsRepository.FALLBACK_GITHUB_REPO_BASE_URL, effectiveBase)
        assertEquals(sampleCatalog, catalog)
        assertEquals(3, requestedUrls.size)
        val primaryCatalogToken = requestedUrls[0].substringAfter("$customBase/schedules_catalog.json?t=", "")
        val primaryIndexToken = requestedUrls[1].substringAfter("$customBase/schedules_index.json?t=", "")
        val fallbackCatalogToken = requestedUrls[2].substringAfter("$fallbackBase/schedules_catalog.json?t=", "")
        assertTrue(primaryCatalogToken.isNotEmpty() && primaryCatalogToken.all { it.isDigit() })
        assertEquals(primaryCatalogToken, primaryIndexToken)
        assertTrue(fallbackCatalogToken.isNotEmpty() && fallbackCatalogToken.all { it.isDigit() })
    }

    @Test
    fun fetchRemoteScheduleSchema_recoversCachedScheduleOnGenericExceptionAndUpdatesLastUsed() = runTest {
        val tempDir = Files.createTempDirectory("fetcher_cache_generic_test").toFile()
        try {
            val cache = RemoteScheduleCache(Json)
            val initialTimestamp = 1_000L
            val fileId = "uclm_esi_1C"
            cache.cacheRemoteSlotsInDir(
                cacheDir = tempDir,
                fileId = fileId,
                title = "1C",
                description = null,
                remotePath = "$customBase/1C.json",
                rawJson = validFlatScheduleJson,
                nowMillis = initialTimestamp,
            )

            val api = FakeGitHubApi(onRaw = { throw IOException("Offline") })
            val file =
                ImportFile(
                    id = fileId,
                    title = "1C",
                    remotePath = "$customBase/1C.json",
                    remoteHash = validFlatScheduleJson.sha256(),
                )

            val result = createFetcher(api, cache).fetchRemoteScheduleSchemaInDir(tempDir, file)

            assertTrue(result.isSuccess)
            val schema = result.getOrThrow()
            assertTrue(schema.years.isNotEmpty())
            val updatedEntry = requireNotNull(cache.readCacheMetadataInDir(tempDir).find { it.id == fileId })
            assertTrue(updatedEntry.lastUsed > initialTimestamp)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun fetchRemoteScheduleSchema_recoversCachedScheduleOnHashMismatchWhenCachedHashMatchesExpected() = runTest {
        val tempDir = Files.createTempDirectory("fetcher_cache_hash_match_test").toFile()
        try {
            val cache = RemoteScheduleCache(Json)
            val initialTimestamp = 1_000L
            val fileId = "uclm_esi_1C"
            val expectedHash = validFlatScheduleJson.sha256()
            cache.cacheRemoteSlotsInDir(
                cacheDir = tempDir,
                fileId = fileId,
                title = "1C",
                description = null,
                remotePath = "$customBase/1C.json",
                rawJson = validFlatScheduleJson,
                nowMillis = initialTimestamp,
            )

            val api = FakeGitHubApi(onRaw = { Response.success("[]".toResponseBody()) })
            val file =
                ImportFile(
                    id = fileId,
                    title = "1C",
                    remotePath = "$customBase/1C.json",
                    remoteHash = expectedHash,
                )

            val result = createFetcher(api, cache).fetchRemoteScheduleSchemaInDir(tempDir, file)

            assertTrue(result.isSuccess)
            val updatedEntry = requireNotNull(cache.readCacheMetadataInDir(tempDir).find { it.id == fileId })
            assertTrue(updatedEntry.lastUsed > initialTimestamp)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun fetchRemoteScheduleSchema_rejectsStaleCacheOnHashMismatchWhenCachedHashDiffers() = runTest {
        val tempDir = Files.createTempDirectory("fetcher_cache_hash_mismatch_test").toFile()
        try {
            val cache = RemoteScheduleCache(Json)
            val initialTimestamp = 1_000L
            val fileId = "uclm_esi_1C"
            cache.cacheRemoteSlotsInDir(
                cacheDir = tempDir,
                fileId = fileId,
                title = "1C",
                description = null,
                remotePath = "$customBase/1C.json",
                rawJson = validFlatScheduleJson,
                nowMillis = initialTimestamp,
            )

            val api = FakeGitHubApi(onRaw = { Response.success("[]".toResponseBody()) })
            val differentExpectedHash = "0000000000000000000000000000000000000000000000000000000000000000"
            val file =
                ImportFile(
                    id = fileId,
                    title = "1C",
                    remotePath = "$customBase/1C.json",
                    remoteHash = differentExpectedHash,
                )

            val result = createFetcher(api, cache).fetchRemoteScheduleSchemaInDir(tempDir, file)

            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull() is ScheduleHashMismatchException)
            val entry = cache.readCacheMetadataInDir(tempDir).find { it.id == fileId }
            assertEquals(initialTimestamp, entry?.lastUsed)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    private class FakeGitHubApi(
        private val onCatalog: suspend (String) -> Response<ScheduleCatalog> = {
            Response.error(404, "".toResponseBody())
        },
        private val onIndex: suspend (String) -> Response<List<RemoteScheduleSummary>> = {
            Response.error(404, "".toResponseBody())
        },
        private val onRaw: suspend (String) -> Response<ResponseBody> = {
            Response.error(404, "".toResponseBody())
        },
    ) : GitHubScheduleApiService {
        override suspend fun getScheduleCatalog(url: String): Response<ScheduleCatalog> = onCatalog(url)

        override suspend fun getScheduleIndex(url: String): Response<List<RemoteScheduleSummary>> = onIndex(url)

        override suspend fun getRawScheduleSchema(url: String): Response<ResponseBody> = onRaw(url)
    }
}

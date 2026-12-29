package com.marcoslorcar.clementime.data.importing.repository

import com.marcoslorcar.clementime.data.importing.parser.JsonScheduleParser
import com.marcoslorcar.clementime.testing.ExamFeed
import com.marcoslorcar.clementime.testing.catalogExam
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteExamFetcherTest {
    private val baseUrl = "https://example.test/dist"

    @Test
    fun verifiesRawBytesAndDecodesExamWireFormat() = runTest {
        val api = ExamFeed()
        val jsonBody =
            """
            [{"id":"ord-1c:CS101","periodo":"1C","convocatoria_id":"ord-1c","convocatoria":"Ordinaria",
            "codigo":"CS101","codigos":["CS101","CS101-ALT"],"asignatura":"Programming",
            "fecha":"2099-12-21","hora":"09:00","aulas":["Lab 1","Lab 2"]}]
            """
                .trimIndent()
        api.file = jsonBody
        api.body = jsonBody

        val result = fetcher(api).downloadExamsVerified(baseUrl, api.entry).getOrThrow()

        assertEquals(listOf(catalogExam), result.exams)
        assertEquals(jsonBody, result.rawBytes.toString(Charsets.UTF_8))
        assertEquals(listOf("$baseUrl/${api.entry.path}?v=${api.entry.hash}"), api.requestedFiles)
    }

    @Test
    fun retriesHashMismatchAndRejectsMismatchedData() = runTest {
        val api = ExamFeed().apply { body = "[]" }

        val error = fetcher(api).downloadExamsVerified(baseUrl, api.entry).exceptionOrNull()

        assertTrue(error is ScheduleHashMismatchException)
        assertEquals(api.entry.hash, (error as ScheduleHashMismatchException).expectedHash)
        assertEquals("[]".sha256(), error.actualHash)
        assertEquals(2, api.requestedFiles.size)
        assertTrue(api.requestedFiles.last().contains("&cb="))
    }

    @Test
    fun acceptsVerifiedEmptyFeed() = runTest {
        val api = ExamFeed(emptyList())
        assertTrue(fetcher(api).downloadExamsVerified(baseUrl, api.entry).getOrThrow().exams.isEmpty())
    }

    private fun fetcher(api: ExamFeed): RemoteScheduleFetcher =
        RemoteScheduleFetcher(api, JsonScheduleParser(), Json, RemoteScheduleCache(Json))
}

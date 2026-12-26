package com.marcoslorcar.clementime.data.importing.repository

import com.marcoslorcar.clementime.data.PeriodType
import com.marcoslorcar.clementime.testing.FakeScheduleDao
import com.marcoslorcar.clementime.testing.TrackingDispatcher
import com.marcoslorcar.clementime.testing.newNamedSingleThreadDispatcher
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteScheduleCacheTest {

    @Test
    fun getCachedScheduleIdsInDir_returnsAllCachedIdsInSinglePassAndIgnoresNonCacheFiles() = runTest {
        val tempDir = Files.createTempDirectory("clementime_batch_ids_test").toFile()
        try {
            val ioDelegate = newNamedSingleThreadDispatcher("test-io-batch")
            val ioTracker = TrackingDispatcher(ioDelegate)
            try {
                val cache = RemoteScheduleCache(Json, ioTracker)
                val sampleJson =
                    """[{"cuatrimestre":"1C","dia":"Lunes","hora_inicio":"09:00","hora_fin":"10:00",""" +
                        """"asignatura":"Sub","codigo":"S1","tipo":"teoría","grupo":"1A"}]"""

                cache.cacheRemoteSlotsInDir(
                    cacheDir = tempDir,
                    fileId = "uclm_esi_1C",
                    title = "1C",
                    description = null,
                    remotePath = "https://example.com/1C.json",
                    rawJson = sampleJson,
                )
                cache.cacheRemoteSlotsInDir(
                    cacheDir = tempDir,
                    fileId = "uclm_esi_2C",
                    title = "2C",
                    description = null,
                    remotePath = "https://example.com/2C.json",
                    rawJson = sampleJson,
                )
                File(tempDir, "cache_.json").writeText("[]")
                File(tempDir, "other.json").writeText("[]")

                val dispatchesBefore = ioTracker.dispatchCount.get()
                val ids = cache.getCachedScheduleIdsInDir(tempDir)
                val dispatchesDelta = ioTracker.dispatchCount.get() - dispatchesBefore

                assertEquals(setOf("uclm_esi_1C", "uclm_esi_2C"), ids)
                assertEquals(1, dispatchesDelta)
            } finally {
                ioDelegate.close()
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun getCachedScheduleIdsInDir_returnsEmptySetWhenDirectoryMissing() = runTest {
        val missingDir = File(System.getProperty("java.io.tmpdir"), "nonexistent_clementime_cache_${System.nanoTime()}")
        val cache = RemoteScheduleCache(Json)

        val ids = cache.getCachedScheduleIdsInDir(missingDir)

        assertTrue(ids.isEmpty())
    }

    @Test
    fun cacheOperations_executeOnInjectedIoDispatcherOffCallerMainThread() {
        val tempDir = Files.createTempDirectory("clementime_io_dispatch_test").toFile()
        val mainDispatcher = newNamedSingleThreadDispatcher("test-main-cache")
        val ioDelegate = newNamedSingleThreadDispatcher("test-io-cache")
        val ioTracker = TrackingDispatcher(ioDelegate)
        try {
            runBlocking(mainDispatcher) {
                val cache = RemoteScheduleCache(Json, ioTracker)
                val sampleJson =
                    """[{"cuatrimestre":"1C","dia":"Lunes","hora_inicio":"09:00","hora_fin":"10:00",""" +
                        """"asignatura":"Sub","codigo":"S1","tipo":"teoría","grupo":"1A"}]"""

                val dispatches0 = ioTracker.dispatchCount.get()
                cache.cacheRemoteSlotsInDir(
                    cacheDir = tempDir,
                    fileId = "uclm_esi_1C",
                    title = "1C",
                    description = null,
                    remotePath = "https://example.com/1C.json",
                    rawJson = sampleJson,
                    universityId = "uclm",
                    facultyId = "esi",
                    termId = "1C",
                )
                val dispatches1 = ioTracker.dispatchCount.get()
                assertTrue("cacheRemoteSlotsInDir must dispatch on ioDispatcher", dispatches1 > dispatches0)

                val metadata = cache.readCacheMetadataInDir(tempDir)
                val dispatches2 = ioTracker.dispatchCount.get()
                assertEquals(1, metadata.size)
                assertTrue("readCacheMetadataInDir must dispatch on ioDispatcher", dispatches2 > dispatches1)

                val ids = cache.getCachedScheduleIdsInDir(tempDir)
                val dispatches3 = ioTracker.dispatchCount.get()
                assertEquals(setOf("uclm_esi_1C"), ids)
                assertTrue("getCachedScheduleIdsInDir must dispatch on ioDispatcher", dispatches3 > dispatches2)

                val slots =
                    cache.getCachedRemoteSlotsForSemesterInDir(
                        cacheDir = tempDir,
                        semester = 1,
                        universityId = "uclm",
                        facultyId = "esi",
                        periodType = PeriodType.SEMESTERS,
                    )
                val dispatches4 = ioTracker.dispatchCount.get()
                assertEquals(1, slots.size)
                assertTrue(
                    "getCachedRemoteSlotsForSemesterInDir must dispatch on ioDispatcher",
                    dispatches4 > dispatches3,
                )

                val raw = cache.readCachedScheduleInDir(tempDir, "uclm_esi_1C")
                val dispatches5 = ioTracker.dispatchCount.get()
                assertEquals(sampleJson, raw)
                assertTrue("readCachedScheduleInDir must dispatch on ioDispatcher", dispatches5 > dispatches4)

                cache.writeCacheMetadataInDir(tempDir, metadata)
                val dispatches6 = ioTracker.dispatchCount.get()
                assertTrue("writeCacheMetadataInDir must dispatch on ioDispatcher", dispatches6 > dispatches5)

                assertTrue(Thread.currentThread().name.startsWith("test-main-cache"))
            }
        } finally {
            mainDispatcher.close()
            ioDelegate.close()
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun parseJsonString_executesOnInjectedDefaultDispatcherOffCallerMainThread() {
        val mainDispatcher = newNamedSingleThreadDispatcher("test-main-parse")
        val defaultDelegate = newNamedSingleThreadDispatcher("test-default-parse")
        val defaultTracker = TrackingDispatcher(defaultDelegate)
        try {
            runBlocking(mainDispatcher) {
                val repository =
                    ImportRepository(
                        dao = FakeScheduleDao(),
                        defaultDispatcher = defaultTracker,
                    )
                val jsonPayload = """{"title":"Custom","subjects":[{"code":"SO","name":"Sistemas"}]}"""

                val result = repository.parseJsonString(jsonPayload)

                assertTrue(result.isSuccess)
                assertEquals("Custom", result.getOrThrow().title)
                assertEquals(listOf("test-default-parse"), defaultTracker.executedThreadNames)
                assertFalse(defaultTracker.executedThreadNames.contains("test-main-parse"))
                assertEquals(1, defaultTracker.dispatchCount.get())
                assertTrue(Thread.currentThread().name.startsWith("test-main-parse"))
            }
        } finally {
            mainDispatcher.close()
            defaultDelegate.close()
        }
    }
}

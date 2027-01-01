package com.marcoslorcar.clementime.data.importing.repository

import com.marcoslorcar.clementime.data.AttachedFileItem
import com.marcoslorcar.clementime.data.ClassSlot
import com.marcoslorcar.clementime.data.EntryType
import com.marcoslorcar.clementime.data.SettingsRepository
import com.marcoslorcar.clementime.data.Subject
import com.marcoslorcar.clementime.data.SubjectWithSlots
import com.marcoslorcar.clementime.data.importing.model.FacultyCatalogEntry
import com.marcoslorcar.clementime.data.importing.model.ImportFile
import com.marcoslorcar.clementime.data.importing.model.ImportSourceType
import com.marcoslorcar.clementime.data.importing.model.JsonFlatSlot
import com.marcoslorcar.clementime.data.importing.model.JsonSubject
import com.marcoslorcar.clementime.data.importing.model.RemoteImportFaculty
import com.marcoslorcar.clementime.data.importing.model.RemoteScheduleSummary
import com.marcoslorcar.clementime.data.importing.model.ScheduleCatalog
import com.marcoslorcar.clementime.data.importing.model.SelectedSubject
import com.marcoslorcar.clementime.data.importing.model.TermCatalogEntry
import com.marcoslorcar.clementime.data.importing.model.UniversityCatalogEntry
import com.marcoslorcar.clementime.data.importing.parser.JsonScheduleParser
import com.marcoslorcar.clementime.testing.ExamFeed
import com.marcoslorcar.clementime.testing.FakeGitHubScheduleApiService
import com.marcoslorcar.clementime.testing.FakeScheduleDao
import com.marcoslorcar.clementime.testing.catalogExam
import com.marcoslorcar.clementime.testing.inMemorySettingsRepository
import com.marcoslorcar.clementime.utils.ScheduleDiffChecker
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response

class ImportRepositoryTest {

    @Test
    fun importSubjects_replacesExistingSubjectWithSameCode() = runTest {
        val existingSubject =
            Subject(
                id = 42L,
                code = "SO",
                name = "Sistemas Operativos Old",
                color = 0xFF123456.toInt(),
                isActive = true,
            )
        val fakeDao = FakeScheduleDao(initialSubjects = listOf(SubjectWithSlots(existingSubject, emptyList())))
        val repository = ImportRepository(dao = fakeDao)

        val newJsonSubject =
            JsonSubject(
                code = "SO",
                name = "Sistemas Operativos Updated",
            )
        val selected = SelectedSubject(newJsonSubject, "1º A")

        repository.importSubjects(listOf(selected))

        assertEquals(1, fakeDao.upsertedSubjects.size)
        val (upsertedSubject, _) = fakeDao.upsertedSubjects[0]
        // Should preserve the existing ID (42L) and color (0xFF123456.toInt())
        assertEquals(42L, upsertedSubject.id)
        assertEquals("SO", upsertedSubject.code)
        assertEquals("Sistemas Operativos Updated", upsertedSubject.name)
        assertEquals(0xFF123456.toInt(), upsertedSubject.color)
    }

    @Test
    fun importSubjects_preservesUserAuthoredFieldsOnExistingSubject() = runTest {
        val existingSubject =
            Subject(
                id = 7L,
                code = "SO",
                name = "Sistemas Operativos",
                color = 0xFF123456.toInt(),
                isActive = true,
                defaultDurationMinutes = 120,
                notes = "Aula cambiada, preguntar al profesor",
                attachedFiles = listOf(AttachedFileItem(name = "apuntes.pdf", uriString = "content://doc/1")),
            )
        val fakeDao = FakeScheduleDao(initialSubjects = listOf(SubjectWithSlots(existingSubject, emptyList())))
        val repository = ImportRepository(dao = fakeDao)

        repository.importSubjects(
            listOf(SelectedSubject(JsonSubject(code = "SO", name = "Sistemas Operativos"), "1º A"))
        )

        // The import carries schedule data only; it must not wipe what the user wrote.
        val (upserted, _) = fakeDao.upsertedSubjects.single()
        assertEquals("Aula cambiada, preguntar al profesor", upserted.notes)
        assertEquals(1, upserted.attachedFiles.size)
        assertEquals("apuntes.pdf", upserted.attachedFiles[0].name)
        assertEquals(120, upserted.defaultDurationMinutes)
    }

    @Test
    fun applySlotDiffs_updatesSubjectWithNewClassSlots() = runTest {
        val existingSubject =
            Subject(
                id = 10L,
                code = "FunProg1",
                name = "Fundamentos de Programación 1",
                color = 0xFF4CAF50.toInt(),
                courseGroup = "1º A",
                isActive = true,
                semester = 1,
            )
        val fakeDao = FakeScheduleDao(initialSubjects = listOf(SubjectWithSlots(existingSubject, emptyList())))
        val repository = ImportRepository(dao = fakeDao)

        val remoteSlot =
            JsonFlatSlot(
                grupo = "Grado 1.-A Bilingüe",
                cuatrimestre = "1C",
                dia = "Miercoles",
                horaInicio = "9:00",
                horaFin = "11:50",
                asignatura = "FunProg1",
                tipo = "Clase de laboratorio",
                aula = "A1.1",
                profesor = "Prof. Serrano",
                grupoPracticas = "A1",
            )
        val remoteSlots = listOf(remoteSlot, remoteSlot.copy(grupo = "Grado 1.-B Bilingüe"))
        val diffs =
            ScheduleDiffChecker.evaluateRemoteSchedule(
                    listOf(SubjectWithSlots(existingSubject, emptyList())),
                    remoteSlots,
                    currentSemester = 1,
                )
                .diffs

        repository.applySlotDiffs(diffs = diffs, remoteSlots = remoteSlots, semester = 1)

        assertEquals(1, fakeDao.upsertedSubjects.size)
        val (upsertedSubject, newSlots) = fakeDao.upsertedSubjects[0]
        assertEquals(10L, upsertedSubject.id)
        assertEquals("FunProg1", upsertedSubject.code)
        assertEquals(1, newSlots.size)
        val slot = newSlots[0]
        assertEquals(java.time.DayOfWeek.WEDNESDAY, slot.dayOfWeek)
        assertEquals(java.time.LocalTime.of(9, 0), slot.startTime)
        assertEquals(java.time.LocalTime.of(11, 50), slot.endTime)
        assertEquals("A1.1", slot.classroom)
        assertEquals("Prof. Serrano", slot.professor)
        assertEquals(EntryType.LAB, slot.entryType)
        assertEquals("A1", slot.labGroupName)

        val preview = requireNotNull(diffs.single().newSlot)
        assertEquals(preview.dayOfWeek, slot.dayOfWeek)
        assertEquals(preview.startTime, slot.startTime)
        assertEquals(preview.endTime, slot.endTime)
        assertEquals(preview.entryType, slot.entryType)
    }

    @Test
    fun applySlotDiffs_respectsSelectedSubjectKeysAndPreservesIsIgnored() = runTest {
        val ignoredSlot =
            ClassSlot(
                id = 100L,
                subjectId = 10L,
                dayOfWeek = java.time.DayOfWeek.TUESDAY,
                startTime = java.time.LocalTime.of(10, 0),
                endTime = java.time.LocalTime.of(11, 30),
                entryType = com.marcoslorcar.clementime.data.EntryType.THEORY,
                isIgnored = true,
            )
        val subj1 =
            Subject(
                id = 10L,
                code = "FunProg1",
                name = "Fundamentos de Programación 1",
                color = 0xFF4CAF50.toInt(),
                isActive = true,
                semester = 1,
            )
        val subj2 =
            Subject(
                id = 20L,
                code = "Cálculo",
                name = "Cálculo",
                color = 0xFF2196F3.toInt(),
                isActive = true,
                semester = 1,
            )
        val fakeDao =
            FakeScheduleDao(
                initialSubjects =
                    listOf(
                        SubjectWithSlots(subj1, listOf(ignoredSlot)),
                        SubjectWithSlots(subj2, emptyList()),
                    )
            )
        val repository = ImportRepository(dao = fakeDao)

        val diffs =
            listOf(
                com.marcoslorcar.clementime.utils.SlotDiff(
                    subjectCode = "FunProg1",
                    subjectName = "Fundamentos de Programación 1",
                    changeType = com.marcoslorcar.clementime.utils.DiffType.MODIFIED,
                    subjectKey = "FUNPROG1__",
                ),
                com.marcoslorcar.clementime.utils.SlotDiff(
                    subjectCode = "Cálculo",
                    subjectName = "Cálculo",
                    changeType = com.marcoslorcar.clementime.utils.DiffType.MODIFIED,
                    subjectKey = "CALCULO__",
                ),
            )

        val remoteSlots =
            listOf(
                com.marcoslorcar.clementime.data.importing.model.JsonFlatSlot(
                    grupo = "1A",
                    cuatrimestre = "1C",
                    dia = "Martes",
                    horaInicio = "10:00",
                    horaFin = "11:30",
                    codigo = "FunProg1",
                    asignatura = "Fundamentos de Programación 1",
                    tipo = "teoría",
                    aula = "A1.1",
                ),
                com.marcoslorcar.clementime.data.importing.model.JsonFlatSlot(
                    grupo = "1A",
                    cuatrimestre = "1C",
                    dia = "Viernes",
                    horaInicio = "10:00",
                    horaFin = "11:30",
                    codigo = "Cálculo",
                    asignatura = "Cálculo",
                    tipo = "teoría",
                    aula = "B2.2",
                ),
            )

        // Only apply FunProg1; leave Cálculo untouched
        val applied =
            repository.applySlotDiffs(
                diffs = diffs,
                remoteSlots = remoteSlots,
                semester = 1,
                selectedSubjectKeys = setOf("FUNPROG1__"),
            )

        assertEquals(1, applied)
        assertEquals(1, fakeDao.upsertedSubjects.size)
        val (upserted, slots) = fakeDao.upsertedSubjects.single()
        assertEquals("FunProg1", upserted.code)
        assertEquals(1, slots.size)
        assertEquals(true, slots.single().isIgnored)
    }

    @Test
    fun cacheMetadata_deserializesLegacyEntriesWithoutFacultyFields() {
        val legacyJson =
            """
            {
              "entries": [
                {
                  "id": "1C",
                  "title": "1st Semester",
                  "description": "ESI 1C",
                  "remotePath": "https://example.com/1C.json",
                  "lastUsed": 1700000000000,
                  "hash": "abc123",
                  "updatedTime": "2026-01-01"
                }
              ]
            }
            """
                .trimIndent()
        val parser = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
        }
        val decoded = parser.decodeFromString<RemoteCacheList>(legacyJson)
        assertEquals(1, decoded.entries.size)
        val entry = decoded.entries.single()
        assertEquals("1C", entry.id)
        assertNull(entry.universityId)
        assertNull(entry.facultyId)
        assertNull(entry.fcmTopicPrefix)
        assertNull(entry.termId)
    }

    @Test
    fun cacheMetadata_roundTripsWithFacultyMetadata() {
        val parser = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
            encodeDefaults = true
        }
        val list =
            RemoteCacheList(
                entries =
                    listOf(
                        CacheMetadata(
                            id = "uclm_esi_1C",
                            title = "1st Semester",
                            description = "ESI 1C",
                            remotePath = "https://example.com/1C.json",
                            lastUsed = 1700000000000L,
                            hash = "hash123",
                            updatedTime = "2026-09-01",
                            universityId = "uclm",
                            universityName = "UCLM",
                            facultyId = "esi",
                            facultyName = "Escuela Superior de Informática (ESI)",
                            fcmTopicPrefix = "uclm_esi",
                            termId = "1C",
                        )
                    )
            )
        val encoded = parser.encodeToString(list)
        val decoded = parser.decodeFromString<RemoteCacheList>(encoded)
        assertEquals(list, decoded)
    }

    @Test
    fun getCachedRemoteSlotsForSemester_returnsEmptyWhenContextIsNull() = runTest {
        val repository = ImportRepository(dao = FakeScheduleDao())
        val slots =
            repository.getCachedRemoteSlotsForSemester(
                context = null,
                semester = 1,
                universityId = "uclm",
                facultyId = "esi",
            )
        assertTrue(slots.isEmpty())
    }

    @Test
    fun fetchRemoteCatalog_retriesFallbackBaseAndWrapsLegacyIndex() = runTest {
        val customBase = "https://example.test/schedules"
        val fallbackBase = SettingsRepository.FALLBACK_GITHUB_REPO_BASE_URL.trimEnd('/')
        val term = RemoteScheduleSummary(id = "2C", title = "Second period", path = "2C.json", hash = "hash")
        val requestedUrls = mutableListOf<String>()
        val api =
            FakeGitHubScheduleApiService(
                onCatalog = { url ->
                    requestedUrls.add(url)
                    Response.error(404, "".toResponseBody())
                },
                onIndex = { url ->
                    requestedUrls.add(url)
                    if (url == "$fallbackBase/schedules_index.json") {
                        Response.success(listOf(term))
                    } else {
                        Response.error(404, "".toResponseBody())
                    }
                },
            )
        val repository = ImportRepository(dao = FakeScheduleDao(), apiService = api)

        val (effectiveBaseUrl, catalog, isLegacyFallback) = repository.fetchRemoteCatalog(customBase).getOrThrow()

        assertEquals(SettingsRepository.FALLBACK_GITHUB_REPO_BASE_URL, effectiveBaseUrl)
        assertTrue(isLegacyFallback)
        val university = catalog.universities.single()
        assertEquals(SettingsRepository.LEGACY_FALLBACK_UNIVERSITY_ID, university.id)
        val faculty = university.faculties.single()
        assertEquals(SettingsRepository.LEGACY_FALLBACK_FACULTY_ID, faculty.id)
        assertEquals(term, faculty.terms.single().toRemoteSummary())
        assertEquals(
            listOf(
                "$customBase/schedules_catalog.json",
                "$customBase/schedules_index.json",
                "$fallbackBase/schedules_catalog.json",
                "$fallbackBase/schedules_index.json",
            ),
            requestedUrls,
        )
    }

    @Test
    fun applySlotDiffs_doesNotDownloadWrongSemesterWhenTargetSummaryMissing() = runTest {
        val subject =
            Subject(
                id = 10L,
                code = "OPT3",
                name = "Optativa III",
                color = 0xFF4CAF50.toInt(),
                isActive = true,
                semester = 3,
            )
        val fakeDao = FakeScheduleDao(initialSubjects = listOf(SubjectWithSlots(subject, emptyList())))
        var rawFetchCount = 0
        val fakeApi =
            FakeGitHubScheduleApiService(
                onCatalog = {
                    Response.success(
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
                                                    terms =
                                                        listOf(
                                                            TermCatalogEntry(
                                                                id = "1C",
                                                                name = "1C",
                                                                path = "1C.json",
                                                                hash = "h1",
                                                            )
                                                        ),
                                                )
                                            ),
                                    )
                                )
                        )
                    )
                },
                onIndex = { Response.success(emptyList()) },
                onRaw = {
                    rawFetchCount++
                    Response.success("[]".toResponseBody())
                },
            )
        val repository = ImportRepository(dao = fakeDao, apiService = fakeApi)
        val diffs =
            listOf(
                com.marcoslorcar.clementime.utils.SlotDiff(
                    subjectCode = "OPT3",
                    subjectName = "Optativa III",
                    changeType = com.marcoslorcar.clementime.utils.DiffType.MODIFIED,
                )
            )

        val applied =
            repository.applySlotDiffs(
                diffs = diffs,
                remoteSlots = emptyList(),
                semester = 3,
                facultyId = "esi",
                universityId = "uclm",
            )

        assertEquals(0, applied)
        assertEquals(0, rawFetchCount)
    }

    @Test
    fun cacheRemoteSlotsInDir_retainsAll8AcademicPeriodsAndEvictsBeyondCap() = runTest {
        val tempDir = java.nio.file.Files.createTempDirectory("clementime_cache_test").toFile()
        try {
            val cache = RemoteScheduleCache(Json)
            val totalEntries = RemoteScheduleCache.MAX_CACHED_REMOTE_SCHEDULES + 2
            for (i in 1..totalEntries) {
                val termCode = "${i}P"
                val rawJson =
                    """[{"cuatrimestre":"$termCode","dia":"Lunes","hora_inicio":"09:00","hora_fin":"10:00","asignatura":"Sub $i","codigo":"S$i","tipo":"teoría","grupo":"1A"}]"""
                cache.cacheRemoteSlotsInDir(
                    cacheDir = tempDir,
                    fileId = "uni_fac_$termCode",
                    title = "Period $i",
                    description = null,
                    remotePath = "https://example.com/$termCode.json",
                    rawJson = rawJson,
                    universityId = "uni",
                    facultyId = "fac",
                    termId = termCode,
                    nowMillis = 1000L * i,
                )
            }

            val metadata = cache.readCacheMetadataInDir(tempDir)
            assertEquals(RemoteScheduleCache.MAX_CACHED_REMOTE_SCHEDULES, metadata.size)
            // Periods 3..14 remain, while oldest two (1, 2) were evicted
            assertTrue(metadata.none { it.id == "uni_fac_1P" || it.id == "uni_fac_2P" })
            assertTrue(metadata.any { it.id == "uni_fac_8P" })
            assertTrue(
                RemoteScheduleCache.MAX_CACHED_REMOTE_SCHEDULES >
                    com.marcoslorcar.clementime.data.PeriodConfig.MAX_PERIOD_COUNT
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun cacheDownloadedScheduleInDir_writesScopedKeyAndRoundTripsLookup() = runTest {
        val tempDir = java.nio.file.Files.createTempDirectory("clementime_downloaded_scoped_test").toFile()
        try {
            val cache = RemoteScheduleCache(Json)
            val rawJson =
                """[{"cuatrimestre":"1C","dia":"Lunes","hora_inicio":"09:00","hora_fin":"10:30","asignatura":"Sistemas Operativos","codigo":"SO","tipo":"teoría","grupo":"1A"}]"""
            val download =
                RemoteScheduleFetcher.FlatScheduleDownload(
                    summary =
                        RemoteScheduleSummary(
                            id = "1C",
                            title = "1st Semester",
                            description = "ESI 1C",
                            path = "uclm/esi/1C.json",
                            hash = rawJson.sha256(),
                            updatedTime = "2026-09-01T10:00:00Z",
                        ),
                    url = "https://example.test/dist/uclm/esi/1C.json",
                    rawJson = rawJson,
                    slots = Json.decodeFromString(rawJson),
                )

            cache.cacheDownloadedScheduleInDir(
                cacheDir = tempDir,
                download = download,
                semester = 1,
                periodType = com.marcoslorcar.clementime.data.PeriodType.SEMESTERS,
                universityId = "uclm",
                facultyId = "esi",
                nowMillis = 12345L,
            )

            val metadata = cache.readCacheMetadataInDir(tempDir).single()
            assertEquals("uclm_esi_1C", metadata.id)
            assertEquals("1st Semester", metadata.title)
            assertEquals("ESI 1C", metadata.description)
            assertEquals("https://example.test/dist/uclm/esi/1C.json", metadata.remotePath)
            assertEquals("2026-09-01T10:00:00Z", metadata.updatedTime)
            assertEquals("uclm", metadata.universityId)
            assertEquals("esi", metadata.facultyId)
            assertEquals("1C", metadata.termId)
            assertEquals(rawJson.sha256(), metadata.hash)
            assertEquals(12345L, metadata.lastUsed)
            assertTrue(java.io.File(tempDir, "cache_uclm_esi_1C.json").exists())

            val cachedSlots =
                cache.getCachedRemoteSlotsForSemesterInDir(
                    cacheDir = tempDir,
                    semester = 1,
                    universityId = "uclm",
                    facultyId = "esi",
                    periodType = com.marcoslorcar.clementime.data.PeriodType.SEMESTERS,
                )
            assertEquals(1, cachedSlots.size)
            assertEquals("SO", cachedSlots.single().codigo)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun cacheDownloadedScheduleInDir_fallsBackToUnscopedKeyAndNullIdsWhenIdentifiersBlank() = runTest {
        val tempDir = java.nio.file.Files.createTempDirectory("clementime_downloaded_blank_ids_test").toFile()
        try {
            val cache = RemoteScheduleCache(Json)
            val rawJson =
                """[{"cuatrimestre":"2C","dia":"Martes","hora_inicio":"10:00","hora_fin":"11:30","asignatura":"Redes","codigo":"RED","tipo":"teoría","grupo":"2A"}]"""
            val download =
                RemoteScheduleFetcher.FlatScheduleDownload(
                    summary =
                        RemoteScheduleSummary(
                            id = "2C",
                            title = "2nd Semester",
                            path = "2C.json",
                            hash = rawJson.sha256(),
                        ),
                    url = "https://example.test/dist/2C.json",
                    rawJson = rawJson,
                    slots = Json.decodeFromString(rawJson),
                )

            cache.cacheDownloadedScheduleInDir(
                cacheDir = tempDir,
                download = download,
                semester = 2,
                universityId = "   ",
                facultyId = "esi",
                nowMillis = 2000L,
            )

            val partialMetadata = cache.readCacheMetadataInDir(tempDir).single()
            assertEquals("2C", partialMetadata.id)
            assertNull(partialMetadata.universityId)
            assertEquals("esi", partialMetadata.facultyId)
            assertEquals("2C", partialMetadata.termId)
            assertTrue(java.io.File(tempDir, "cache_2C.json").exists())

            val blankDir = java.nio.file.Files.createTempDirectory("clementime_downloaded_both_blank_test").toFile()
            try {
                cache.cacheDownloadedScheduleInDir(
                    cacheDir = blankDir,
                    download = download,
                    semester = 2,
                    universityId = "",
                    facultyId = "  ",
                    nowMillis = 4000L,
                )
                val bothBlankMetadata = cache.readCacheMetadataInDir(blankDir).single()
                assertEquals("2C", bothBlankMetadata.id)
                assertNull(bothBlankMetadata.universityId)
                assertNull(bothBlankMetadata.facultyId)
                assertEquals("2C", bothBlankMetadata.termId)

                val cachedSlots =
                    cache.getCachedRemoteSlotsForSemesterInDir(
                        cacheDir = blankDir,
                        semester = 2,
                        universityId = null,
                        facultyId = null,
                    )
                assertEquals(1, cachedSlots.size)
                assertEquals("RED", cachedSlots.single().codigo)
            } finally {
                blankDir.deleteRecursively()
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun cacheDownloadedScheduleInDir_formatsTermCodeWhenSummaryIdIsBlankAndRoundTrips() = runTest {
        val tempDir = java.nio.file.Files.createTempDirectory("clementime_downloaded_blank_term_test").toFile()
        try {
            val cache = RemoteScheduleCache(Json)
            val rawJson =
                """[{"cuatrimestre":"3T","dia":"Miércoles","hora_inicio":"11:00","hora_fin":"12:30","asignatura":"Optativa III","codigo":"OPT3","tipo":"teoría","grupo":"1A"}]"""
            val download =
                RemoteScheduleFetcher.FlatScheduleDownload(
                    summary =
                        RemoteScheduleSummary(
                            id = "   ",
                            title = "3rd Trimester",
                            path = "uni/fac/3T.json",
                            hash = rawJson.sha256(),
                        ),
                    url = "https://example.test/dist/uni/fac/3T.json",
                    rawJson = rawJson,
                    slots = Json.decodeFromString(rawJson),
                )

            cache.cacheDownloadedScheduleInDir(
                cacheDir = tempDir,
                download = download,
                semester = 3,
                periodType = com.marcoslorcar.clementime.data.PeriodType.TRIMESTERS,
                universityId = "uni",
                facultyId = "fac",
                nowMillis = 5000L,
            )

            val metadata = cache.readCacheMetadataInDir(tempDir).single()
            assertEquals("uni_fac_3T", metadata.id)
            assertEquals("3T", metadata.termId)
            assertEquals("uni", metadata.universityId)
            assertEquals("fac", metadata.facultyId)
            assertTrue(java.io.File(tempDir, "cache_uni_fac_3T.json").exists())

            val cachedSlots =
                cache.getCachedRemoteSlotsForSemesterInDir(
                    cacheDir = tempDir,
                    semester = 3,
                    universityId = "uni",
                    facultyId = "fac",
                    periodType = com.marcoslorcar.clementime.data.PeriodType.TRIMESTERS,
                )
            assertEquals(1, cachedSlots.size)
            assertEquals("OPT3", cachedSlots.single().codigo)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun getCachedRemoteSlotsForSemesterInDir_resolvesTrimesterAndCustomTermCodesWithoutMetadata() = runTest {
        val tempDir = java.nio.file.Files.createTempDirectory("clementime_term_cache_test").toFile()
        try {
            val cache = RemoteScheduleCache(Json)
            val trimesterJson =
                """[{"cuatrimestre":"3T","dia":"Miércoles","hora_inicio":"10:00","hora_fin":"11:30","asignatura":"Optativa III","codigo":"OPT3","tipo":"teoría","grupo":"1A"}]"""
            java.io.File(tempDir, "cache_uni_fac_3T.json").writeText(trimesterJson)

            val slots =
                cache.getCachedRemoteSlotsForSemesterInDir(
                    cacheDir = tempDir,
                    semester = 3,
                    universityId = "uni",
                    facultyId = "fac",
                    periodType = com.marcoslorcar.clementime.data.PeriodType.TRIMESTERS,
                )
            assertEquals(1, slots.size)
            assertEquals("OPT3", slots.single().codigo)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun resolveScheduleUrl_supportsFlatAndNestedFacultyPaths() {
        val repository = ImportRepository(dao = FakeScheduleDao())

        assertEquals(
            "https://raw.githubusercontent.com/MarcosLorCar/ClemenTime/master/schedules/dist/1C.json",
            repository.resolveScheduleUrl(
                "https://github.com/MarcosLorCar/ClemenTime/tree/master/schedules/dist",
                "1C.json",
            ),
        )
        assertEquals(
            "https://raw.githubusercontent.com/MarcosLorCar/ClemenTime/master/schedules/dist/uclm/esii/1C.json",
            repository.resolveScheduleUrl(
                "https://raw.githubusercontent.com/MarcosLorCar/ClemenTime/master/schedules/dist/schedules_catalog.json",
                "uclm/esii/1C.json",
            ),
        )
        assertEquals(
            "https://example.test/dist/uclm/esii/2C.json",
            repository.resolveScheduleUrl(
                "https://example.test/dist/",
                "/uclm/esii/2C.json",
            ),
        )
    }

    @Test
    fun downloadFlatScheduleVerified_retriesOnHashMismatchForNestedPathAndSucceeds() = runTest {
        val staleJson =
            """[{"cuatrimestre":"1C","dia":"Lunes","hora_inicio":"08:30","hora_fin":"10:00","asignatura":"Old","codigo":"SO","tipo":"teoría","grupo":"1A"}]"""
        val freshJson =
            """[{"cuatrimestre":"1C","dia":"Martes","hora_inicio":"10:00","hora_fin":"11:30","asignatura":"Fresh","codigo":"SO","tipo":"teoría","grupo":"1A"}]"""
        val expectedHash = freshJson.sha256()
        val requestedUrls = mutableListOf<String>()

        val fakeApi =
            FakeGitHubScheduleApiService(
                onRaw = { url ->
                    requestedUrls.add(url)
                    val body = if (requestedUrls.size == 1) staleJson else freshJson
                    Response.success(body.toResponseBody())
                }
            )

        val repository = ImportRepository(dao = FakeScheduleDao(), apiService = fakeApi)
        val summary =
            RemoteScheduleSummary(
                id = "1C",
                title = "Primer Cuatrimestre",
                path = "uclm/esii/1C.json",
                hash = expectedHash,
            )

        val result = repository.downloadFlatScheduleVerified("https://example.test/dist", summary)
        assertTrue(result.isSuccess)
        val download = result.getOrThrow()
        assertEquals("https://example.test/dist/uclm/esii/1C.json", download.url)
        assertEquals("Fresh", download.slots.single().asignatura)
        assertEquals(2, requestedUrls.size)
        assertEquals("https://example.test/dist/uclm/esii/1C.json?v=$expectedHash", requestedUrls[0])
        assertTrue(requestedUrls[1].startsWith("https://example.test/dist/uclm/esii/1C.json?v=$expectedHash&cb="))
    }

    @Test
    fun performSync_doesNotAdvanceLastKnownHashOnPersistentHashMismatch() = runTest {
        val staleJson =
            """[{"cuatrimestre":"1C","dia":"Lunes","hora_inicio":"08:30","hora_fin":"10:00","asignatura":"Sistemas Operativos","codigo":"SO","tipo":"teoría","grupo":"1A"}]"""
        val expectedHash = "0000000000000000000000000000000000000000000000000000000000000000"

        val existingSubject =
            Subject(
                id = 1L,
                code = "SO",
                name = "Sistemas Operativos",
                color = 0xFF4CAF50.toInt(),
                courseGroup = "1A",
                isActive = true,
                semester = 1,
            )
        val existingSlot =
            ClassSlot(
                id = 10L,
                subjectId = 1L,
                dayOfWeek = java.time.DayOfWeek.MONDAY,
                startTime = java.time.LocalTime.of(8, 30),
                endTime = java.time.LocalTime.of(10, 0),
                entryType = EntryType.THEORY,
            )
        val fakeDao = FakeScheduleDao(listOf(SubjectWithSlots(existingSubject, listOf(existingSlot))))

        val fakeSettings = inMemorySettingsRepository {
            setSelectedFaculty("uclm", "esii")
            setGithubRepoBaseUrl("https://example.test/dist")
            setCurrentSemester(1)
            setLastKnownScheduleHash(1, "old-hash")
        }

        val fakeApi =
            FakeGitHubScheduleApiService(
                onCatalog = {
                    Response.success(
                        ScheduleCatalog(
                            universities =
                                listOf(
                                    UniversityCatalogEntry(
                                        id = "uclm",
                                        name = "UCLM",
                                        faculties =
                                            listOf(
                                                FacultyCatalogEntry(
                                                    id = "esii",
                                                    name = "ESII",
                                                    terms =
                                                        listOf(
                                                            TermCatalogEntry(
                                                                id = "1C",
                                                                name = "1C",
                                                                path = "uclm/esii/1C.json",
                                                                hash = expectedHash,
                                                            )
                                                        ),
                                                )
                                            ),
                                    )
                                )
                        )
                    )
                },
                onIndex = { Response.error(404, "".toResponseBody()) },
                onRaw = { Response.success(staleJson.toResponseBody()) },
            )

        val repository = ImportRepository(dao = fakeDao, apiService = fakeApi)
        val syncResult =
            com.marcoslorcar.clementime.worker.ScheduleUpdateWorker.performSync(
                context = null,
                settingsRepository = fakeSettings,
                importRepository = repository,
                apiService = fakeApi,
            )

        assertTrue(syncResult.hasTransientMismatch)
        assertTrue(syncResult.diffs.isEmpty())
        assertEquals(
            "lastKnownScheduleHash must not advance on hash mismatch",
            "old-hash",
            fakeSettings.getLastKnownScheduleHashFlow(1).first(),
        )
    }

    @Test
    fun applySlotDiffs_archivesDiscontinuedSubjectWithoutDeletingSlotsOrNotes() = runTest {
        val oldSubject =
            Subject(
                id = 10L,
                code = "OldProg1",
                name = "Programación Antigua",
                color = 0xFF4CAF50.toInt(),
                courseGroup = "1A",
                isActive = true,
                notes = "Apuntes del examen final",
                semester = 1,
            )
        val existingSlot =
            ClassSlot(
                id = 100L,
                subjectId = 10L,
                dayOfWeek = java.time.DayOfWeek.MONDAY,
                startTime = java.time.LocalTime.of(8, 30),
                endTime = java.time.LocalTime.of(10, 0),
                entryType = EntryType.THEORY,
            )
        val fakeDao = FakeScheduleDao(listOf(SubjectWithSlots(oldSubject, listOf(existingSlot))))
        val repository = ImportRepository(dao = fakeDao)

        val newSyllabusSlots =
            listOf(
                JsonFlatSlot(
                    grupo = "1A",
                    cuatrimestre = "1C",
                    dia = "Martes",
                    horaInicio = "10:00",
                    horaFin = "11:30",
                    codigo = "NewProg1",
                    asignatura = "Programación Moderna I",
                    tipo = "teoría",
                    aula = "A2.1",
                )
            )

        val diffs =
            ScheduleDiffChecker.evaluateRemoteSchedule(
                    existingSubjects = listOf(SubjectWithSlots(oldSubject, listOf(existingSlot))),
                    remoteSlots = newSyllabusSlots,
                    currentSemester = 1,
                )
                .diffs
        assertEquals(1, diffs.size)
        assertTrue(diffs.single().isSubjectMissingUpstream)

        val applied =
            repository.applySlotDiffs(
                diffs = diffs,
                remoteSlots = newSyllabusSlots,
                semester = 1,
            )

        assertEquals(1, applied)
        assertEquals(false, fakeDao.updatedActiveStatus[10L])
        assertTrue("Slots must not be wiped when archiving a discontinued subject", fakeDao.upsertedSubjects.isEmpty())
        assertEquals(1, fakeDao.slots.size)
        assertEquals("Apuntes del examen final", fakeDao.subjects.single().notes)
        assertTrue("No active subjects remain in semester 1", repository.getExistingActiveSubjects(1).isEmpty())
    }

    @Test
    fun applySlotDiffs_doesNotArchiveWhenDiffNotFlaggedMissingOrSemesterRemoteIsEmpty() = runTest {
        val existingSubject =
            Subject(
                id = 10L,
                code = "FunProg1",
                name = "Fundamentos de Programación 1",
                color = 0xFF4CAF50.toInt(),
                courseGroup = "1A",
                isActive = true,
                semester = 1,
            )
        val existingSlot =
            ClassSlot(
                id = 100L,
                subjectId = 10L,
                dayOfWeek = java.time.DayOfWeek.MONDAY,
                startTime = java.time.LocalTime.of(8, 30),
                endTime = java.time.LocalTime.of(10, 0),
                entryType = EntryType.THEORY,
            )
        val fakeDao = FakeScheduleDao(listOf(SubjectWithSlots(existingSubject, listOf(existingSlot))))
        val repository = ImportRepository(dao = fakeDao)

        // 1) A non-discontinued diff whose subject unexpectedly fails to match must NOT deactivate it.
        val unexpectedMismatchDiff =
            listOf(
                com.marcoslorcar.clementime.utils.SlotDiff(
                    subjectCode = "FunProg1",
                    subjectName = "Fundamentos de Programación 1",
                    changeType = com.marcoslorcar.clementime.utils.DiffType.MODIFIED,
                    subjectKey = ScheduleDiffChecker.subjectKey("FunProg1", "Fundamentos de Programación 1", "1A"),
                    isSubjectMissingUpstream = false,
                )
            )
        val otherSubjectRemote =
            listOf(
                JsonFlatSlot(
                    grupo = "1A",
                    cuatrimestre = "1C",
                    dia = "Martes",
                    horaInicio = "10:00",
                    horaFin = "11:30",
                    codigo = "OtherSubj",
                    asignatura = "Otra Asignatura",
                    tipo = "teoría",
                )
            )
        assertEquals(0, repository.applySlotDiffs(unexpectedMismatchDiff, otherSubjectRemote, semester = 1))
        assertTrue(fakeDao.updatedActiveStatus.isEmpty())

        // 2) Even if flagged missing upstream, a remote payload with zero slots for the target semester must NOT
        // archive.
        val flaggedMissingDiff =
            listOf(
                unexpectedMismatchDiff
                    .single()
                    .copy(
                        changeType = com.marcoslorcar.clementime.utils.DiffType.REMOVED,
                        isSubjectMissingUpstream = true,
                    )
            )
        val wrongSemesterRemote = listOf(otherSubjectRemote.single().copy(cuatrimestre = "2C"))
        assertEquals(0, repository.applySlotDiffs(flaggedMissingDiff, wrongSemesterRemote, semester = 1))
        assertTrue(fakeDao.updatedActiveStatus.isEmpty())
    }

    @Test
    fun importSubjects_fitsScheduleHoursToMinAndMaxOfActiveSlots() = runTest {
        val fakeDao = FakeScheduleDao()
        val settings = inMemorySettingsRepository {
            setDayStartTime(8, 30)
            setDayEndTime(21, 30)
        }
        val repository = ImportRepository(dao = fakeDao, settingsRepository = settings)

        val albaceteSubject =
            JsonSubject(
                code = "TC",
                name = "Tecnología de Computadores",
                semester = 1,
                theorySlots =
                    listOf(
                        com.marcoslorcar.clementime.data.importing.model.JsonTimeSlot(
                            dayOfWeek = "MONDAY",
                            startTime = "08:15",
                            endTime = "09:45",
                        ),
                        com.marcoslorcar.clementime.data.importing.model.JsonTimeSlot(
                            dayOfWeek = "TUESDAY",
                            startTime = "17:30",
                            endTime = "19:00",
                        ),
                    ),
            )

        repository.importSubjects(listOf(SelectedSubject(albaceteSubject, "1º A")))

        assertEquals(8, settings.dayStartHourFlow.first())
        assertEquals(15, settings.dayStartMinuteFlow.first())
        assertEquals(19, settings.dayEndHourFlow.first())
        assertEquals(0, settings.dayEndMinuteFlow.first())

        // Importing a later evening class expands endTime to 22:00 while keeping 08:15 startTime.
        val eveningSubject =
            JsonSubject(
                code = "EVE",
                name = "Evening Seminar",
                semester = 1,
                theorySlots =
                    listOf(
                        com.marcoslorcar.clementime.data.importing.model.JsonTimeSlot(
                            dayOfWeek = "WEDNESDAY",
                            startTime = "20:00",
                            endTime = "22:00",
                        )
                    ),
            )
        repository.importSubjects(listOf(SelectedSubject(eveningSubject, "1º A")))

        assertEquals(8, settings.dayStartHourFlow.first())
        assertEquals(15, settings.dayStartMinuteFlow.first())
        assertEquals(22, settings.dayEndHourFlow.first())
        assertEquals(0, settings.dayEndMinuteFlow.first())
        assertEquals(2, fakeDao.getActiveVisibleSlotTimeBoundsCalls)
        // Timetable import uses the one-shot getAllSubjects query instead of loading slots via Flow.
        assertEquals(0, fakeDao.getAllSubjectsWithSlotsCalls)
        assertEquals(2, fakeDao.getAllSubjectsCalls)
    }

    @Test
    fun applySlotDiffs_fitsScheduleHoursWhenUpdatedSlotChangesBounds() = runTest {
        val existingSubject =
            Subject(
                id = 11L,
                code = "TC",
                name = "Tecnología de Computadores",
                color = 0xFF4CAF50.toInt(),
                courseGroup = "1º A",
                isActive = true,
                semester = 1,
            )
        val fakeDao = FakeScheduleDao(listOf(SubjectWithSlots(existingSubject, emptyList())))
        val settings = inMemorySettingsRepository {
            setDayStartTime(8, 30)
            setDayEndTime(21, 30)
        }
        val repository = ImportRepository(dao = fakeDao, settingsRepository = settings)

        val diff =
            listOf(
                com.marcoslorcar.clementime.utils.SlotDiff(
                    subjectCode = "TC",
                    subjectName = "Tecnología de Computadores",
                    changeType = com.marcoslorcar.clementime.utils.DiffType.MODIFIED,
                    subjectKey = ScheduleDiffChecker.subjectKey("TC", "Tecnología de Computadores", "1º A"),
                )
            )
        val remoteSlots =
            listOf(
                JsonFlatSlot(
                    grupo = "1º A",
                    cuatrimestre = "1C",
                    dia = "Lunes",
                    horaInicio = "08:00",
                    horaFin = "09:30",
                    codigo = "TC",
                    asignatura = "Tecnología de Computadores",
                    tipo = "Teoría",
                )
            )

        assertEquals(1, repository.applySlotDiffs(diff, remoteSlots, semester = 1))
        assertEquals(8, settings.dayStartHourFlow.first())
        assertEquals(0, settings.dayStartMinuteFlow.first())
        assertEquals(9, settings.dayEndHourFlow.first())
        assertEquals(30, settings.dayEndMinuteFlow.first())
        assertEquals(0, fakeDao.getAllSubjectsWithSlotsCalls)
        assertEquals(1, fakeDao.getActiveVisibleSlotTimeBoundsCalls)
    }

    @Test
    fun importSubjects_batchesMultiSubjectWritesIntoSingleTransactionAndEmission() = runTest {
        val existingSubject =
            Subject(
                id = 5L,
                code = "SO",
                name = "Sistemas Operativos",
                color = 0xFF123456.toInt(),
                isActive = true,
                notes = "Keep my notes",
                semester = 1,
            )
        val fakeDao = FakeScheduleDao(initialSubjects = listOf(SubjectWithSlots(existingSubject, emptyList())))
        val repository = ImportRepository(dao = fakeDao)

        val emissions = mutableListOf<List<SubjectWithSlots>>()
        val collectorJob =
            launch(Dispatchers.Unconfined) {
                fakeDao.getAllSubjectsWithSlots().collect { emissions.add(it) }
            }
        try {
            val selectedSubjects =
                listOf(
                    SelectedSubject(
                        JsonSubject(
                            code = "SO",
                            name = "Sistemas Operativos",
                            semester = 1,
                            theorySlots =
                                listOf(
                                    com.marcoslorcar.clementime.data.importing.model.JsonTimeSlot(
                                        dayOfWeek = "MONDAY",
                                        startTime = "09:00",
                                        endTime = "10:30",
                                    )
                                ),
                        ),
                        "1º A",
                    ),
                    SelectedSubject(
                        JsonSubject(
                            code = "ALG",
                            name = "Álgebra",
                            semester = 1,
                            theorySlots =
                                listOf(
                                    com.marcoslorcar.clementime.data.importing.model.JsonTimeSlot(
                                        dayOfWeek = "TUESDAY",
                                        startTime = "10:30",
                                        endTime = "12:00",
                                    )
                                ),
                        ),
                        "1º A",
                    ),
                    SelectedSubject(
                        JsonSubject(
                            code = "CALC",
                            name = "Cálculo",
                            semester = 1,
                            theorySlots =
                                listOf(
                                    com.marcoslorcar.clementime.data.importing.model.JsonTimeSlot(
                                        dayOfWeek = "WEDNESDAY",
                                        startTime = "12:00",
                                        endTime = "13:30",
                                    )
                                ),
                        ),
                        "1º A",
                    ),
                )

            repository.importSubjects(selectedSubjects)

            assertEquals(1, fakeDao.upsertSubjectsWithSlotsCallCount)
            assertEquals(0, fakeDao.upsertSubjectWithSlotsCallCount)
            assertEquals(3, fakeDao.upsertedSubjects.size)
            assertEquals(listOf("SO", "ALG", "CALC"), fakeDao.upsertedSubjects.map { it.first.code })
            assertEquals("Expected initial emission plus exactly one batch emission", 2, emissions.size)
            assertEquals(3, emissions.last().size)
            val updatedSo = emissions.last().single { it.subject.code == "SO" }
            assertEquals(5L, updatedSo.subject.id)
            assertEquals("Keep my notes", updatedSo.subject.notes)
            assertEquals(1, updatedSo.slots.size)
        } finally {
            collectorJob.cancel()
        }
    }

    @Test
    fun importSubjects_emptySelectionSkipsBatchWriteAndEmission() = runTest {
        val fakeDao = FakeScheduleDao()
        val repository = ImportRepository(dao = fakeDao)

        val emissions = mutableListOf<List<SubjectWithSlots>>()
        val collectorJob =
            launch(Dispatchers.Unconfined) {
                fakeDao.getAllSubjectsWithSlots().collect { emissions.add(it) }
            }
        try {
            repository.importSubjects(emptyList())

            assertEquals(0, fakeDao.upsertSubjectsWithSlotsCallCount)
            assertEquals(0, fakeDao.upsertSubjectWithSlotsCallCount)
            assertEquals(1, emissions.size)
        } finally {
            collectorJob.cancel()
        }
    }

    @Test
    fun applySlotDiffs_batchesMixedUpdatesAndDeactivationsIntoSingleTransactionAndEmission() = runTest {
        val ignoredSlot =
            ClassSlot(
                id = 100L,
                subjectId = 10L,
                dayOfWeek = java.time.DayOfWeek.MONDAY,
                startTime = java.time.LocalTime.of(9, 0),
                endTime = java.time.LocalTime.of(10, 30),
                entryType = EntryType.THEORY,
                isIgnored = true,
            )
        val subj1 =
            Subject(
                id = 10L,
                code = "SO",
                name = "Sistemas Operativos",
                color = 0xFF4CAF50.toInt(),
                courseGroup = "1A",
                isActive = true,
                semester = 1,
            )
        val subj2 =
            Subject(
                id = 20L,
                code = "ALG",
                name = "Álgebra",
                color = 0xFF2196F3.toInt(),
                courseGroup = "1A",
                isActive = true,
                semester = 1,
            )
        val archivedSubject =
            Subject(
                id = 30L,
                code = "OLD",
                name = "Asignatura Antigua",
                color = 0xFFFF9800.toInt(),
                courseGroup = "1A",
                isActive = true,
                notes = "Keep archived notes",
                semester = 1,
            )
        val archivedSlot =
            ClassSlot(
                id = 300L,
                subjectId = 30L,
                dayOfWeek = java.time.DayOfWeek.FRIDAY,
                startTime = java.time.LocalTime.of(12, 0),
                endTime = java.time.LocalTime.of(13, 30),
                entryType = EntryType.THEORY,
            )
        val fakeDao =
            FakeScheduleDao(
                initialSubjects =
                    listOf(
                        SubjectWithSlots(subj1, listOf(ignoredSlot)),
                        SubjectWithSlots(subj2, emptyList()),
                        SubjectWithSlots(archivedSubject, listOf(archivedSlot)),
                    )
            )
        val repository = ImportRepository(dao = fakeDao)

        val remoteSlots =
            listOf(
                JsonFlatSlot(
                    grupo = "1A",
                    cuatrimestre = "1C",
                    dia = "Lunes",
                    horaInicio = "09:00",
                    horaFin = "10:30",
                    codigo = "SO",
                    asignatura = "Sistemas Operativos",
                    tipo = "teoría",
                    aula = "A1.2",
                ),
                JsonFlatSlot(
                    grupo = "1A",
                    cuatrimestre = "1C",
                    dia = "Martes",
                    horaInicio = "10:30",
                    horaFin = "12:00",
                    codigo = "ALG",
                    asignatura = "Álgebra",
                    tipo = "teoría",
                    aula = "B2.1",
                ),
            )
        val diffs =
            listOf(
                com.marcoslorcar.clementime.utils.SlotDiff(
                    subjectCode = "SO",
                    subjectName = "Sistemas Operativos",
                    changeType = com.marcoslorcar.clementime.utils.DiffType.MODIFIED,
                    subjectKey = ScheduleDiffChecker.subjectKey("SO", "Sistemas Operativos", "1A"),
                ),
                com.marcoslorcar.clementime.utils.SlotDiff(
                    subjectCode = "ALG",
                    subjectName = "Álgebra",
                    changeType = com.marcoslorcar.clementime.utils.DiffType.ADDED,
                    subjectKey = ScheduleDiffChecker.subjectKey("ALG", "Álgebra", "1A"),
                ),
                com.marcoslorcar.clementime.utils.SlotDiff(
                    subjectCode = "OLD",
                    subjectName = "Asignatura Antigua",
                    changeType = com.marcoslorcar.clementime.utils.DiffType.REMOVED,
                    subjectKey = ScheduleDiffChecker.subjectKey("OLD", "Asignatura Antigua", "1A"),
                    isSubjectMissingUpstream = true,
                ),
            )

        val emissions = mutableListOf<List<SubjectWithSlots>>()
        val collectorJob =
            launch(Dispatchers.Unconfined) {
                fakeDao.getAllSubjectsWithSlots().collect { emissions.add(it) }
            }
        try {
            val applied =
                repository.applySlotDiffs(
                    diffs = diffs,
                    remoteSlots = remoteSlots,
                    semester = 1,
                )

            assertEquals(3, applied)
            assertEquals(1, fakeDao.applySubjectSlotUpdatesCallCount)
            assertEquals(0, fakeDao.upsertSubjectWithSlotsCallCount)
            assertEquals(0, fakeDao.updateSubjectActiveStatusCallCount)
            assertEquals(2, fakeDao.upsertedSubjects.size)
            assertEquals(false, fakeDao.updatedActiveStatus[30L])
            assertEquals("Expected initial emission plus exactly one batch emission", 2, emissions.size)

            val finalByCode = emissions.last().associateBy { it.subject.code }
            assertEquals(true, finalByCode.getValue("SO").slots.single().isIgnored)
            assertEquals("A1.2", finalByCode.getValue("SO").slots.single().classroom)
            assertEquals("B2.1", finalByCode.getValue("ALG").slots.single().classroom)
            assertEquals(false, finalByCode.getValue("OLD").subject.isActive)
            assertEquals("Keep archived notes", finalByCode.getValue("OLD").subject.notes)
            assertEquals(1, finalByCode.getValue("OLD").slots.size)
        } finally {
            collectorJob.cancel()
        }
    }

    @Test
    fun getExistingActiveSubjects_delegatesToSqlFilteredDaoQuery() = runTest {
        val activeSem1 = Subject(id = 1L, code = "A1", name = "Active 1", color = 0, isActive = true, semester = 1)
        val inactiveSem1 = Subject(id = 2L, code = "I1", name = "Inactive 1", color = 0, isActive = false, semester = 1)
        val activeSem2 = Subject(id = 3L, code = "A2", name = "Active 2", color = 0, isActive = true, semester = 2)
        val fakeDao =
            FakeScheduleDao(
                listOf(
                    SubjectWithSlots(activeSem1, emptyList()),
                    SubjectWithSlots(inactiveSem1, emptyList()),
                    SubjectWithSlots(activeSem2, emptyList()),
                )
            )
        val repository = ImportRepository(dao = fakeDao)

        val sem1Active = repository.getExistingActiveSubjects(1)
        assertEquals(listOf(activeSem1), sem1Active.map { it.subject })
        assertEquals(1, fakeDao.getActiveSubjectsWithSlotsBySemesterCallCount)
        assertEquals(0, fakeDao.getAllSubjectsWithSlotsBySemesterCallCount)

        val grouped = repository.getAllExistingActiveSubjectsBySemester()
        assertEquals(setOf(1, 2), grouped.keys)
        assertEquals(listOf(activeSem1), grouped[1]?.map { it.subject })
        assertEquals(listOf(activeSem2), grouped[2]?.map { it.subject })
        assertEquals(1, fakeDao.getAllActiveSubjectsWithSlotsCallCount)
    }

    @Test
    fun applySlotDiffs_prefersActiveSubjectOverInactiveSubjectWithSameKeyAndFallback() = runTest {
        val inactiveKeySubj =
            Subject(
                id = 1L,
                code = "SO",
                name = "Sistemas Operativos",
                color = 0xFF4CAF50.toInt(),
                courseGroup = "1A",
                isActive = false,
                semester = 1,
            )
        val activeKeySubj = inactiveKeySubj.copy(id = 2L, isActive = true)
        val inactiveFallbackSubj =
            Subject(
                id = 3L,
                code = "ALG",
                name = "Álgebra",
                color = 0xFF2196F3.toInt(),
                courseGroup = "1A",
                isActive = false,
                semester = 1,
            )
        val activeFallbackSubj = inactiveFallbackSubj.copy(id = 4L, isActive = true)
        val fakeDao =
            FakeScheduleDao(
                initialSubjects =
                    listOf(
                        SubjectWithSlots(inactiveKeySubj, emptyList()),
                        SubjectWithSlots(activeKeySubj, emptyList()),
                        SubjectWithSlots(inactiveFallbackSubj, emptyList()),
                        SubjectWithSlots(activeFallbackSubj, emptyList()),
                    )
            )
        val repository = ImportRepository(dao = fakeDao)

        val remoteSlots =
            listOf(
                JsonFlatSlot(
                    grupo = "1A",
                    cuatrimestre = "1C",
                    dia = "Lunes",
                    horaInicio = "09:00",
                    horaFin = "10:30",
                    codigo = "SO",
                    asignatura = "Sistemas Operativos",
                    tipo = "Teoría",
                    aula = "A1.1",
                ),
                JsonFlatSlot(
                    grupo = "1A",
                    cuatrimestre = "1C",
                    dia = "Martes",
                    horaInicio = "10:30",
                    horaFin = "12:00",
                    codigo = "ALG",
                    asignatura = "Álgebra",
                    tipo = "Teoría",
                    aula = "B2.2",
                ),
            )
        val diffs =
            listOf(
                com.marcoslorcar.clementime.utils.SlotDiff(
                    subjectCode = "SO",
                    subjectName = "Sistemas Operativos",
                    changeType = com.marcoslorcar.clementime.utils.DiffType.MODIFIED,
                    subjectKey = ScheduleDiffChecker.subjectKey("SO", "Sistemas Operativos", "1A"),
                ),
                com.marcoslorcar.clementime.utils.SlotDiff(
                    subjectCode = "ALG",
                    subjectName = "Álgebra",
                    changeType = com.marcoslorcar.clementime.utils.DiffType.MODIFIED,
                    subjectKey = "",
                ),
            )

        val applied = repository.applySlotDiffs(diffs = diffs, remoteSlots = remoteSlots, semester = 1)

        assertEquals(2, applied)
        assertEquals(listOf(2L, 4L), fakeDao.upsertedSubjects.map { it.first.id })
    }

    @Test
    fun applySlotDiffs_fallbackCodeVsNamePicksEarlierPrioritySubject() = runTest {
        val earlierNameMatch =
            Subject(
                id = 10L,
                code = "OTHER",
                name = "Cálculo Avanzado",
                color = 0xFF4CAF50.toInt(),
                courseGroup = "1A",
                isActive = true,
                semester = 1,
            )
        val laterCodeMatch =
            Subject(
                id = 20L,
                code = "CALC",
                name = "Otra Materia",
                color = 0xFF2196F3.toInt(),
                courseGroup = "1A",
                isActive = true,
                semester = 1,
            )
        val inactiveNameMatch =
            Subject(
                id = 30L,
                code = "OLD",
                name = "Física",
                color = 0xFFFF9800.toInt(),
                courseGroup = "1A",
                isActive = false,
                semester = 1,
            )
        val activeCodeMatch =
            Subject(
                id = 40L,
                code = "FIS",
                name = "Mecánica",
                color = 0xFF9C27B0.toInt(),
                courseGroup = "1A",
                isActive = true,
                semester = 1,
            )
        val fakeDao =
            FakeScheduleDao(
                initialSubjects =
                    listOf(
                        SubjectWithSlots(inactiveNameMatch, emptyList()),
                        SubjectWithSlots(earlierNameMatch, emptyList()),
                        SubjectWithSlots(laterCodeMatch, emptyList()),
                        SubjectWithSlots(activeCodeMatch, emptyList()),
                    )
            )
        val repository = ImportRepository(dao = fakeDao)

        val remoteSlots =
            listOf(
                JsonFlatSlot(
                    grupo = "1A",
                    cuatrimestre = "1C",
                    dia = "Lunes",
                    horaInicio = "09:00",
                    horaFin = "10:30",
                    codigo = "OTHER",
                    asignatura = "Cálculo Avanzado",
                    tipo = "Teoría",
                    aula = "C1",
                ),
                JsonFlatSlot(
                    grupo = "1A",
                    cuatrimestre = "1C",
                    dia = "Martes",
                    horaInicio = "10:30",
                    horaFin = "12:00",
                    codigo = "FIS",
                    asignatura = "Mecánica",
                    tipo = "Teoría",
                    aula = "F1",
                ),
            )
        val diffs =
            listOf(
                com.marcoslorcar.clementime.utils.SlotDiff(
                    subjectCode = "CALC",
                    subjectName = "Cálculo Avanzado",
                    changeType = com.marcoslorcar.clementime.utils.DiffType.MODIFIED,
                    subjectKey = "",
                ),
                com.marcoslorcar.clementime.utils.SlotDiff(
                    subjectCode = "FIS",
                    subjectName = "Física",
                    changeType = com.marcoslorcar.clementime.utils.DiffType.MODIFIED,
                    subjectKey = "",
                ),
            )

        val applied = repository.applySlotDiffs(diffs = diffs, remoteSlots = remoteSlots, semester = 1)

        assertEquals(2, applied)
        assertEquals(listOf(10L, 40L), fakeDao.upsertedSubjects.map { it.first.id })
    }

    @Test
    fun applySlotDiffs_deduplicatesSlotsMatchingBothCodeAndAsignaturaInOriginalOrder() = runTest {
        val subject =
            Subject(
                id = 10L,
                code = "SO",
                name = "Sistemas Operativos",
                color = 0xFF4CAF50.toInt(),
                courseGroup = "1º A",
                isActive = true,
                semester = 1,
            )
        val fakeDao = FakeScheduleDao(listOf(SubjectWithSlots(subject, emptyList())))
        val repository = ImportRepository(dao = fakeDao)

        val remoteSlots =
            listOf(
                JsonFlatSlot(
                    grupo = "Grado 1.-A",
                    cuatrimestre = "1C",
                    dia = "Lunes",
                    horaInicio = "09:00",
                    horaFin = "10:30",
                    codigo = null,
                    asignatura = "Sistemas Operativos",
                    tipo = "Teoría",
                    aula = "A1",
                ),
                JsonFlatSlot(
                    grupo = "Grado 1.-A",
                    cuatrimestre = "1C",
                    dia = "Martes",
                    horaInicio = "10:00",
                    horaFin = "11:30",
                    codigo = "so",
                    asignatura = "Sistemas Operativos",
                    tipo = "Teoría",
                    aula = "A2",
                ),
                JsonFlatSlot(
                    grupo = "Grado 1.-A",
                    cuatrimestre = "1C",
                    dia = "Miércoles",
                    horaInicio = "11:00",
                    horaFin = "12:30",
                    codigo = "SO",
                    asignatura = "SO",
                    tipo = "Laboratorio",
                    aula = "A3",
                ),
                JsonFlatSlot(
                    grupo = "Grado 1.-B",
                    cuatrimestre = "1C",
                    dia = "Jueves",
                    horaInicio = "12:00",
                    horaFin = "13:30",
                    codigo = "SO",
                    asignatura = "Sistemas Operativos",
                    tipo = "Teoría",
                    aula = "A4",
                ),
                JsonFlatSlot(
                    grupo = "",
                    cuatrimestre = "1C",
                    dia = "Viernes",
                    horaInicio = "13:00",
                    horaFin = "14:30",
                    codigo = "SO",
                    asignatura = "Sistemas Operativos",
                    tipo = "Teoría",
                    aula = "A5",
                ),
                JsonFlatSlot(
                    grupo = "1A",
                    cuatrimestre = "2C",
                    dia = "Lunes",
                    horaInicio = "15:00",
                    horaFin = "16:30",
                    codigo = "SO",
                    asignatura = "Sistemas Operativos",
                    tipo = "Teoría",
                    aula = "A6",
                ),
            )
        val diffs =
            listOf(
                com.marcoslorcar.clementime.utils.SlotDiff(
                    subjectCode = "SO",
                    subjectName = "Sistemas Operativos",
                    changeType = com.marcoslorcar.clementime.utils.DiffType.MODIFIED,
                    subjectKey = ScheduleDiffChecker.subjectKey("SO", "Sistemas Operativos", "1º A"),
                )
            )

        val applied = repository.applySlotDiffs(diffs = diffs, remoteSlots = remoteSlots, semester = 1)

        assertEquals(1, applied)
        val (_, updatedSlots) = fakeDao.upsertedSubjects.single()
        assertEquals(listOf("A1", "A2", "A3", "A5"), updatedSlots.map { it.classroom })
    }

    @Test
    fun applySlotDiffs_updatesMultipleSubjectsWithMixedKeyCodeAndNameMatching() = runTest {
        val subjByKey =
            Subject(
                id = 1L,
                code = "SO",
                name = "Sistemas Operativos",
                color = 0xFF4CAF50.toInt(),
                courseGroup = "1A",
                isActive = true,
                semester = 1,
            )
        val subjByCode =
            Subject(
                id = 2L,
                code = "BD1",
                name = "Bases de Datos I",
                color = 0xFF2196F3.toInt(),
                courseGroup = "2B",
                isActive = true,
                semester = 1,
            )
        val subjByName =
            Subject(
                id = 3L,
                code = "LOCAL_ONLY",
                name = "Redes de Computadores",
                color = 0xFFFF9800.toInt(),
                courseGroup = null,
                isActive = true,
                semester = 1,
            )
        val fakeDao =
            FakeScheduleDao(
                initialSubjects =
                    listOf(
                        SubjectWithSlots(subjByKey, emptyList()),
                        SubjectWithSlots(subjByCode, emptyList()),
                        SubjectWithSlots(subjByName, emptyList()),
                    )
            )
        val repository = ImportRepository(dao = fakeDao)

        val remoteSlots =
            listOf(
                JsonFlatSlot(
                    grupo = "1A",
                    cuatrimestre = "1C",
                    dia = "Lunes",
                    horaInicio = "09:00",
                    horaFin = "10:30",
                    codigo = "SO",
                    asignatura = "Sistemas Operativos",
                    tipo = "Teoría",
                    aula = "SO-1",
                ),
                JsonFlatSlot(
                    grupo = "2º B",
                    cuatrimestre = "1C",
                    dia = "Martes",
                    horaInicio = "10:30",
                    horaFin = "12:00",
                    codigo = " bd1 ",
                    asignatura = "Bases de Datos I",
                    tipo = "Teoría",
                    aula = "BD-1",
                ),
                JsonFlatSlot(
                    grupo = "3A",
                    cuatrimestre = "1C",
                    dia = "Miércoles",
                    horaInicio = "12:00",
                    horaFin = "13:30",
                    codigo = null,
                    asignatura = "  redes de computadores ",
                    tipo = "Teoría",
                    aula = "RED-1",
                ),
                JsonFlatSlot(
                    grupo = "1A",
                    cuatrimestre = "1C",
                    dia = "Jueves",
                    horaInicio = "16:00",
                    horaFin = "17:30",
                    codigo = "UNRELATED",
                    asignatura = "Otra Asignatura",
                    tipo = "Teoría",
                    aula = "NO-1",
                ),
            )
        val diffs =
            listOf(
                com.marcoslorcar.clementime.utils.SlotDiff(
                    subjectCode = "SO",
                    subjectName = "Sistemas Operativos",
                    changeType = com.marcoslorcar.clementime.utils.DiffType.MODIFIED,
                    subjectKey = ScheduleDiffChecker.subjectKey("SO", "Sistemas Operativos", "1A"),
                ),
                com.marcoslorcar.clementime.utils.SlotDiff(
                    subjectCode = "  bd1  ",
                    subjectName = "Nombre Desactualizado",
                    changeType = com.marcoslorcar.clementime.utils.DiffType.MODIFIED,
                    subjectKey = "",
                ),
                com.marcoslorcar.clementime.utils.SlotDiff(
                    subjectCode = "",
                    subjectName = "  REDES DE COMPUTADORES  ",
                    changeType = com.marcoslorcar.clementime.utils.DiffType.ADDED,
                    subjectKey = "",
                ),
            )

        val applied = repository.applySlotDiffs(diffs = diffs, remoteSlots = remoteSlots, semester = 1)

        assertEquals(3, applied)
        assertEquals(1, fakeDao.applySubjectSlotUpdatesCallCount)
        val classroomsBySubjectId =
            fakeDao.upsertedSubjects.associate { (subj, slots) ->
                subj.id to slots.map { it.classroom }
            }
        assertEquals(listOf("SO-1"), classroomsBySubjectId[1L])
        assertEquals(listOf("BD-1"), classroomsBySubjectId[2L])
        assertEquals(listOf("RED-1"), classroomsBySubjectId[3L])
    }

    @Test
    fun hasAnyStoredSubjects_delegatesToExistenceQueryWithoutLoadingFullSubjects() = runTest {
        val emptyDao = FakeScheduleDao()
        val emptyRepo = ImportRepository(dao = emptyDao)
        assertFalse(emptyRepo.hasAnyStoredSubjects())
        assertEquals(0, emptyDao.getAllSubjectsWithSlotsCalls)
        assertEquals(1, emptyDao.hasAnySubjectsCalls)

        val populatedDao =
            FakeScheduleDao(
                listOf(
                    SubjectWithSlots(
                        Subject(id = 1L, code = "SO", name = "Operating Systems", color = 0, isActive = false),
                        emptyList(),
                    )
                )
            )
        val populatedRepo = ImportRepository(dao = populatedDao)
        assertTrue(populatedRepo.hasAnyStoredSubjects())
        assertEquals(0, populatedDao.getAllSubjectsWithSlotsCalls)
        assertEquals(1, populatedDao.hasAnySubjectsCalls)
    }

    @Test
    fun fetchRemoteScheduleSchemaInDir_servesHashVerifiedCacheWithoutNetworkCallsAndUpdatesLastUsed() = runTest {
        val tempDir = Files.createTempDirectory("repo_cache_hit_test").toFile()
        try {
            val rawJson =
                """[{"cuatrimestre":"1C","dia":"Lunes","hora_inicio":"08:30","hora_fin":"10:00","asignatura":"Sistemas Operativos","codigo":"SO","tipo":"teoría","grupo":"1A"}]"""
            val expectedHash = rawJson.sha256()
            val initialTimestamp = 1_000L
            val fileId = "uclm_esi_1C"
            val cache = RemoteScheduleCache(Json)
            cache.cacheRemoteSlotsInDir(
                cacheDir = tempDir,
                fileId = fileId,
                title = "Primer Cuatrimestre",
                description = "ESI 1C",
                remotePath = "https://example.test/dist/1C.json",
                rawJson = rawJson,
                universityId = "uclm",
                facultyId = "esi",
                termId = "1C",
                nowMillis = initialTimestamp,
            )
            val cacheFile = File(tempDir, "cache_${fileId}.json")
            cacheFile.setLastModified(initialTimestamp)
            val beforeLastModified = cacheFile.lastModified()

            var rawCallCount = 0
            val fakeApi =
                FakeGitHubScheduleApiService(
                    onRaw = {
                        rawCallCount++
                        Response.success(rawJson.toResponseBody())
                    }
                )
            val repository = ImportRepository(dao = FakeScheduleDao(), apiService = fakeApi)
            val file =
                ImportFile(
                    id = fileId,
                    title = "Primer Cuatrimestre",
                    sourceType = ImportSourceType.REMOTE,
                    remotePath = "https://example.test/dist/1C.json",
                    remoteHash = "  ${expectedHash.uppercase()}  ",
                    universityId = "uclm",
                    facultyId = "esi",
                    termId = "1C",
                )

            val result = repository.fetchRemoteScheduleSchemaInDir(tempDir, file)

            assertTrue(result.isSuccess)
            assertEquals(0, rawCallCount)
            val schema = result.getOrThrow()
            val allSubjects =
                schema.subjects +
                    schema.years.flatMap { y ->
                        y.subjects + y.groups.flatMap { it.subjects }
                    }
            assertTrue(allSubjects.isNotEmpty())
            assertTrue(allSubjects.all { it.remoteFaculty == RemoteImportFaculty("uclm", "esi") })
            val updatedEntry = requireNotNull(cache.readCacheMetadataInDir(tempDir).find { it.id == fileId })
            assertTrue(updatedEntry.lastUsed > initialTimestamp)
            assertEquals(beforeLastModified, cacheFile.lastModified())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun fetchRemoteScheduleSchemaInDir_matchesLegacyTermIdCacheEntryWithZeroNetworkCalls() = runTest {
        val tempDir = Files.createTempDirectory("repo_legacy_cache_hit_test").toFile()
        try {
            val rawJson =
                """[{"cuatrimestre":"1C","dia":"Martes","hora_inicio":"09:00","hora_fin":"10:30","asignatura":"Redes","codigo":"RED","tipo":"teoría","grupo":"2A"}]"""
            val expectedHash = rawJson.sha256()
            val initialTimestamp = 2_000L
            val cache = RemoteScheduleCache(Json)
            cache.cacheRemoteSlotsInDir(
                cacheDir = tempDir,
                fileId = "1C",
                title = "1st Semester",
                description = "Legacy ESI",
                remotePath = "https://example.test/dist/1C.json",
                rawJson = rawJson,
                nowMillis = initialTimestamp,
            )

            var rawCallCount = 0
            val fakeApi =
                FakeGitHubScheduleApiService(
                    onRaw = {
                        rawCallCount++
                        Response.success(rawJson.toResponseBody())
                    }
                )
            val repository = ImportRepository(dao = FakeScheduleDao(), apiService = fakeApi)
            val scopedFile =
                ImportFile(
                    id = "uclm_esi_1C",
                    title = "Primer Cuatrimestre",
                    sourceType = ImportSourceType.REMOTE,
                    remotePath = "https://example.test/dist/1C.json",
                    remoteHash = expectedHash,
                    universityId = "uclm",
                    facultyId = "esi",
                    termId = "1C",
                )

            val result = repository.fetchRemoteScheduleSchemaInDir(tempDir, scopedFile)

            assertTrue(result.isSuccess)
            assertEquals(0, rawCallCount)
            val updatedEntry = requireNotNull(cache.readCacheMetadataInDir(tempDir).find { it.id == "1C" })
            assertTrue(updatedEntry.lastUsed > initialTimestamp)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun fetchRemoteScheduleSchemaInDir_corruptedDiskFileFallsBackToNetworkAndHealsCache() = runTest {
        val tempDir = Files.createTempDirectory("repo_corrupted_cache_test").toFile()
        try {
            val validJson =
                """[{"cuatrimestre":"1C","dia":"Lunes","hora_inicio":"08:30","hora_fin":"10:00","asignatura":"Sistemas Operativos","codigo":"SO","tipo":"teoría","grupo":"1A"}]"""
            val expectedHash = validJson.sha256()
            val fileId = "uclm_esi_1C"
            val cache = RemoteScheduleCache(Json)
            cache.cacheRemoteSlotsInDir(
                cacheDir = tempDir,
                fileId = fileId,
                title = "1C",
                description = null,
                remotePath = "https://example.test/dist/1C.json",
                rawJson = validJson,
                nowMillis = 1_000L,
            )
            // Corrupt disk file while keeping metadata.json hash unchanged
            val cacheFile = File(tempDir, "cache_${fileId}.json")
            cacheFile.writeText("{corrupted-json")

            var rawCallCount = 0
            val fakeApi =
                FakeGitHubScheduleApiService(
                    onRaw = {
                        rawCallCount++
                        Response.success(validJson.toResponseBody())
                    }
                )
            val repository = ImportRepository(dao = FakeScheduleDao(), apiService = fakeApi)
            val file =
                ImportFile(
                    id = fileId,
                    title = "1C",
                    sourceType = ImportSourceType.REMOTE,
                    remotePath = "https://example.test/dist/1C.json",
                    remoteHash = expectedHash,
                    universityId = "uclm",
                    facultyId = "esi",
                    termId = "1C",
                )

            val firstResult = repository.fetchRemoteScheduleSchemaInDir(tempDir, file)
            assertTrue(firstResult.isSuccess)
            assertEquals(1, rawCallCount)
            assertEquals(expectedHash, cacheFile.readText().sha256())

            // Subsequent open must hit the healed cache with 0 additional network calls
            val secondResult = repository.fetchRemoteScheduleSchemaInDir(tempDir, file)
            assertTrue(secondResult.isSuccess)
            assertEquals(1, rawCallCount)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun fetchRemoteScheduleSchemaInDir_nullOrBlankRemoteHashQueriesNetworkFirstAndFallsBackOnError() = runTest {
        val tempDir = Files.createTempDirectory("repo_null_hash_test").toFile()
        try {
            val cachedJson =
                """[{"cuatrimestre":"1C","dia":"Lunes","hora_inicio":"08:30","hora_fin":"10:00","asignatura":"Cached Subject","codigo":"OLD","tipo":"teoría","grupo":"1A"}]"""
            val freshJson =
                """[{"cuatrimestre":"1C","dia":"Martes","hora_inicio":"10:00","hora_fin":"11:30","asignatura":"Fresh Subject","codigo":"NEW","tipo":"teoría","grupo":"1A"}]"""
            val fileId = "uclm_esi_1C"
            val cache = RemoteScheduleCache(Json)
            cache.cacheRemoteSlotsInDir(
                cacheDir = tempDir,
                fileId = fileId,
                title = "1C",
                description = null,
                remotePath = "https://example.test/dist/1C.json",
                rawJson = cachedJson,
                nowMillis = 1_000L,
            )

            var rawCallCount = 0
            var shouldFailNetwork = true
            val fakeApi =
                FakeGitHubScheduleApiService(
                    onRaw = {
                        rawCallCount++
                        if (shouldFailNetwork) throw IOException("Offline")
                        Response.success(freshJson.toResponseBody())
                    }
                )
            val repository = ImportRepository(dao = FakeScheduleDao(), apiService = fakeApi)

            // 1) Null remoteHash with network error: queries network first, then recovers cache
            val nullHashFile =
                ImportFile(
                    id = fileId,
                    title = "1C",
                    sourceType = ImportSourceType.REMOTE,
                    remotePath = "https://example.test/dist/1C.json",
                    remoteHash = null,
                )
            val offlineResult = repository.fetchRemoteScheduleSchemaInDir(tempDir, nullHashFile)
            assertTrue(offlineResult.isSuccess)
            assertEquals(1, rawCallCount)

            // 2) Blank remoteHash while online: queries network first and returns fresh schedule
            shouldFailNetwork = false
            val blankHashFile = nullHashFile.copy(remoteHash = "   ")
            val onlineResult = repository.fetchRemoteScheduleSchemaInDir(tempDir, blankHashFile)
            assertTrue(onlineResult.isSuccess)
            assertEquals(2, rawCallCount)
            val onlineCodes =
                onlineResult
                    .getOrThrow()
                    .years
                    .flatMap { y -> y.subjects + y.groups.flatMap { it.subjects } }
                    .map { it.code }
            assertTrue(onlineCodes.contains("NEW"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun fetchRemoteScheduleSchemaInDir_staleCacheDownloadsFreshScheduleAndReplacesCache() = runTest {
        val tempDir = Files.createTempDirectory("repo_stale_cache_test").toFile()
        try {
            val staleJson =
                """[{"cuatrimestre":"1C","dia":"Lunes","hora_inicio":"08:30","hora_fin":"10:00","asignatura":"Old Subject","codigo":"OLD","tipo":"teoría","grupo":"1A"}]"""
            val freshJson =
                """[{"cuatrimestre":"1C","dia":"Miércoles","hora_inicio":"11:30","hora_fin":"13:00","asignatura":"New Subject","codigo":"NEW","tipo":"teoría","grupo":"1A"}]"""
            val freshHash = freshJson.sha256()
            val fileId = "uclm_esi_1C"
            val cache = RemoteScheduleCache(Json)
            cache.cacheRemoteSlotsInDir(
                cacheDir = tempDir,
                fileId = fileId,
                title = "1C",
                description = null,
                remotePath = "https://example.test/dist/1C.json",
                rawJson = staleJson,
                nowMillis = 1_000L,
            )

            var rawCallCount = 0
            val fakeApi =
                FakeGitHubScheduleApiService(
                    onRaw = {
                        rawCallCount++
                        Response.success(freshJson.toResponseBody())
                    }
                )
            val repository = ImportRepository(dao = FakeScheduleDao(), apiService = fakeApi)
            val file =
                ImportFile(
                    id = fileId,
                    title = "1C",
                    sourceType = ImportSourceType.REMOTE,
                    remotePath = "https://example.test/dist/1C.json",
                    remoteHash = freshHash,
                    universityId = "uclm",
                    facultyId = "esi",
                    termId = "1C",
                )

            val result = repository.fetchRemoteScheduleSchemaInDir(tempDir, file)

            assertTrue(result.isSuccess)
            assertEquals(1, rawCallCount)
            val codes =
                result.getOrThrow().years.flatMap { y -> y.subjects + y.groups.flatMap { it.subjects } }.map { it.code }
            assertTrue(codes.contains("NEW"))
            val updatedEntry = requireNotNull(cache.readCacheMetadataInDir(tempDir).find { it.id == fileId })
            assertEquals(freshHash, updatedEntry.hash)
            assertEquals(freshHash, File(tempDir, "cache_${fileId}.json").readText().sha256())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun fetchRemoteScheduleSchemaInDir_cachedRealFixtureIssuesZeroNetworkCallsAndBytes() = runTest {
        val fixtureFile =
            listOf(
                    File("../schedules/dist/1C.json"),
                    File("schedules/dist/1C.json"),
                )
                .first { it.exists() }
        val fixtureJson = fixtureFile.readText()
        val fixtureBytes = fixtureJson.toByteArray(Charsets.UTF_8)
        val expectedHash = fixtureBytes.sha256()

        val tempDir = Files.createTempDirectory("repo_fixture_bench_test").toFile()
        try {
            var rawCallCount = 0
            var bytesTransferred = 0L
            val fakeApi =
                FakeGitHubScheduleApiService(
                    onRaw = {
                        rawCallCount++
                        bytesTransferred += fixtureBytes.size.toLong()
                        Response.success(fixtureBytes.toResponseBody())
                    }
                )
            val repository = ImportRepository(dao = FakeScheduleDao(), apiService = fakeApi)
            val file =
                ImportFile(
                    id = "uclm_esi_1C",
                    title = "Primer Cuatrimestre",
                    sourceType = ImportSourceType.REMOTE,
                    remotePath = "https://example.test/dist/1C.json",
                    remoteHash = expectedHash,
                    universityId = "uclm",
                    facultyId = "esi",
                    termId = "1C",
                )

            // Cold open populates cache via network
            val coldSchema = repository.fetchRemoteScheduleSchemaInDir(tempDir, file).getOrThrow()
            assertEquals(1, rawCallCount)
            assertEquals(fixtureBytes.size.toLong(), bytesTransferred)

            // Warm open serves hash-verified local cache with 0 HTTP calls and 0 network bytes
            val callsBeforeWarm = rawCallCount
            val bytesBeforeWarm = bytesTransferred
            val warmSchema = repository.fetchRemoteScheduleSchemaInDir(tempDir, file).getOrThrow()

            assertEquals(0, rawCallCount - callsBeforeWarm)
            assertEquals(0L, bytesTransferred - bytesBeforeWarm)
            assertEquals(coldSchema, warmSchema)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun fetchRemoteScheduleSchemaInDir_unattributedLegacyCacheIsNotReturnedOfflineForDifferentFaculty() = runTest {
        val tempDir = Files.createTempDirectory("repo_legacy_offline_isolation_test").toFile()
        try {
            val esiRawJson =
                """[{"cuatrimestre":"1C","dia":"Lunes","hora_inicio":"08:30","hora_fin":"10:00","asignatura":"Sistemas Operativos","codigo":"SO","tipo":"teoría","grupo":"1A"}]"""
            val cache = RemoteScheduleCache(Json)
            cache.cacheRemoteSlotsInDir(
                cacheDir = tempDir,
                fileId = "1C",
                title = "1st Semester",
                description = "Legacy ESI",
                remotePath = "https://example.test/dist/1C.json",
                rawJson = esiRawJson,
                nowMillis = 1_000L,
            )

            var rawCallCount = 0
            val failingApi =
                FakeGitHubScheduleApiService(
                    onRaw = {
                        rawCallCount++
                        throw IOException("Offline")
                    }
                )
            val repository = ImportRepository(dao = FakeScheduleDao(), apiService = failingApi)

            val otherFacultyWithHash =
                ImportFile(
                    id = "uclm_fcs_1C",
                    title = "Primer Cuatrimestre",
                    sourceType = ImportSourceType.REMOTE,
                    remotePath = "https://example.test/dist/fcs/1C.json",
                    remoteHash = "different_faculty_hash".sha256(),
                    universityId = "uclm",
                    facultyId = "fcs",
                    termId = "1C",
                )
            val resultWithHash = repository.fetchRemoteScheduleSchemaInDir(tempDir, otherFacultyWithHash)
            assertTrue(resultWithHash.isFailure)
            assertTrue(resultWithHash.exceptionOrNull() is IOException)
            assertEquals(1, rawCallCount)

            val otherFacultyWithoutHash = otherFacultyWithHash.copy(remoteHash = null)
            val resultWithoutHash = repository.fetchRemoteScheduleSchemaInDir(tempDir, otherFacultyWithoutHash)
            assertTrue(resultWithoutHash.isFailure)
            assertTrue(resultWithoutHash.exceptionOrNull() is IOException)
            assertEquals(2, rawCallCount)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun fetchRemoteScheduleSchemaInDir_legacyCacheFromDifferentUniversityIsNotMatched() = runTest {
        val tempDir = Files.createTempDirectory("repo_legacy_university_isolation_test").toFile()
        try {
            val rawJson =
                """[{"cuatrimestre":"1C","dia":"Martes","hora_inicio":"09:00","hora_fin":"10:30","asignatura":"Redes","codigo":"RED","tipo":"teoría","grupo":"2A"}]"""
            val expectedHash = rawJson.sha256()
            val cache = RemoteScheduleCache(Json)
            cache.cacheRemoteSlotsInDir(
                cacheDir = tempDir,
                fileId = "1C",
                title = "1st Semester",
                description = "Other university legacy",
                remotePath = "https://example.test/dist/1C.json",
                rawJson = rawJson,
                universityId = "other_uni",
                facultyId = "esi",
                nowMillis = 1_000L,
            )

            var rawCallCount = 0
            val failingApi =
                FakeGitHubScheduleApiService(
                    onRaw = {
                        rawCallCount++
                        throw IOException("Offline")
                    }
                )
            val repository = ImportRepository(dao = FakeScheduleDao(), apiService = failingApi)
            val file =
                ImportFile(
                    id = "uclm_esi_1C",
                    title = "Primer Cuatrimestre",
                    sourceType = ImportSourceType.REMOTE,
                    remotePath = "https://example.test/dist/1C.json",
                    remoteHash = expectedHash,
                    universityId = "uclm",
                    facultyId = "esi",
                    termId = "1C",
                )

            val result = repository.fetchRemoteScheduleSchemaInDir(tempDir, file)
            assertTrue(result.isFailure)
            assertEquals(1, rawCallCount)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun importSubjects_usesOneShotSubjectQueryPreservingUserFieldsAndNameOrder() = runTest {
        val attached =
            listOf(
                com.marcoslorcar.clementime.data.AttachedFileItem(
                    id = "file-1",
                    name = "syllabus.pdf",
                    fileType = "PDF",
                    uriString = "content://docs/syllabus.pdf",
                )
            )
        val zebraDuplicate =
            Subject(
                id = 10L,
                code = "ALG",
                name = "Zebra Algebra",
                color = 0xFF9C27B0.toInt(),
                isActive = true,
                defaultDurationMinutes = 60,
                notes = "Wrong duplicate",
                semester = 1,
            )
        val alphaDuplicate =
            Subject(
                id = 20L,
                code = "ALG",
                name = "Alpha Algebra",
                color = 0xFF4CAF50.toInt(),
                isActive = true,
                defaultDurationMinutes = 120,
                notes = "Keep user notes",
                attachedFiles = attached,
                selectedLabGroup = "L2",
                semester = 1,
            )
        val fakeDao =
            FakeScheduleDao(
                initialSubjects =
                    listOf(
                        SubjectWithSlots(zebraDuplicate, emptyList()),
                        SubjectWithSlots(alphaDuplicate, emptyList()),
                    )
            )
        val repository = ImportRepository(dao = fakeDao)

        repository.importSubjects(
            listOf(
                SelectedSubject(
                    JsonSubject(
                        code = "ALG",
                        name = "Algebra Updated",
                        semester = 1,
                        labVariants =
                            mapOf(
                                "L1" to emptyList(),
                                "L2" to emptyList(),
                            ),
                    ),
                    "1º A",
                )
            )
        )

        assertEquals(0, fakeDao.getAllSubjectsWithSlotsCalls)
        assertEquals(1, fakeDao.getAllSubjectsCalls)
        val upserted = fakeDao.upsertedSubjects.single().first
        assertEquals(20L, upserted.id)
        assertEquals(0xFF4CAF50.toInt(), upserted.color)
        assertEquals(120, upserted.defaultDurationMinutes)
        assertEquals("Keep user notes", upserted.notes)
        assertEquals(attached, upserted.attachedFiles)
        assertEquals("L2", upserted.selectedLabGroup)
    }

    @Test
    fun syncRemoteExams_servesVerifiedCachedExamsWithoutNetworkCalls() = runTest {
        val cacheDir = Files.createTempDirectory("repo_exam_cache_hit").toFile()
        try {
            val faculty = RemoteImportFaculty("university", "faculty")
            val subject =
                Subject(
                    id = 1L,
                    code = "CS101-ALT",
                    name = "Programming",
                    color = 0xFF4CAF50.toInt(),
                    isActive = true,
                    semester = 1,
                )
            val dao = FakeScheduleDao(listOf(SubjectWithSlots(subject, emptyList())))
            val settings = inMemorySettingsRepository {
                setSelectedFaculty(faculty.universityId, faculty.facultyId)
                setLastKnownExamsHash("old-hash")
            }
            val api = ExamFeed()
            val cache = RemoteScheduleCache(Json)
            cache.cacheFacultyExamsInDir(
                cacheDir = cacheDir,
                universityId = faculty.universityId,
                facultyId = faculty.facultyId,
                rawBytes = api.file.toByteArray(Charsets.UTF_8),
                expectedHash = api.entry.hash,
            )

            val repository =
                ImportRepository(
                    dao = dao,
                    apiService = api,
                    settingsRepository = settings,
                    cacheDirOverride = cacheDir,
                )

            val result =
                repository.syncRemoteExams(
                    settings = settings,
                    faculty = faculty,
                    baseUrl = "https://example.test/dist",
                    entry = api.entry,
                    previousHash = "old-hash",
                    apiServiceOverride = null,
                    today = LocalDate.of(2026, 9, 1),
                )

            assertTrue(result.isSuccess)
            assertTrue(api.requestedFiles.isEmpty())
            assertEquals(catalogExam.id, dao.getRemoteExams().single().remoteKey)
            assertEquals(api.entry.hash, settings.getLastKnownExamsHash())
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun syncRemoteExams_downloadsAndCachesExamsOnCacheMiss() = runTest {
        val cacheDir = Files.createTempDirectory("repo_exam_cache_miss").toFile()
        try {
            val faculty = RemoteImportFaculty("university", "faculty")
            val subject =
                Subject(
                    id = 1L,
                    code = "CS101-ALT",
                    name = "Programming",
                    color = 0xFF4CAF50.toInt(),
                    isActive = true,
                    semester = 1,
                )
            val dao = FakeScheduleDao(listOf(SubjectWithSlots(subject, emptyList())))
            val settings = inMemorySettingsRepository {
                setSelectedFaculty(faculty.universityId, faculty.facultyId)
                setLastKnownExamsHash("old-hash")
            }
            val api = ExamFeed()
            val repository =
                ImportRepository(
                    dao = dao,
                    apiService = api,
                    settingsRepository = settings,
                    cacheDirOverride = cacheDir,
                )

            val result =
                repository.syncRemoteExams(
                    settings = settings,
                    faculty = faculty,
                    baseUrl = "https://example.test/dist",
                    entry = api.entry,
                    previousHash = "old-hash",
                    apiServiceOverride = null,
                    today = LocalDate.of(2026, 9, 1),
                )

            assertTrue(result.isSuccess)
            assertEquals(1, api.requestedFiles.size)
            assertEquals(catalogExam.id, dao.getRemoteExams().single().remoteKey)
            assertEquals(api.entry.hash, settings.getLastKnownExamsHash())

            val cached =
                RemoteScheduleCache(Json)
                    .readVerifiedFacultyExamsInDir(
                        cacheDir = cacheDir,
                        universityId = faculty.universityId,
                        facultyId = faculty.facultyId,
                        expectedHash = api.entry.hash,
                    )
            assertNotNull(cached)
            assertEquals(listOf(catalogExam), cached?.exams)
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun syncRemoteExams_downloadsVerifiedExamsWhenCacheDirIsNull() = runTest {
        val faculty = RemoteImportFaculty("university", "faculty")
        val subject =
            Subject(
                id = 1L,
                code = "CS101-ALT",
                name = "Programming",
                color = 0xFF4CAF50.toInt(),
                isActive = true,
                semester = 1,
            )
        val dao = FakeScheduleDao(listOf(SubjectWithSlots(subject, emptyList())))
        val settings = inMemorySettingsRepository {
            setSelectedFaculty(faculty.universityId, faculty.facultyId)
            setLastKnownExamsHash("old-hash")
        }
        val api = ExamFeed()
        val repository =
            ImportRepository(
                dao = dao,
                apiService = api,
                settingsRepository = settings,
                cacheDirOverride = null,
            )

        val result =
            repository.syncRemoteExams(
                settings = settings,
                faculty = faculty,
                baseUrl = "https://example.test/dist",
                entry = api.entry,
                previousHash = "old-hash",
                apiServiceOverride = null,
                today = LocalDate.of(2026, 9, 1),
                context = null,
            )

        assertTrue(result.isSuccess)
        assertEquals(1, api.requestedFiles.size)
        assertEquals(catalogExam.id, dao.getRemoteExams().single().remoteKey)
        assertEquals(api.entry.hash, settings.getLastKnownExamsHash())
    }

    @Test
    fun syncRemoteExams_forwardsApiServiceOverrideAndCachesResult() = runTest {
        val cacheDir = Files.createTempDirectory("repo_exam_api_override").toFile()
        try {
            val faculty = RemoteImportFaculty("university", "faculty")
            val subject =
                Subject(
                    id = 1L,
                    code = "CS101-ALT",
                    name = "Programming",
                    color = 0xFF4CAF50.toInt(),
                    isActive = true,
                    semester = 1,
                )
            val dao = FakeScheduleDao(listOf(SubjectWithSlots(subject, emptyList())))
            val settings = inMemorySettingsRepository {
                setSelectedFaculty(faculty.universityId, faculty.facultyId)
                setLastKnownExamsHash("old-hash")
            }
            var defaultApiCalls = 0
            val defaultApi =
                FakeGitHubScheduleApiService(
                    onRaw = {
                        defaultApiCalls++
                        error("Default API should not be called when apiServiceOverride is provided")
                    }
                )
            val overrideApi = ExamFeed()
            val repository =
                ImportRepository(
                    dao = dao,
                    apiService = defaultApi,
                    settingsRepository = settings,
                    cacheDirOverride = cacheDir,
                )

            val result =
                repository.syncRemoteExams(
                    settings = settings,
                    faculty = faculty,
                    baseUrl = "https://example.test/dist",
                    entry = overrideApi.entry,
                    previousHash = "old-hash",
                    apiServiceOverride = overrideApi,
                    today = LocalDate.of(2026, 9, 1),
                )

            assertTrue(result.isSuccess)
            assertEquals(0, defaultApiCalls)
            assertEquals(1, overrideApi.requestedFiles.size)
            assertEquals(catalogExam.id, dao.getRemoteExams().single().remoteKey)
            assertNotNull(
                RemoteScheduleCache(Json)
                    .readVerifiedFacultyExamsInDir(
                        cacheDir = cacheDir,
                        universityId = faculty.universityId,
                        facultyId = faculty.facultyId,
                        expectedHash = overrideApi.entry.hash,
                    )
            )
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun syncRemoteExams_propagatesOriginalDownloadErrorWithoutCachingOrAdvancingHash() = runTest {
        val cacheDir = Files.createTempDirectory("repo_exam_download_error").toFile()
        try {
            val faculty = RemoteImportFaculty("university", "faculty")
            val subject =
                Subject(
                    id = 1L,
                    code = "CS101-ALT",
                    name = "Programming",
                    color = 0xFF4CAF50.toInt(),
                    isActive = true,
                    semester = 1,
                )
            val dao = FakeScheduleDao(listOf(SubjectWithSlots(subject, emptyList())))
            val settings = inMemorySettingsRepository {
                setSelectedFaculty(faculty.universityId, faculty.facultyId)
                setLastKnownExamsHash("old-hash")
            }
            val expectedError = IOException("Exam feed unreachable")
            val failingOverrideApi = FakeGitHubScheduleApiService(onRaw = { throw expectedError })
            val entry = ExamFeed().entry
            val repository =
                ImportRepository(
                    dao = dao,
                    apiService = FakeGitHubScheduleApiService(),
                    settingsRepository = settings,
                    cacheDirOverride = cacheDir,
                )

            val result =
                repository.syncRemoteExams(
                    settings = settings,
                    faculty = faculty,
                    baseUrl = "https://example.test/dist",
                    entry = entry,
                    previousHash = "old-hash",
                    apiServiceOverride = failingOverrideApi,
                    today = LocalDate.of(2026, 9, 1),
                )

            assertTrue(result.isFailure)
            assertSame(expectedError, result.exceptionOrNull())
            assertTrue(dao.getRemoteExams().isEmpty())
            assertEquals("old-hash", settings.getLastKnownExamsHash())
            assertTrue(cacheDir.listFiles().orEmpty().isEmpty())
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun importSubjects_recordsNullExamHashAndMarksSyncNeededOnDownloadFailure() = runTest {
        val cacheDir = Files.createTempDirectory("repo_exam_import_error").toFile()
        try {
            val faculty = RemoteImportFaculty("university", "faculty")
            val dao = FakeScheduleDao()
            val settings = inMemorySettingsRepository {
                setSelectedFaculty(faculty.universityId, faculty.facultyId)
                setLastKnownExamsHash("previous-hash")
            }
            val api = ExamFeed().apply { body = null }
            val repository =
                ImportRepository(
                    dao = dao,
                    apiService = api,
                    settingsRepository = settings,
                    cacheDirOverride = cacheDir,
                )
            val sourceFile =
                ImportFile(
                    id = "university_faculty_1C",
                    title = "1C",
                    sourceType = ImportSourceType.REMOTE,
                    remotePath = "https://example.test/dist/university/faculty/1C.json",
                    universityId = faculty.universityId,
                    facultyId = faculty.facultyId,
                    effectiveBaseUrl = "https://example.test/dist",
                    examsEntry = api.entry,
                )
            val selected =
                SelectedSubject(
                    subject =
                        JsonSubject(
                            code = "CS101-ALT",
                            name = "Programming",
                            semester = 1,
                            remoteFaculty = faculty,
                        ),
                    courseGroup = "1A",
                )

            repository.importSubjects(listOf(selected), sourceFile = sourceFile)

            assertEquals("CS101-ALT", dao.subjects.single().code)
            assertTrue(dao.getRemoteExams().isEmpty())
            assertEquals("previous-hash", settings.getLastKnownExamsHash())
            assertTrue(settings.examsImportNeedsSyncFlow.first())
            assertTrue(cacheDir.listFiles().orEmpty().isEmpty())
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun saveJsonContentInDir_writesMetadataIndexAndExcludesIndexFromListing() = runTest {
        val importsDir = Files.createTempDirectory("clementime_custom_index_save_test").toFile()
        try {
            val repository = ImportRepository(dao = FakeScheduleDao())
            val payload = """{"version":1,"title":"My Custom Term","semester":1,"matters":[]}"""

            val saved = repository.customImportStore.saveJsonContentInDir(importsDir, payload).getOrThrow()
            val indexFile = File(importsDir, CustomImportMetadataStore.INDEX_FILE_NAME)

            assertTrue("Expected metadata index file to be written", indexFile.exists())
            val entries = repository.customImportStore.readEntriesSync(importsDir).entries
            val entry = entries[saved.id]
            assertNotNull(entry)
            assertEquals("My Custom Term", entry?.title)
            val savedFile = File(importsDir, saved.id)
            assertEquals(savedFile.length(), entry?.length)
            assertEquals(savedFile.lastModified(), entry?.lastModified)

            val listed = repository.customImportStore.listAvailableImportFilesInDir(importsDir)
            assertEquals(1, listed.size)
            assertEquals(saved.id, listed.single().id)
            assertEquals("My Custom Term", listed.single().title)
            assertFalse(listed.any { it.id == CustomImportMetadataStore.INDEX_FILE_NAME })
        } finally {
            importsDir.deleteRecursively()
        }
    }

    @Test
    fun listAvailableImportFilesInDir_returnsCachedTitlesWithoutReparsingCustomFiles() = runTest {
        val importsDir = Files.createTempDirectory("clementime_custom_index_hit_test").toFile()
        try {
            val repository = ImportRepository(dao = FakeScheduleDao())
            val payload = """{"version":1,"title":"Indexed Schedule","semester":1,"matters":[]}"""
            val saved = repository.customImportStore.saveJsonContentInDir(importsDir, payload).getOrThrow()
            val savedFile = File(importsDir, saved.id)
            val originalLength = savedFile.length()
            val originalLastModified = savedFile.lastModified()

            // Overwrite with invalid JSON of identical byte length and preserved mtime.
            // If listAvailableImportFilesInDir re-parsed the file, title extraction would fail and fall back to
            // filename.
            val invalidSameLength = "X".repeat(originalLength.toInt())
            savedFile.writeText(invalidSameLength)
            savedFile.setLastModified(originalLastModified)

            val listed = repository.customImportStore.listAvailableImportFilesInDir(importsDir)
            assertEquals(1, listed.size)
            assertEquals("Indexed Schedule", listed.single().title)
        } finally {
            importsDir.deleteRecursively()
        }
    }

    @Test
    fun deleteCustomImportFileInDir_removesFileAndMetadataIndexEntryAndProtectsIndex() = runTest {
        val importsDir = Files.createTempDirectory("clementime_custom_index_delete_test").toFile()
        try {
            val repository = ImportRepository(dao = FakeScheduleDao())
            val payload1 = """{"version":1,"title":"Schedule One","semester":1,"matters":[]}"""
            val payload2 = """{"version":1,"title":"Schedule Two","semester":2,"matters":[]}"""
            val saved1 = repository.customImportStore.saveJsonContentInDir(importsDir, payload1).getOrThrow()
            val saved2 = repository.customImportStore.saveJsonContentInDir(importsDir, payload2).getOrThrow()

            // Index file itself cannot be deleted via deleteCustomImportFileInDir
            assertFalse(
                repository.customImportStore.deleteCustomImportFileInDir(
                    importsDir,
                    CustomImportMetadataStore.INDEX_FILE_NAME,
                )
            )
            assertTrue(File(importsDir, CustomImportMetadataStore.INDEX_FILE_NAME).exists())

            assertTrue(repository.customImportStore.deleteCustomImportFileInDir(importsDir, saved1.id))
            assertFalse(File(importsDir, saved1.id).exists())

            val entriesAfterDelete = repository.customImportStore.readEntriesSync(importsDir).entries
            assertFalse(saved1.id in entriesAfterDelete)
            assertEquals("Schedule Two", entriesAfterDelete[saved2.id]?.title)
        } finally {
            importsDir.deleteRecursively()
        }
    }

    @Test
    fun listAvailableImportFilesInDir_backfillsLegacyUnindexedModifiedAndCorruptIndexFiles() = runTest {
        val importsDir = Files.createTempDirectory("clementime_custom_index_backfill_test").toFile()
        try {
            val repository = ImportRepository(dao = FakeScheduleDao())

            // 1. Legacy unindexed files on disk (no imports_index.json yet)
            val legacyObjFile = File(importsDir, "legacy_obj.json")
            legacyObjFile.writeText("""{"version":1,"title":"Legacy Object","matters":[]}""")
            val legacyFlatFile = File(importsDir, "legacy_flat.json")
            legacyFlatFile.writeText("""[{"cuatrimestre":"2C","asignatura":"Redes"}]""")

            val firstPass = repository.customImportStore.listAvailableImportFilesInDir(importsDir)
            assertEquals(
                mapOf("legacy_obj.json" to "Legacy Object", "legacy_flat.json" to "Segundo Cuatrimestre"),
                firstPass.associate { it.id to it.title },
            )
            val backfilledEntries = repository.customImportStore.readEntriesSync(importsDir).entries
            assertEquals(2, backfilledEntries.size)
            assertEquals("Legacy Object", backfilledEntries["legacy_obj.json"]?.title)
            assertEquals("Segundo Cuatrimestre", backfilledEntries["legacy_flat.json"]?.title)

            // 2. Modified file (content/length/mtime changed) invalidates stale cache entry and refreshes index
            legacyObjFile.writeText("""{"version":1,"title":"Updated Legacy Object Title","matters":[]}""")
            legacyObjFile.setLastModified(System.currentTimeMillis() + 5_000L)

            val secondPass = repository.customImportStore.listAvailableImportFilesInDir(importsDir)
            assertEquals(
                "Updated Legacy Object Title",
                secondPass.first { it.id == "legacy_obj.json" }.title,
            )
            assertEquals(
                "Updated Legacy Object Title",
                repository.customImportStore.readEntriesSync(importsDir).entries["legacy_obj.json"]?.title,
            )

            // 3. Corrupt index file is safely ignored and rewritten without failing library load
            File(importsDir, CustomImportMetadataStore.INDEX_FILE_NAME).writeText("{corrupt-json")
            val thirdPass = repository.customImportStore.listAvailableImportFilesInDir(importsDir)
            assertEquals(2, thirdPass.size)
            assertFalse(repository.customImportStore.readEntriesSync(importsDir).needsRewrite)
            assertEquals(
                "Updated Legacy Object Title",
                repository.customImportStore.readEntriesSync(importsDir).entries["legacy_obj.json"]?.title,
            )
        } finally {
            importsDir.deleteRecursively()
        }
    }

    @Test
    fun customImportMetadataStore_normalizesBlankTitlesWithoutCacheMissOrIndexRewriteLoop() = runTest {
        val importsDir = Files.createTempDirectory("clementime_custom_index_blank_title_test").toFile()
        try {
            val repository = ImportRepository(dao = FakeScheduleDao())
            val blankTitlePayload = """{"version":1,"title":"   ","semester":1,"matters":[]}"""

            // 1. saveJsonContentInDir normalizes blank title to "Custom Import"
            val saved = repository.customImportStore.saveJsonContentInDir(importsDir, blankTitlePayload).getOrThrow()
            assertEquals("Custom Import", saved.title)
            assertEquals(
                "Custom Import",
                repository.customImportStore.readEntriesSync(importsDir).entries[saved.id]?.title,
            )

            // 2. Unindexed legacy file with blank title falls back to file.name and is persisted cleanly
            val legacyBlankFile = File(importsDir, "legacy_blank.json")
            legacyBlankFile.writeText(blankTitlePayload)

            val firstPass = repository.customImportStore.listAvailableImportFilesInDir(importsDir)
            assertEquals(
                mapOf(saved.id to "Custom Import", "legacy_blank.json" to "legacy_blank.json"),
                firstPass.associate { it.id to it.title },
            )
            val indexedEntries = repository.customImportStore.readEntriesSync(importsDir).entries
            assertEquals("legacy_blank.json", indexedEntries["legacy_blank.json"]?.title)

            // 3. Subsequent load must be a cache hit: neither file is reparsed and imports_index.json is not rewritten.
            val savedFile = File(importsDir, saved.id)
            val savedLength = savedFile.length()
            val savedMtime = savedFile.lastModified()
            savedFile.writeText("X".repeat(savedLength.toInt()))
            savedFile.setLastModified(savedMtime)

            val legacyLength = legacyBlankFile.length()
            val legacyMtime = legacyBlankFile.lastModified()
            legacyBlankFile.writeText("Y".repeat(legacyLength.toInt()))
            legacyBlankFile.setLastModified(legacyMtime)

            val indexFile = File(importsDir, CustomImportMetadataStore.INDEX_FILE_NAME)
            val pinnedIndexMtime = 1_700_000_000_000L
            assertTrue(indexFile.setLastModified(pinnedIndexMtime))

            val secondPass = repository.customImportStore.listAvailableImportFilesInDir(importsDir)
            assertEquals(
                mapOf(saved.id to "Custom Import", "legacy_blank.json" to "legacy_blank.json"),
                secondPass.associate { it.id to it.title },
            )
            assertEquals(
                "Expected warm load with normalized blank titles not to rewrite imports_index.json",
                pinnedIndexMtime,
                indexFile.lastModified(),
            )
        } finally {
            importsDir.deleteRecursively()
        }
    }

    @Test
    fun readEntriesSync_invalidatesAndRewritesIndexWhenVersionMismatches() = runTest {
        val importsDir = Files.createTempDirectory("clementime_custom_index_version_test").toFile()
        try {
            val repository = ImportRepository(dao = FakeScheduleDao())
            val scheduleFile = File(importsDir, "v_check.json")
            scheduleFile.writeText("""{"version":1,"title":"Real Title","semester":1,"matters":[]}""")

            val indexFile = File(importsDir, CustomImportMetadataStore.INDEX_FILE_NAME)
            indexFile.writeText(
                """{"version":999,"entries":{"v_check.json":{"title":"Stale Title","lastModified":${scheduleFile.lastModified()},"length":${scheduleFile.length()}}}}"""
            )

            val readResult = repository.customImportStore.readEntriesSync(importsDir)
            assertTrue(readResult.entries.isEmpty())
            assertTrue(readResult.needsRewrite)

            val listed = repository.customImportStore.listAvailableImportFilesInDir(importsDir)
            assertEquals(listOf("Real Title"), listed.map { it.title })

            val healed = repository.customImportStore.readEntriesSync(importsDir)
            assertFalse(healed.needsRewrite)
            assertEquals("Real Title", healed.entries["v_check.json"]?.title)
        } finally {
            importsDir.deleteRecursively()
        }
    }

    @Test
    fun cachedCustomFileMetadata_servesDistSchedulesFromIndexWithoutReparsing() = runTest {
        val distDir =
            listOf(File("schedules/dist"), File("../schedules/dist")).firstOrNull { it.isDirectory }
                ?: error("Could not locate schedules/dist from ${File(".").absolutePath}")
        val sourceFiles =
            listOf(
                File(distDir, "1C.json"),
                File(distDir, "2C.json"),
                File(distDir, "uclm/esii/1C.json"),
                File(distDir, "uclm/esii/2C.json"),
            )
        sourceFiles.forEach { assertTrue("Expected dist file ${it.path} to exist", it.exists()) }

        val importsDir = Files.createTempDirectory("clementime_custom_scan_dist_test").toFile()
        try {
            val parser = JsonScheduleParser()
            val repository = ImportRepository(dao = FakeScheduleDao(), parser = parser)

            // Populate 8 real 70-100 KB custom schedule files in the imports directory.
            val fileCount = 8
            val populatedFiles = mutableListOf<File>()
            val expectedTitles = LinkedHashMap<String, String>(fileCount)
            for (i in 0 until fileCount) {
                val src = sourceFiles[i % sourceFiles.size]
                val content = src.readText()
                val dest = File(importsDir, "custom_schedule_$i.json")
                dest.writeText(content)
                populatedFiles.add(dest)
                expectedTitles[dest.name] = parser.parseJson(content).getOrNull()?.title ?: dest.name
            }

            // Warm up index via initial backfill scan and verify exact title parity with full parseJson.
            val backfilled = repository.customImportStore.listAvailableImportFilesInDir(importsDir)
            assertEquals(fileCount, backfilled.size)
            assertEquals(expectedTitles, backfilled.associate { it.id to it.title })

            // Overwrite every dist schedule with invalid JSON of identical byte length and preserved mtime,
            // and pin imports_index.json mtime to verify warm scans perform zero reparses and zero index rewrites.
            for (file in populatedFiles) {
                val originalLength = file.length()
                val originalLastModified = file.lastModified()
                file.writeText("X".repeat(originalLength.toInt()))
                assertTrue(file.setLastModified(originalLastModified))
            }
            val indexFile = File(importsDir, CustomImportMetadataStore.INDEX_FILE_NAME)
            val pinnedIndexMtime = 1_700_000_000_000L
            assertTrue(indexFile.setLastModified(pinnedIndexMtime))

            val warmTitles =
                repository.customImportStore.listAvailableImportFilesInDir(importsDir).associate { importFile ->
                    importFile.id to importFile.title
                }
            assertEquals(expectedTitles, warmTitles)
            assertEquals(pinnedIndexMtime, indexFile.lastModified())
        } finally {
            importsDir.deleteRecursively()
        }
    }
}

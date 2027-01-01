package com.marcoslorcar.clementime.data.importing.parser

import com.marcoslorcar.clementime.data.ClassSlot
import com.marcoslorcar.clementime.data.EntryType
import com.marcoslorcar.clementime.data.PeriodType
import com.marcoslorcar.clementime.data.Subject
import com.marcoslorcar.clementime.data.SubjectWithSlots
import com.marcoslorcar.clementime.data.importing.model.JsonSubject
import com.marcoslorcar.clementime.data.importing.model.JsonTimeSlot
import java.io.File
import java.time.DayOfWeek
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JsonScheduleParserTest {

    private val parser = JsonScheduleParser()

    @Test
    fun parseJson_flatArrayJson_parsesCorrectly() {
        val flatJson =
            """
            [
              {
                "grupo": "1A",
                "cuatrimestre": "1C",
                "dia": "Lunes",
                "hora_inicio": "8:30",
                "hora_fin": "10:00",
                "asignatura": "FunProg1",
                "tipo": "colaboración",
                "aula": "John von Neumann - A1.1",
                "profesor": "Jesus Serrano",
                "es_laboratorio": false,
                "grupo_practicas": ""
              },
              {
                "grupo": "1A",
                "cuatrimestre": "1C",
                "dia": "Lunes",
                "hora_inicio": "11:30",
                "hora_fin": "13:00",
                "asignatura": "Cálculo",
                "tipo": "Lab-A",
                "aula": "John von Neumann - A1.1",
                "profesor": "Maria Luz Lopez",
                "es_laboratorio": false,
                "grupo_practicas": "Lab-A1/A2"
              }
            ]
            """
                .trimIndent()

        val result = parser.parseJson(flatJson)
        assertTrue(result.isSuccess)
        val schema = result.getOrThrow()

        assertEquals("Primer Cuatrimestre", schema.title)
        assertEquals(1, schema.semester)
        assertEquals(1, schema.years.size)

        val year = schema.years.first()
        assertEquals("1º", year.name)
        assertEquals(1, year.groups.size)

        val group = year.groups.first()
        assertEquals("A", group.name)
        assertEquals(2, group.subjects.size)

        val funProg = group.subjects.find { it.name == "FunProg1" }
        assertNotNull(funProg)
        assertEquals(1, funProg!!.theorySlots.size)
        assertEquals("MONDAY", funProg.theorySlots.first().dayOfWeek)
        assertEquals("08:30", funProg.theorySlots.first().startTime)

        val calculo = group.subjects.find { it.name == "Cálculo" }
        assertNotNull(calculo)
        assertTrue(calculo!!.labVariants.containsKey("Lab-A1/A2"))
    }

    @Test
    fun parseJson_secondSemesterFlatArray_infersSemesterAndTitle() {
        val flatJson =
            """
            [
              {
                "grupo": "2A",
                "cuatrimestre": "2C",
                "dia": "Martes",
                "hora_inicio": "10:00",
                "hora_fin": "11:30",
                "asignatura": "Redes II",
                "tipo": "teoría"
              }
            ]
            """
                .trimIndent()

        val result = parser.parseJson(flatJson)
        assertTrue(result.isSuccess)
        val schema = result.getOrThrow()

        assertEquals("Segundo Cuatrimestre", schema.title)
        assertEquals(2, schema.semester)
    }

    @Test
    fun parseDayOfWeek_handlesSpanishAndEnglish() {
        assertEquals(DayOfWeek.MONDAY, parseDayOfWeek("Lunes"))
        assertEquals(DayOfWeek.TUESDAY, parseDayOfWeek("Martes"))
        assertEquals(DayOfWeek.WEDNESDAY, parseDayOfWeek("Miércoles"))
        assertEquals(DayOfWeek.WEDNESDAY, parseDayOfWeek("Miercoles"))
        assertEquals(DayOfWeek.THURSDAY, parseDayOfWeek("Jueves"))
        assertEquals(DayOfWeek.FRIDAY, parseDayOfWeek("Viernes"))
        assertEquals(DayOfWeek.SATURDAY, parseDayOfWeek("Sábado"))
        assertEquals(DayOfWeek.SUNDAY, parseDayOfWeek("Domingo"))
        assertEquals(DayOfWeek.MONDAY, parseDayOfWeek("MONDAY"))
    }

    @Test
    fun exportToJson_roundTripPreservesSubjectNameAndEndTime() {
        val subject =
            Subject(
                id = 1L,
                code = "FP1",
                name = "Universidad de Mayores",
                color = 0xFF4CAF50.toInt(),
                courseGroup = "1º A",
                isActive = true,
                semester = 1,
            )
        val slot =
            ClassSlot(
                id = 1L,
                subjectId = 1L,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(8, 30),
                endTime = LocalTime.of(9, 50),
                classroom = "A1.1",
                professor = "Jesus Serrano",
                entryType = EntryType.THEORY,
            )

        val exported = parser.exportToJson(listOf(SubjectWithSlots(subject, listOf(slot))))
        assertTrue(exported.trim().startsWith("["))
        // Matches what the Python pipeline emits in schedules/dist/*.json:
        // "codigo" is the short code, "asignatura" the full display name.
        assertTrue(exported.contains(""""codigo": "FP1${'"'}"""))
        assertTrue(exported.contains(""""asignatura": "Universidad de Mayores${'"'}"""))
        assertTrue(exported.contains(""""dia": "Lunes${'"'}"""))

        val schema = parser.parseJson(exported).getOrThrow()
        val imported = schema.years.single().groups.single().subjects.single()
        assertEquals(subject.name, imported.name)
        val importedSlot = with(parser) { imported.theorySlots.single().toClassSlot(subject.id) }
        assertEquals(slot.copy(id = 0), importedSlot)
    }

    @Test
    fun parseJson_globalEvents_deduplicatesSlots() {
        val flatJson =
            """
            [
              {
                "grupo": "1A",
                "cuatrimestre": "1C",
                "dia": "Lunes",
                "hora_inicio": "08:30",
                "hora_fin": "10:00",
                "asignatura": "Pruebas de Progreso",
                "tipo": "evento",
                "aula": "0.02-Charles Babbage",
                "profesor": ""
              },
              {
                "grupo": "1B",
                "cuatrimestre": "1C",
                "dia": "Lunes",
                "hora_inicio": "08:30",
                "hora_fin": "10:00",
                "asignatura": "Pruebas de Progreso",
                "tipo": "evento",
                "aula": "0.02-Charles Babbage",
                "profesor": "Charles"
              },
              {
                "grupo": "1A",
                "cuatrimestre": "1C",
                "dia": "Miércoles",
                "hora_inicio": "11:30",
                "hora_fin": "13:00",
                "asignatura": "Conferencias",
                "tipo": "evento",
                "aula": "Alan Turing",
                "profesor": ""
              },
              {
                "grupo": "1B",
                "cuatrimestre": "1C",
                "dia": "Miércoles",
                "hora_inicio": "11:30",
                "hora_fin": "13:00",
                "asignatura": "Conferencias",
                "tipo": "evento",
                "aula": "Alan Turing",
                "profesor": "ESI"
              }
            ]
            """
                .trimIndent()

        val result = parser.parseJson(flatJson)
        assertTrue(result.isSuccess)
        val schema = result.getOrThrow()

        val pruebas = schema.subjects.find { it.name == "Pruebas de Progreso" }
        assertNotNull(pruebas)
        assertEquals(1, pruebas!!.theorySlots.size)
        assertEquals("0.02-Charles Babbage", pruebas.theorySlots.first().classroom)

        val conferencias = schema.subjects.find { it.name == "Conferencias" }
        assertNotNull(conferencias)
        assertEquals(1, conferencias!!.theorySlots.size)
        assertEquals("Alan Turing", conferencias.theorySlots.first().classroom)
    }

    private fun resolveDistDir(): File =
        listOf(File("schedules/dist"), File("../schedules/dist")).firstOrNull { it.isDirectory }
            ?: error("Could not locate schedules/dist from ${File(".").absolutePath}")

    @Test
    fun parseJson_distFiles_noDuplicateEventSlots() {
        val distDir = resolveDistDir()

        for (file in listOf(File(distDir, "1C.json"), File(distDir, "2C.json"))) {
            assertTrue("Expected dist file ${file.path} to exist", file.exists())
            val jsonStr = file.readText()
            val result = parser.parseJson(jsonStr)
            assertTrue(result.isSuccess)
            val schema = result.getOrThrow()

            val pruebas = schema.subjects.find { it.name == "Pruebas de Progreso" }
            if (pruebas != null) {
                assertEquals(
                    "Expected exactly 2 slots for Pruebas de Progreso in ${file.name}",
                    2,
                    pruebas.theorySlots.size,
                )
            }

            val conferencias = schema.subjects.find { it.name == "Conferencias" }
            if (conferencias != null) {
                assertEquals(
                    "Expected exactly 1 slot for Conferencias in ${file.name}",
                    1,
                    conferencias.theorySlots.size,
                )
            }
        }
    }

    @Test
    fun parseJson_trimesterAndJsonNamesAliases_parseCorrectly() {
        val jsonStr =
            """
            [
              {
                "grupo": "1A",
                "trimestre": "3T",
                "dia": "Miércoles",
                "hora_inicio": "09:00",
                "hora_fin": "10:30",
                "codigo": "BIO3",
                "asignatura": "Bioquímica III",
                "tipo": "teoría"
              }
            ]
            """
                .trimIndent()

        val result = parser.parseJson(jsonStr)
        assertTrue(result.isSuccess)
        val schema = result.getOrThrow()
        assertEquals(3, schema.semester)
        assertEquals("3º Trimestre", schema.title)
        val subject = schema.years.single().groups.single().subjects.single()
        assertEquals(3, subject.semester)
        assertEquals("BIO3", subject.code)
    }

    @Test
    fun exportToJson_multiPeriodRoundTrip_preservesAllPeriods() {
        val s1 =
            Subject(
                id = 1L,
                code = "T1",
                name = "Term One Subject",
                color = 0xFF4CAF50.toInt(),
                courseGroup = "1º A",
                isActive = true,
                semester = 1,
            )
        val s3 =
            Subject(
                id = 2L,
                code = "T3",
                name = "Term Three Subject",
                color = 0xFF2196F3.toInt(),
                courseGroup = "1º A",
                isActive = true,
                semester = 3,
            )
        val slot1 =
            ClassSlot(1L, 1L, DayOfWeek.MONDAY, LocalTime.of(9, 0), LocalTime.of(10, 30), entryType = EntryType.THEORY)
        val slot3 =
            ClassSlot(2L, 2L, DayOfWeek.FRIDAY, LocalTime.of(11, 0), LocalTime.of(12, 30), entryType = EntryType.THEORY)

        val exported =
            parser.exportToJson(
                subjectsWithSlots = listOf(SubjectWithSlots(s1, listOf(slot1)), SubjectWithSlots(s3, listOf(slot3))),
                periodType = PeriodType.TRIMESTERS,
            )
        assertTrue(exported.contains(""""cuatrimestre": "1T${'"'}"""))
        assertTrue(exported.contains(""""cuatrimestre": "3T${'"'}"""))

        val reimported = parser.parseJson(exported).getOrThrow()
        assertEquals(null, reimported.semester)
        val subjects = reimported.years.single().groups.single().subjects
        assertEquals(1, subjects.first { it.code == "T1" }.semester)
        assertEquals(3, subjects.first { it.code == "T3" }.semester)
    }

    @Test
    fun exportToJson_customPeriodType_formatsCustomTermCodes() {
        val s5 =
            Subject(
                id = 5L,
                code = "C5",
                name = "Custom Period 5",
                color = 0xFF4CAF50.toInt(),
                courseGroup = "1º A",
                isActive = true,
                semester = 5,
            )
        val slot5 =
            ClassSlot(
                5L,
                5L,
                DayOfWeek.TUESDAY,
                LocalTime.of(10, 0),
                LocalTime.of(11, 30),
                entryType = EntryType.THEORY,
            )

        val exported =
            parser.exportToJson(
                subjectsWithSlots = listOf(SubjectWithSlots(s5, listOf(slot5))),
                periodType = PeriodType.CUSTOM,
            )
        assertTrue(exported.contains(""""cuatrimestre": "5P${'"'}"""))
    }

    @Test
    fun parseJson_esiiLabFreeGroupsAndYearCommonSubject_parsesCleanly() {
        val esiiJson =
            """
            [
              {
                "grupo": "1º I (Bilingüe)",
                "cuatrimestre": "1C",
                "dia": "Lunes",
                "hora_inicio": "09:45",
                "hora_fin": "11:15",
                "codigo": "FP1",
                "asignatura": "Fundamentos de Programación I",
                "tipo": "Teoría",
                "aula": "AULA 1.5",
                "profesor": "",
                "es_laboratorio": false,
                "grupo_practicas": ""
              },
              {
                "grupo": "3º",
                "cuatrimestre": "2C",
                "dia": "Miércoles",
                "hora_inicio": "11:35",
                "hora_fin": "13:05",
                "codigo": "API",
                "asignatura": "Aspectos Profesionales de la Informática",
                "tipo": "Teoría",
                "aula": "SOFTW. 5",
                "profesor": "",
                "es_laboratorio": false,
                "grupo_practicas": ""
              },
              {
                "grupo": "4º Tec. Información",
                "cuatrimestre": "1C",
                "dia": "Martes",
                "hora_inicio": "16:00",
                "hora_fin": "17:30",
                "codigo": "TSW",
                "asignatura": "Tecnologías y Sistemas Web",
                "tipo": "Teoría",
                "aula": "SOFTW. 4",
                "profesor": "",
                "es_laboratorio": false,
                "grupo_practicas": ""
              }
            ]
            """
                .trimIndent()

        val schema = parser.parseJson(esiiJson).getOrThrow()
        assertEquals(3, schema.years.size)

        val year1 = schema.years.first { it.name == "1º" }
        assertEquals("I (Bilingüe)", year1.groups.single().name)
        val fp1 = year1.groups.single().subjects.single()
        assertEquals("FP1", fp1.code)
        assertTrue(fp1.labVariants.isEmpty())
        assertEquals(1, fp1.theorySlots.size)

        val year3 = schema.years.first { it.name == "3º" }
        assertTrue(year3.groups.isEmpty())
        val api = year3.subjects.single()
        assertEquals("API", api.code)
        assertEquals(2, api.semester)
        assertTrue(api.labVariants.isEmpty())

        val year4 = schema.years.first { it.name == "4º" }
        assertEquals("Tec. Información", year4.groups.single().name)
        assertEquals("TSW", year4.groups.single().subjects.single().code)
    }

    @Test
    fun toClassSlots_mapsTheoryThenLabVariantsWithOverridesAndSequentialIds() {
        val subject =
            JsonSubject(
                code = "SO",
                name = "Sistemas Operativos",
                theorySlots =
                    listOf(
                        JsonTimeSlot(
                            dayOfWeek = "MONDAY",
                            startTime = "09:00",
                            endTime = "10:30",
                            classroom = "A1.1",
                            entryType = "THEORY",
                            professor = "Prof A",
                        ),
                        JsonTimeSlot(
                            dayOfWeek = "WEDNESDAY",
                            startTime = "11:00",
                            endTime = "12:30",
                            classroom = "A1.2",
                            entryType = "THEORY",
                            professor = "Prof B",
                        ),
                    ),
                labVariants =
                    linkedMapOf(
                        "Lab-A1" to
                            listOf(
                                JsonTimeSlot(
                                    dayOfWeek = "TUESDAY",
                                    startTime = "15:00",
                                    endTime = "17:00",
                                    classroom = "L1",
                                    groupName = "IgnoredGroup",
                                    entryType = "",
                                ),
                                JsonTimeSlot(
                                    dayOfWeek = "THURSDAY",
                                    startTime = "15:00",
                                    endTime = "17:00",
                                    classroom = "L2",
                                    entryType = "THEORY",
                                ),
                            ),
                        "Lab-A2" to
                            listOf(
                                JsonTimeSlot(
                                    dayOfWeek = "FRIDAY",
                                    startTime = "10:00",
                                    endTime = "12:00",
                                    classroom = "L3",
                                    entryType = "LAB",
                                )
                            ),
                    ),
            )

        var nextId = 10L
        val slots = with(parser) { subject.toClassSlots(subjectId = 42L) { nextId++ } }

        assertEquals(5, slots.size)
        assertEquals(15L, nextId)
        assertEquals(listOf(10L, 11L, 12L, 13L, 14L), slots.map { it.id })
        assertTrue(slots.all { it.subjectId == 42L })

        assertEquals(DayOfWeek.MONDAY, slots[0].dayOfWeek)
        assertEquals(EntryType.THEORY, slots[0].entryType)
        assertEquals(null, slots[0].labGroupName)
        assertEquals("Prof A", slots[0].professor)

        assertEquals(DayOfWeek.WEDNESDAY, slots[1].dayOfWeek)
        assertEquals(EntryType.THEORY, slots[1].entryType)

        assertEquals(DayOfWeek.TUESDAY, slots[2].dayOfWeek)
        assertEquals(EntryType.LAB, slots[2].entryType)
        assertEquals("Lab-A1", slots[2].labGroupName)

        assertEquals(DayOfWeek.THURSDAY, slots[3].dayOfWeek)
        assertEquals(EntryType.LAB, slots[3].entryType)
        assertEquals("Lab-A1", slots[3].labGroupName)

        assertEquals(DayOfWeek.FRIDAY, slots[4].dayOfWeek)
        assertEquals(EntryType.LAB, slots[4].entryType)
        assertEquals("Lab-A2", slots[4].labGroupName)
    }

    @Test
    fun toClassSlots_defaultArguments_assignZeroIds() {
        val subject =
            JsonSubject(
                code = "BD",
                name = "Bases de Datos",
                theorySlots = listOf(JsonTimeSlot(dayOfWeek = "MONDAY", startTime = "08:30", endTime = "10:00")),
                labVariants =
                    mapOf(
                        "Lab-1" to listOf(JsonTimeSlot(dayOfWeek = "TUESDAY", startTime = "10:30", endTime = "12:00"))
                    ),
            )

        val slots = with(parser) { subject.toClassSlots() }

        assertEquals(2, slots.size)
        assertTrue(slots.all { it.id == 0L && it.subjectId == 0L })
        assertEquals(EntryType.THEORY, slots[0].entryType)
        assertEquals(EntryType.LAB, slots[1].entryType)
        assertEquals("Lab-1", slots[1].labGroupName)
    }

    @Test
    fun toClassSlots_emptySlotsAndVariants_returnsEmptyWithoutAdvancingId() {
        val emptySubject = JsonSubject(code = "EMPTY", name = "Empty Subject")
        val emptyVariantSubject =
            JsonSubject(
                code = "EMPTY_VAR",
                name = "Empty Variant Subject",
                labVariants = mapOf("Lab-1" to emptyList()),
            )

        var counter = 1L
        val emptyResult = with(parser) { emptySubject.toClassSlots(subjectId = 7L) { counter++ } }
        val emptyVariantResult = with(parser) { emptyVariantSubject.toClassSlots(subjectId = 8L) { counter++ } }

        assertTrue(emptyResult.isEmpty())
        assertTrue(emptyVariantResult.isEmpty())
        assertEquals(1L, counter)
    }

    @Test
    fun parseJson_yearAndGroupFormats_handlesCompactMultiTokenNumericGeneralBlankAndWhitespace() {
        val flatJson =
            """
            [
              {
                "grupo": "1A",
                "cuatrimestre": "1C",
                "dia": "Lunes",
                "hora_inicio": "08:30",
                "hora_fin": "10:00",
                "asignatura": "Compact Upper"
              },
              {
                "grupo": "  2b  ",
                "cuatrimestre": "1C",
                "dia": "Martes",
                "hora_inicio": "08:30",
                "hora_fin": "10:00",
                "asignatura": "Compact Lower"
              },
              {
                "grupo": "1º I (Bilingüe)",
                "cuatrimestre": "1C",
                "dia": "Miércoles",
                "hora_inicio": "08:30",
                "hora_fin": "10:00",
                "asignatura": "Multi Token Bilingual"
              },
              {
                "grupo": "4º Tec. Información",
                "cuatrimestre": "1C",
                "dia": "Jueves",
                "hora_inicio": "08:30",
                "hora_fin": "10:00",
                "asignatura": "Multi Token Specialty"
              },
              {
                "grupo": "3",
                "cuatrimestre": "1C",
                "dia": "Viernes",
                "hora_inicio": "08:30",
                "hora_fin": "10:00",
                "asignatura": "Numeric Only Year"
              },
              {
                "grupo": "General",
                "cuatrimestre": "1C",
                "dia": "Lunes",
                "hora_inicio": "10:00",
                "hora_fin": "11:30",
                "asignatura": "Root General Upper"
              },
              {
                "grupo": "general",
                "cuatrimestre": "1C",
                "dia": "Martes",
                "hora_inicio": "10:00",
                "hora_fin": "11:30",
                "asignatura": "Root General Lower"
              },
              {
                "grupo": "",
                "cuatrimestre": "1C",
                "dia": "Miércoles",
                "hora_inicio": "10:00",
                "hora_fin": "11:30",
                "asignatura": "Root Empty"
              },
              {
                "grupo": "   \t  ",
                "cuatrimestre": "1C",
                "dia": "Jueves",
                "hora_inicio": "10:00",
                "hora_fin": "11:30",
                "asignatura": "Root Blank"
              },
              {
                "grupo": "2   \t  C",
                "cuatrimestre": "1C",
                "dia": "Viernes",
                "hora_inicio": "10:00",
                "hora_fin": "11:30",
                "asignatura": "Irregular Whitespace Numeric"
              },
              {
                "grupo": "4º\t\tIng.   Software",
                "cuatrimestre": "1C",
                "dia": "Lunes",
                "hora_inicio": "11:30",
                "hora_fin": "13:00",
                "asignatura": "Irregular Whitespace Multi Token"
              }
            ]
            """
                .trimIndent()

        val schema = parser.parseJson(flatJson).getOrThrow()

        assertEquals(
            setOf("Root General Upper", "Root General Lower", "Root Empty", "Root Blank"),
            schema.subjects.map { it.name }.toSet(),
        )

        assertEquals(listOf("1º", "2º", "3º", "4º"), schema.years.map { it.name })

        val year1 = schema.years.first { it.name == "1º" }
        assertEquals(listOf("A", "I (Bilingüe)"), year1.groups.map { it.name })
        assertEquals(listOf("Compact Upper"), year1.groups.first { it.name == "A" }.subjects.map { it.name })
        assertEquals(
            listOf("Multi Token Bilingual"),
            year1.groups.first { it.name == "I (Bilingüe)" }.subjects.map { it.name },
        )

        val year2 = schema.years.first { it.name == "2º" }
        assertEquals(listOf("B", "C"), year2.groups.map { it.name })
        assertEquals(listOf("Compact Lower"), year2.groups.first { it.name == "B" }.subjects.map { it.name })
        assertEquals(
            listOf("Irregular Whitespace Numeric"),
            year2.groups.first { it.name == "C" }.subjects.map { it.name },
        )

        val year3 = schema.years.first { it.name == "3º" }
        assertTrue(year3.groups.isEmpty())
        assertEquals(listOf("Numeric Only Year"), year3.subjects.map { it.name })

        val year4 = schema.years.first { it.name == "4º" }
        assertEquals(listOf("Ing. Software", "Tec. Información"), year4.groups.map { it.name })
        assertEquals(
            listOf("Irregular Whitespace Multi Token"),
            year4.groups.first { it.name == "Ing. Software" }.subjects.map { it.name },
        )
        assertEquals(
            listOf("Multi Token Specialty"),
            year4.groups.first { it.name == "Tec. Información" }.subjects.map { it.name },
        )
    }

    @Test
    fun extractTitle_matchesParseJsonAcrossAllFormatsAndEdgeCases() {
        val cases =
            listOf(
                "schema object with title" to
                    """{"version":1,"title":"Custom Engineering Schedule","semester":1,"matters":[]}""",
                "schema object with null title" to """{"version":1,"semester":2,"matters":[]}""",
                "schema object with BOM and whitespace" to
                    "\uFEFF" + """  {"version":1,"title":"BOM Schedule","years":[]} """,
                "empty flat array" to "[]",
                "first semester flat array" to
                    """[{"grupo":"1A","cuatrimestre":"1C","dia":"Lunes","hora_inicio":"09:00","hora_fin":"10:00","asignatura":"A"}]""",
                "second semester flat array" to
                    """[{"grupo":"1A","cuatrimestre":"2C","dia":"Lunes","hora_inicio":"09:00","hora_fin":"10:00","asignatura":"A"}]""",
                "third period fallback flat array" to
                    """[{"grupo":"1A","cuatrimestre":"3C","dia":"Lunes","hora_inicio":"09:00","hora_fin":"10:00","asignatura":"A"}]""",
                "multi-semester flat array" to
                    """[{"cuatrimestre":"1C","asignatura":"A"},{"cuatrimestre":"2C","asignatura":"B"}]""",
                "annual flat array (ANUAL)" to """[{"cuatrimestre":"ANUAL","asignatura":"A"}]""",
                "annual flat array (1A)" to """[{"cuatrimestre":"1A","asignatura":"A"}]""",
                "trimester flat array (2T)" to """[{"cuatrimestre":"2T","asignatura":"A"}]""",
                "trimester alias key (trimestre)" to """[{"trimestre":"T3","asignatura":"A"}]""",
                "quarter flat array (4Q)" to """[{"cuatrimestre":"4Q","asignatura":"A"}]""",
                "quarter alias key (term)" to """[{"term":"Q2","asignatura":"A"}]""",
                "default cuatrimestre omitted" to """[{"grupo":"1A","asignatura":"A"}]""",
            )

        for ((label, payload) in cases) {
            val expected = parser.parseJson(payload).getOrThrow().title
            val actual = parser.extractTitle(payload).getOrThrow()
            assertEquals("Title parity mismatch for $label", expected, actual)
        }

        // Malformed JSON fails in both parseJson and extractTitle
        assertTrue(parser.parseJson("{not-valid-json").isFailure)
        assertTrue(parser.extractTitle("{not-valid-json").isFailure)
        assertTrue(parser.extractTitle("").isFailure)
    }

    @Test
    fun extractTitle_distFiles_matchesParseJson() {
        val distDir = resolveDistDir()
        val distFiles =
            listOf(
                File(distDir, "1C.json"),
                File(distDir, "2C.json"),
                File(distDir, "uclm/esii/1C.json"),
                File(distDir, "uclm/esii/2C.json"),
            )

        for (file in distFiles) {
            assertTrue("Expected dist file ${file.path} to exist", file.exists())
            val payload = file.readText()
            assertEquals(
                "Title mismatch for ${file.path}",
                parser.parseJson(payload).getOrThrow().title,
                parser.extractTitle(payload).getOrThrow(),
            )
        }
    }
}

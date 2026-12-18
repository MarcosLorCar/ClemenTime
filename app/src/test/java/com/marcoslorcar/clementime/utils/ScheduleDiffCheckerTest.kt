package com.marcoslorcar.clementime.utils

import com.marcoslorcar.clementime.data.ClassSlot
import com.marcoslorcar.clementime.data.EntryType
import com.marcoslorcar.clementime.data.Subject
import com.marcoslorcar.clementime.data.SubjectWithSlots
import com.marcoslorcar.clementime.data.importing.model.JsonFlatSlot
import com.marcoslorcar.clementime.data.importing.parser.isLab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalTime

class ScheduleDiffCheckerTest {

    private val sampleSubject = Subject(
        id = 1L,
        code = "FunProg1",
        name = "Fundamentos de Programación 1",
        color = 0xFF4CAF50.toInt(),
        courseGroup = "1A",
        isActive = true,
        semester = 1
    )

    @Test
    fun `findDiffs returns empty list when schedule is unchanged`() {
        val existingSlot = ClassSlot(
            id = 10L,
            subjectId = 1L,
            dayOfWeek = DayOfWeek.MONDAY,
            startTime = LocalTime.of(8, 30),
            endTime = LocalTime.of(10, 0),
            classroom = "John von Neumann - A1.1",
            professor = "Jesus.Serrano",
            entryType = EntryType.THEORY
        )
        val existingSubjectWithSlots = SubjectWithSlots(sampleSubject, listOf(existingSlot))

        val remoteSlot = JsonFlatSlot(
            grupo = "1A",
            cuatrimestre = "1C",
            dia = "Lunes",
            horaInicio = "08:30",
            horaFin = "10:00",
            asignatura = "FunProg1",
            tipo = "teoría",
            aula = "John von Neumann - A1.1",
            profesor = "Jesus.Serrano"
        )

        val diffs = ScheduleDiffChecker.findDiffs(
            existingSubjects = listOf(existingSubjectWithSlots),
            remoteSlots = listOf(remoteSlot),
            currentSemester = 1
        )

        assertTrue(diffs.isEmpty())
    }

    @Test
    fun `findDiffs detects room change`() {
        val existingSlot = ClassSlot(
            id = 10L,
            subjectId = 1L,
            dayOfWeek = DayOfWeek.MONDAY,
            startTime = LocalTime.of(8, 30),
            endTime = LocalTime.of(10, 0),
            classroom = "A1.1",
            professor = "Jesus.Serrano",
            entryType = EntryType.THEORY
        )
        val existingSubjectWithSlots = SubjectWithSlots(sampleSubject, listOf(existingSlot))

        val remoteSlot = JsonFlatSlot(
            grupo = "1A",
            cuatrimestre = "1C",
            dia = "Lunes",
            horaInicio = "08:30",
            horaFin = "10:00",
            asignatura = "FunProg1",
            tipo = "teoría",
            aula = "A1.2",
            profesor = "Jesus.Serrano"
        )

        val diffs = ScheduleDiffChecker.findDiffs(
            existingSubjects = listOf(existingSubjectWithSlots),
            remoteSlots = listOf(remoteSlot),
            currentSemester = 1
        )

        assertEquals(1, diffs.size)
        val diff = diffs.first()
        assertEquals("FunProg1", diff.subjectCode)
        assertEquals(DiffType.MODIFIED, diff.changeType)
        assertNotNull(diff.oldSlot)
        assertNotNull(diff.newSlot)
        assertEquals("A1.1", diff.oldSlot?.classroom)
        assertEquals("A1.2", diff.newSlot?.classroom)
    }

    @Test
    fun `findDiffs detects time change`() {
        val existingSlot = ClassSlot(
            id = 10L,
            subjectId = 1L,
            dayOfWeek = DayOfWeek.MONDAY,
            startTime = LocalTime.of(8, 30),
            endTime = LocalTime.of(10, 0),
            classroom = "A1.1",
            professor = "Jesus.Serrano",
            entryType = EntryType.THEORY
        )
        val existingSubjectWithSlots = SubjectWithSlots(sampleSubject, listOf(existingSlot))

        val remoteSlot = JsonFlatSlot(
            grupo = "1A",
            cuatrimestre = "1C",
            dia = "Lunes",
            horaInicio = "09:00",
            horaFin = "10:30",
            asignatura = "FunProg1",
            tipo = "teoría",
            aula = "A1.1",
            profesor = "Jesus.Serrano"
        )

        val diffs = ScheduleDiffChecker.findDiffs(
            existingSubjects = listOf(existingSubjectWithSlots),
            remoteSlots = listOf(remoteSlot),
            currentSemester = 1
        )

        assertEquals(1, diffs.size)
        val diff = diffs.first()
        assertEquals("FunProg1", diff.subjectCode)
        assertEquals(DiffType.MODIFIED, diff.changeType)
        assertEquals(LocalTime.of(8, 30), diff.oldSlot?.startTime)
        assertEquals(LocalTime.of(10, 0), diff.oldSlot?.endTime)
        assertEquals(LocalTime.of(9, 0), diff.newSlot?.startTime)
        assertEquals(LocalTime.of(10, 30), diff.newSlot?.endTime)
    }

    @Test
    fun `findDiffs detects added slot`() {
        val existingSlot = ClassSlot(
            id = 10L,
            subjectId = 1L,
            dayOfWeek = DayOfWeek.MONDAY,
            startTime = LocalTime.of(8, 30),
            endTime = LocalTime.of(10, 0),
            classroom = "A1.1",
            entryType = EntryType.THEORY
        )
        val existingSubjectWithSlots = SubjectWithSlots(sampleSubject, listOf(existingSlot))

        val remoteSlot1 = JsonFlatSlot(
            grupo = "1A",
            cuatrimestre = "1C",
            dia = "Lunes",
            horaInicio = "08:30",
            horaFin = "10:00",
            asignatura = "FunProg1",
            tipo = "teoría",
            aula = "A1.1"
        )
        val remoteSlot2 = JsonFlatSlot(
            grupo = "1A",
            cuatrimestre = "1C",
            dia = "Miércoles",
            horaInicio = "11:30",
            horaFin = "13:00",
            asignatura = "FunProg1",
            tipo = "teoría",
            aula = "A1.1"
        )

        val diffs = ScheduleDiffChecker.findDiffs(
            existingSubjects = listOf(existingSubjectWithSlots),
            remoteSlots = listOf(remoteSlot1, remoteSlot2),
            currentSemester = 1
        )

        assertEquals(1, diffs.size)
        val diff = diffs.first()
        assertEquals(DiffType.ADDED, diff.changeType)
        assertNull(diff.oldSlot)
        assertNotNull(diff.newSlot)
        assertEquals(DayOfWeek.WEDNESDAY, diff.newSlot?.dayOfWeek)
    }

    @Test
    fun `findDiffs detects removed slot`() {
        val existingSlot1 = ClassSlot(
            id = 10L,
            subjectId = 1L,
            dayOfWeek = DayOfWeek.MONDAY,
            startTime = LocalTime.of(8, 30),
            endTime = LocalTime.of(10, 0),
            classroom = "A1.1",
            entryType = EntryType.THEORY
        )
        val existingSlot2 = ClassSlot(
            id = 11L,
            subjectId = 1L,
            dayOfWeek = DayOfWeek.WEDNESDAY,
            startTime = LocalTime.of(11, 30),
            endTime = LocalTime.of(13, 0),
            classroom = "A1.1",
            entryType = EntryType.THEORY
        )
        val existingSubjectWithSlots = SubjectWithSlots(sampleSubject, listOf(existingSlot1, existingSlot2))

        val remoteSlot = JsonFlatSlot(
            grupo = "1A",
            cuatrimestre = "1C",
            dia = "Lunes",
            horaInicio = "08:30",
            horaFin = "10:00",
            asignatura = "FunProg1",
            tipo = "teoría",
            aula = "A1.1"
        )

        val diffs = ScheduleDiffChecker.findDiffs(
            existingSubjects = listOf(existingSubjectWithSlots),
            remoteSlots = listOf(remoteSlot),
            currentSemester = 1
        )

        assertEquals(1, diffs.size)
        val diff = diffs.first()
        assertEquals(DiffType.REMOVED, diff.changeType)
        assertEquals(false, diff.isSubjectMissingUpstream)
        assertNotNull(diff.oldSlot)
        assertNull(diff.newSlot)
        assertEquals(DayOfWeek.WEDNESDAY, diff.oldSlot?.dayOfWeek)
    }

    @Test
    fun `findDiffs flags removed slots as missing upstream when subject disappears in new syllabus`() {
        val existingSlot = ClassSlot(
            id = 10L,
            subjectId = 1L,
            dayOfWeek = DayOfWeek.MONDAY,
            startTime = LocalTime.of(8, 30),
            endTime = LocalTime.of(10, 0),
            classroom = "A1.1",
            entryType = EntryType.THEORY
        )
        val existingSubjectWithSlots = SubjectWithSlots(sampleSubject, listOf(existingSlot))

        // Remote schedule only contains brand-new syllabus subjects.
        val newSyllabusRemoteSlot = JsonFlatSlot(
            grupo = "1A",
            cuatrimestre = "1C",
            dia = "Martes",
            horaInicio = "10:00",
            horaFin = "11:30",
            codigo = "NewProg1",
            asignatura = "Programación Moderna I",
            tipo = "teoría",
            aula = "A2.1"
        )

        val diffs = ScheduleDiffChecker.findDiffs(
            existingSubjects = listOf(existingSubjectWithSlots),
            remoteSlots = listOf(newSyllabusRemoteSlot),
            currentSemester = 1
        )

        assertEquals(1, diffs.size)
        val diff = diffs.single()
        assertEquals(DiffType.REMOVED, diff.changeType)
        assertTrue(diff.isSubjectMissingUpstream)
        assertNotNull(diff.oldSlot)
        assertNull(diff.newSlot)
    }

    @Test
    fun `findDiffs ignores manually edited subject when upstream remote slots are unchanged`() {
        // Student manually moved their FunProg1 slot to Friday 12:00-13:30 in Room
        val manuallyMovedSlot = ClassSlot(
            id = 10L,
            subjectId = 1L,
            dayOfWeek = DayOfWeek.FRIDAY,
            startTime = LocalTime.of(12, 0),
            endTime = LocalTime.of(13, 30),
            classroom = "Custom Room",
            professor = "Jesus.Serrano",
            entryType = EntryType.THEORY
        )
        val existingSubjectWithSlots = SubjectWithSlots(sampleSubject, listOf(manuallyMovedSlot))

        val initialRemoteSlots = listOf(
            JsonFlatSlot(
                grupo = "1A",
                cuatrimestre = "1C",
                dia = "Lunes",
                horaInicio = "08:30",
                horaFin = "10:00",
                codigo = "FunProg1",
                asignatura = "Fundamentos de Programación 1",
                tipo = "teoría",
                aula = "A1.1",
                profesor = "Jesus.Serrano"
            )
        )

        val previousRemoteHashes = ScheduleDiffChecker.computeRemoteSubjectHashes(
            existingSubjects = listOf(existingSubjectWithSlots),
            remoteSlots = initialRemoteSlots,
            currentSemester = 1
        )

        // New remote JSON updates another subject, while FunProg1 remains identical upstream
        val newRemoteSlots = initialRemoteSlots + JsonFlatSlot(
            grupo = "1A",
            cuatrimestre = "1C",
            dia = "Martes",
            horaInicio = "10:00",
            horaFin = "11:30",
            codigo = "Cálculo",
            asignatura = "Cálculo",
            tipo = "teoría",
            aula = "B2.1"
        )

        val diffs = ScheduleDiffChecker.findDiffs(
            existingSubjects = listOf(existingSubjectWithSlots),
            remoteSlots = newRemoteSlots,
            currentSemester = 1,
            previousRemoteSubjectHashes = previousRemoteHashes
        )

        assertTrue(diffs.isEmpty())
    }

    @Test
    fun `findDiffs alerts manually edited subject if upstream remote slots actually change`() {
        val manuallyMovedSlot = ClassSlot(
            id = 10L,
            subjectId = 1L,
            dayOfWeek = DayOfWeek.FRIDAY,
            startTime = LocalTime.of(12, 0),
            endTime = LocalTime.of(13, 30),
            classroom = "Custom Room",
            professor = "Jesus.Serrano",
            entryType = EntryType.THEORY
        )
        val existingSubjectWithSlots = SubjectWithSlots(sampleSubject, listOf(manuallyMovedSlot))

        val initialRemoteSlots = listOf(
            JsonFlatSlot(
                grupo = "1A",
                cuatrimestre = "1C",
                dia = "Lunes",
                horaInicio = "08:30",
                horaFin = "10:00",
                codigo = "FunProg1",
                asignatura = "Fundamentos de Programación 1",
                tipo = "teoría",
                aula = "A1.1",
                profesor = "Jesus.Serrano"
            )
        )

        val previousRemoteHashes = ScheduleDiffChecker.computeRemoteSubjectHashes(
            existingSubjects = listOf(existingSubjectWithSlots),
            remoteSlots = initialRemoteSlots,
            currentSemester = 1
        )

        // Now the university actually changes FunProg1's official classroom
        val updatedRemoteSlots = listOf(
            initialRemoteSlots.first().copy(aula = "A2.4")
        )

        val diffs = ScheduleDiffChecker.findDiffs(
            existingSubjects = listOf(existingSubjectWithSlots),
            remoteSlots = updatedRemoteSlots,
            currentSemester = 1,
            previousRemoteSubjectHashes = previousRemoteHashes
        )

        assertEquals(1, diffs.size)
        assertEquals("FunProg1", diffs.first().subjectCode)
        assertEquals("A2.4", diffs.first().newSlot?.classroom)
    }

    @Test
    fun `findDiffs isolates third trimester slots from earlier periods`() {
        val term3Subject = sampleSubject.copy(id = 3L, code = "OPT3", name = "Optativa III", semester = 3)
        val existingSlot = ClassSlot(
            id = 30L,
            subjectId = 3L,
            dayOfWeek = DayOfWeek.WEDNESDAY,
            startTime = LocalTime.of(10, 0),
            endTime = LocalTime.of(11, 30),
            classroom = "B1.1",
            entryType = EntryType.THEORY
        )
        val remoteSlots = listOf(
            JsonFlatSlot(
                grupo = "1A",
                cuatrimestre = "1T",
                dia = "Lunes",
                horaInicio = "08:30",
                horaFin = "10:00",
                codigo = "OPT3",
                asignatura = "Optativa III",
                tipo = "teoría",
                aula = "A1.1"
            ),
            JsonFlatSlot(
                grupo = "1A",
                cuatrimestre = "3T",
                dia = "Miércoles",
                horaInicio = "10:00",
                horaFin = "11:30",
                codigo = "OPT3",
                asignatura = "Optativa III",
                tipo = "teoría",
                aula = "B2.5"
            )
        )

        val diffs = ScheduleDiffChecker.findDiffs(
            existingSubjects = listOf(SubjectWithSlots(term3Subject, listOf(existingSlot))),
            remoteSlots = remoteSlots,
            currentSemester = 3
        )

        assertEquals(1, diffs.size)
        assertEquals(DiffType.MODIFIED, diffs.first().changeType)
        assertEquals("B1.1", diffs.first().oldSlot?.classroom)
        assertEquals("B2.5", diffs.first().newSlot?.classroom)
    }

    @Test
    fun `findDiffs populates structured snapshots and diff preview preserves theory and weekend slots`() {
        val existingTheory = ClassSlot(
            id = 40L,
            subjectId = 1L,
            dayOfWeek = DayOfWeek.MONDAY,
            startTime = LocalTime.of(9, 0),
            endTime = LocalTime.of(11, 0),
            classroom = "A1.1",
            professor = "Prof. Ada",
            entryType = EntryType.THEORY
        )
        val remoteSlots = listOf(
            JsonFlatSlot(
                grupo = "1A",
                cuatrimestre = "1C",
                dia = "Sábado",
                horaInicio = "10:00",
                horaFin = "12:00",
                codigo = "FunProg1",
                asignatura = "Fundamentos de Programación 1",
                tipo = "teoría",
                aula = "A2.3",
                profesor = "Prof. Ada"
            ),
            JsonFlatSlot(
                grupo = "1A",
                cuatrimestre = "1C",
                dia = "Jueves",
                horaInicio = "15:30",
                horaFin = "17:30",
                codigo = "FunProg1",
                asignatura = "Fundamentos de Programación 1",
                tipo = "laboratorio",
                esLaboratorio = true,
                aula = "Lab 3",
                grupoPracticas = "L1"
            )
        )

        val diffs = ScheduleDiffChecker.findDiffs(
            existingSubjects = listOf(SubjectWithSlots(sampleSubject, listOf(existingTheory))),
            remoteSlots = remoteSlots,
            currentSemester = 1
        )

        assertEquals(2, diffs.size)
        val modified = diffs.first { it.changeType == DiffType.MODIFIED }
        val addedLab = diffs.first { it.changeType == DiffType.ADDED }

        assertEquals(EntryType.THEORY, modified.oldSlot?.entryType)
        assertEquals(DayOfWeek.MONDAY, modified.oldSlot?.dayOfWeek)
        assertEquals(EntryType.THEORY, modified.newSlot?.entryType)
        assertEquals(DayOfWeek.SATURDAY, modified.newSlot?.dayOfWeek)
        assertEquals(EntryType.LAB, addedLab.newSlot?.entryType)
        assertEquals(DayOfWeek.THURSDAY, addedLab.newSlot?.dayOfWeek)

        val (beforeSlots, afterSlots, highlighted) =
            com.marcoslorcar.clementime.ui.screens.scheduleimport.buildSlotsFromDiffs(diffs)

        assertEquals(1, beforeSlots.size)
        assertEquals(EntryType.THEORY, beforeSlots.single().second.entryType)
        assertEquals(DayOfWeek.MONDAY, beforeSlots.single().second.dayOfWeek)
        assertEquals(sampleSubject.color, beforeSlots.single().first.color)

        assertEquals(2, afterSlots.size)
        assertEquals(2, highlighted.size)
        val afterTheory = afterSlots.first { it.second.dayOfWeek == DayOfWeek.SATURDAY }
        val afterLab = afterSlots.first { it.second.dayOfWeek == DayOfWeek.THURSDAY }
        assertEquals(EntryType.THEORY, afterTheory.second.entryType)
        assertEquals(EntryType.LAB, afterLab.second.entryType)
    }

    @Test
    fun `formatDiffSlotDetail formats weekday and metadata in English and Spanish`() {
        val snapshot = DiffSlotSnapshot(
            dayOfWeek = DayOfWeek.WEDNESDAY,
            startTime = LocalTime.of(8, 30),
            endTime = LocalTime.of(10, 0),
            classroom = "A1.1",
            professor = "Prof. Ada"
        )
        val en = com.marcoslorcar.clementime.ui.screens.scheduleimport.formatDiffSlotDetail(
            snapshot = snapshot,
            locale = java.util.Locale.ENGLISH,
            roomFormatted = "Room: A1.1",
            profFormatted = "Prof: Prof. Ada"
        )
        val es = com.marcoslorcar.clementime.ui.screens.scheduleimport.formatDiffSlotDetail(
            snapshot = snapshot,
            locale = java.util.Locale.forLanguageTag("es"),
            roomFormatted = "Aula: A1.1",
            profFormatted = "Prof: Prof. Ada"
        )
        assertEquals("Wednesday 08:30 - 10:00 (Room: A1.1, Prof: Prof. Ada)", en)
        assertEquals("Miércoles 08:30 - 10:00 (Aula: A1.1, Prof: Prof. Ada)", es)
    }

    @Test
    fun `evaluateRemoteSchedule deduplicates slot matched by both codigo and asignatura while preserving duplicate remote slots in order`() {
        val subject = sampleSubject.copy(
            code = "SO",
            name = "Sistemas Operativos",
            courseGroup = "1A"
        )
        val existingSlot = ClassSlot(
            id = 50L,
            subjectId = 1L,
            dayOfWeek = DayOfWeek.MONDAY,
            startTime = LocalTime.of(8, 30),
            endTime = LocalTime.of(10, 0),
            classroom = "A1.1",
            professor = "Prof. Ada",
            entryType = EntryType.THEORY
        )
        val remoteSlot1 = JsonFlatSlot(
            grupo = "1A",
            cuatrimestre = "1C",
            dia = "Lunes",
            horaInicio = "08:30",
            horaFin = "10:00",
            codigo = "SO",
            asignatura = "Sistemas Operativos",
            tipo = "teoría",
            aula = "A1.1",
            profesor = "Prof. Ada"
        )
        val remoteSlot2 = remoteSlot1.copy(
            dia = "Miércoles",
            horaInicio = "11:30",
            horaFin = "13:00",
            aula = "A1.2"
        )
        val duplicateRemoteSlot = remoteSlot2.copy()

        val evaluation = ScheduleDiffChecker.evaluateRemoteSchedule(
            existingSubjects = listOf(SubjectWithSlots(subject, listOf(existingSlot))),
            remoteSlots = listOf(remoteSlot1, remoteSlot2, duplicateRemoteSlot),
            currentSemester = 1
        )

        // remoteSlot1 matches both byCode["SO"] and byAsignatura["SISTEMAS OPERATIVOS"],
        // so it must be deduplicated and matched once against existingSlot.
        // remoteSlot2 and duplicateRemoteSlot are at distinct indices, so both appear as ADDED in order.
        assertEquals(2, evaluation.diffs.size)
        assertTrue(evaluation.diffs.all { it.changeType == DiffType.ADDED })
        assertEquals(DayOfWeek.WEDNESDAY, evaluation.diffs[0].newSlot?.dayOfWeek)
        assertEquals(DayOfWeek.WEDNESDAY, evaluation.diffs[1].newSlot?.dayOfWeek)
        assertEquals(
            ScheduleDiffChecker.computeRemoteSubjectHashes(
                existingSubjects = listOf(SubjectWithSlots(subject, listOf(existingSlot))),
                remoteSlots = listOf(remoteSlot1, remoteSlot2, duplicateRemoteSlot),
                currentSemester = 1
            ),
            evaluation.currentSubjectHashes
        )
    }

    @Test
    fun `findDiffs supports bidirectional substring group matching`() {
        val narrowSubject = sampleSubject.copy(id = 1L, code = "ALG", name = "Álgebra", courseGroup = "1A")
        val wideSubject = sampleSubject.copy(id = 2L, code = "CALC", name = "Cálculo", courseGroup = "1A - 1B")

        val remoteSlots = listOf(
            JsonFlatSlot(
                grupo = "Grupo 1º A - 1º B",
                cuatrimestre = "1C",
                dia = "Lunes",
                horaInicio = "09:00",
                horaFin = "10:30",
                codigo = "ALG",
                asignatura = "Álgebra",
                tipo = "teoría",
                aula = "A1.1"
            ),
            JsonFlatSlot(
                grupo = "Grado 1.-A Bilingüe",
                cuatrimestre = "1C",
                dia = "Martes",
                horaInicio = "10:30",
                horaFin = "12:00",
                codigo = "CALC",
                asignatura = "Cálculo",
                tipo = "teoría",
                aula = "A1.2"
            ),
            JsonFlatSlot(
                grupo = "2B",
                cuatrimestre = "1C",
                dia = "Viernes",
                horaInicio = "12:00",
                horaFin = "13:30",
                codigo = "ALG",
                asignatura = "Álgebra",
                tipo = "teoría",
                aula = "B2.1"
            )
        )

        val diffs = ScheduleDiffChecker.findDiffs(
            existingSubjects = listOf(
                SubjectWithSlots(narrowSubject, emptyList()),
                SubjectWithSlots(wideSubject, emptyList())
            ),
            remoteSlots = remoteSlots,
            currentSemester = 1
        )

        assertEquals(2, diffs.size)
        assertEquals("ALG", diffs[0].subjectCode)
        assertEquals(DayOfWeek.MONDAY, diffs[0].newSlot?.dayOfWeek)
        assertEquals("CALC", diffs[1].subjectCode)
        assertEquals(DayOfWeek.TUESDAY, diffs[1].newSlot?.dayOfWeek)
    }

    @Test
    fun `findDiffs falls back to asignatura when remote or subject codigo is blank`() {
        val subjectMatchedByName = sampleSubject.copy(
            id = 1L,
            code = "CALC1",
            name = "Cálculo I",
            courseGroup = "1A"
        )
        val subjectWithBlankCode = sampleSubject.copy(
            id = 2L,
            code = "",
            name = "Física Aplicada",
            courseGroup = "1A"
        )

        val remoteSlots = listOf(
            JsonFlatSlot(
                grupo = "1A",
                cuatrimestre = "1C",
                dia = "Lunes",
                horaInicio = "08:30",
                horaFin = "10:00",
                codigo = "",
                asignatura = "Calculo I",
                tipo = "teoría",
                aula = "A1.1"
            ),
            JsonFlatSlot(
                grupo = "1A",
                cuatrimestre = "1C",
                dia = "Jueves",
                horaInicio = "10:00",
                horaFin = "11:30",
                codigo = "",
                asignatura = "Física Aplicada",
                tipo = "teoría",
                aula = "A2.2"
            )
        )

        val diffs = ScheduleDiffChecker.findDiffs(
            existingSubjects = listOf(
                SubjectWithSlots(subjectMatchedByName, emptyList()),
                SubjectWithSlots(subjectWithBlankCode, emptyList())
            ),
            remoteSlots = remoteSlots,
            currentSemester = 1
        )

        assertEquals(2, diffs.size)
        assertEquals("CALC1", diffs[0].subjectCode)
        assertEquals(DayOfWeek.MONDAY, diffs[0].newSlot?.dayOfWeek)
        assertEquals("Física Aplicada", diffs[1].subjectCode)
        assertEquals(DayOfWeek.THURSDAY, diffs[1].newSlot?.dayOfWeek)
    }

    @Test
    fun `findDiffs filters lab slots by selectedLabGroup case-insensitively while keeping theory and unlabeled labs`() {
        val subjectWithLabGroup = sampleSubject.copy(
            code = "EDI",
            name = "Estructura de Datos",
            courseGroup = "1A",
            selectedLabGroup = "l1"
        )
        val remoteSlots = listOf(
            JsonFlatSlot(
                grupo = "1A",
                cuatrimestre = "1C",
                dia = "Lunes",
                horaInicio = "09:00",
                horaFin = "10:30",
                codigo = "EDI",
                asignatura = "Estructura de Datos",
                tipo = "teoría",
                aula = "A1.1"
            ),
            JsonFlatSlot(
                grupo = "1A",
                cuatrimestre = "1C",
                dia = "Martes",
                horaInicio = "15:00",
                horaFin = "17:00",
                codigo = "EDI",
                asignatura = "Estructura de Datos",
                tipo = "laboratorio",
                esLaboratorio = true,
                aula = "Lab 1",
                grupoPracticas = "L1"
            ),
            JsonFlatSlot(
                grupo = "1A",
                cuatrimestre = "1C",
                dia = "Miércoles",
                horaInicio = "15:00",
                horaFin = "17:00",
                codigo = "EDI",
                asignatura = "Estructura de Datos",
                tipo = "laboratorio",
                esLaboratorio = true,
                aula = "Lab 2",
                grupoPracticas = "L2"
            ),
            JsonFlatSlot(
                grupo = "1A",
                cuatrimestre = "1C",
                dia = "Jueves",
                horaInicio = "17:00",
                horaFin = "19:00",
                codigo = "EDI",
                asignatura = "Estructura de Datos",
                tipo = "laboratorio",
                esLaboratorio = true,
                aula = "Lab 3",
                grupoPracticas = ""
            )
        )

        val diffs = ScheduleDiffChecker.findDiffs(
            existingSubjects = listOf(SubjectWithSlots(subjectWithLabGroup, emptyList())),
            remoteSlots = remoteSlots,
            currentSemester = 1
        )

        assertEquals(3, diffs.size)
        assertEquals(
            listOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.THURSDAY),
            diffs.map { it.newSlot?.dayOfWeek }
        )
    }

    @Test
    fun `normalizeGroup matches baseline nine-replace implementation across representative inputs`() {
        val inputs = listOf(
            null,
            "",
            "   ",
            "1A",
            "1º A",
            "1ª B",
            "Grupo 1º A",
            "Grado 1.-A Bilingüe",
            "GRUPO 2º B BILINGUE",
            "  Grado 3.-C  ",
            "1A - 1B",
            "\tGrupo 1ºA\n",
            "Grupo",
            "Bilingüe 4ª-D."
        )

        for (input in inputs) {
            assertEquals(
                "Mismatch for input=$input",
                BaselineScheduleDiffReference.normalizeGroup(input),
                com.marcoslorcar.clementime.data.importing.parser.normalizeGroup(input)
            )
        }
    }

    @Test
    fun `evaluateRemoteSchedule matches baseline hashes and diffs across exact modified added removed lab and substring cases`() {
        val subjects = listOf(
            // 1. Exact + modified (same day) + modified (same time) + removed + added + lab filtering
            SubjectWithSlots(
                subject = sampleSubject.copy(
                    id = 1L,
                    code = "PRO1",
                    name = "Programación I",
                    courseGroup = "1º A",
                    selectedLabGroup = "L1"
                ),
                slots = listOf(
                    ClassSlot(101L, 1L, DayOfWeek.MONDAY, LocalTime.of(8, 30), LocalTime.of(10, 0), "A1.1", "Prof. A", EntryType.THEORY),
                    ClassSlot(102L, 1L, DayOfWeek.TUESDAY, LocalTime.of(10, 0), LocalTime.of(11, 30), "A1.1", "Prof. A", EntryType.THEORY),
                    ClassSlot(103L, 1L, DayOfWeek.WEDNESDAY, LocalTime.of(12, 0), LocalTime.of(13, 30), "A1.2", "Prof. A", EntryType.THEORY),
                    ClassSlot(
                        id = 104L,
                        subjectId = 1L,
                        dayOfWeek = DayOfWeek.THURSDAY,
                        startTime = LocalTime.of(15, 0),
                        endTime = LocalTime.of(17, 0),
                        classroom = "Lab 1",
                        professor = "Prof. B",
                        entryType = EntryType.LAB,
                        labGroupName = "L1"
                    ),
                    ClassSlot(105L, 1L, DayOfWeek.FRIDAY, LocalTime.of(8, 30), LocalTime.of(10, 0), "A1.9", "Prof. A", EntryType.THEORY)
                )
            ),
            // 2. Substring group match & blank remote codigo fallback
            SubjectWithSlots(
                subject = sampleSubject.copy(
                    id = 2L,
                    code = "CALC",
                    name = "Cálculo Infinitesimal",
                    courseGroup = "1A"
                ),
                slots = listOf(
                    ClassSlot(201L, 2L, DayOfWeek.MONDAY, LocalTime.of(11, 30), LocalTime.of(13, 0), "B1.1", "Prof. C", EntryType.THEORY)
                )
            ),
            // 3. Discontinued subject (missing upstream)
            SubjectWithSlots(
                subject = sampleSubject.copy(
                    id = 3L,
                    code = "OLD1",
                    name = "Asignatura Antigua",
                    courseGroup = "1A"
                ),
                slots = listOf(
                    ClassSlot(301L, 3L, DayOfWeek.FRIDAY, LocalTime.of(10, 0), LocalTime.of(11, 30), "C1.1", null, EntryType.THEORY)
                )
            ),
            // 4. Inactive subject (must be ignored)
            SubjectWithSlots(
                subject = sampleSubject.copy(
                    id = 4L,
                    code = "INACT",
                    name = "Inactiva",
                    courseGroup = "1A",
                    isActive = false
                ),
                slots = listOf(
                    ClassSlot(401L, 4L, DayOfWeek.MONDAY, LocalTime.of(8, 30), LocalTime.of(10, 0), "D1.1", null, EntryType.THEORY)
                )
            ),
            // 5. Unchanged hash subject with manual edit (must be skipped)
            SubjectWithSlots(
                subject = sampleSubject.copy(
                    id = 5L,
                    code = "FIS1",
                    name = "Física I",
                    courseGroup = "1A"
                ),
                slots = listOf(
                    ClassSlot(501L, 5L, DayOfWeek.FRIDAY, LocalTime.of(18, 0), LocalTime.of(19, 30), "Manual", null, EntryType.THEORY)
                )
            )
        )

        val remoteSlots = listOf(
            // Exact match for PRO1
            JsonFlatSlot("Grado 1.-A Bilingüe", "1C", "Lunes", "08:30", "10:00", "PRO1", "Programación I", "teoría", "A1.1", "Prof. A"),
            // Modified (same day) for PRO1
            JsonFlatSlot("Grupo 1º A", "1C", "Martes", "10:00", "11:30", "PRO1", "Programación I", "teoría", "A2.5", "Prof. A"),
            // Modified (same time, moved day) for PRO1
            JsonFlatSlot("1A", "1C", "Jueves", "12:00", "13:30", "PRO1", "Programación I", "teoría", "A1.2", "Prof. A"),
            // Lab L1 modified classroom
            JsonFlatSlot("1A", "1C", "Jueves", "15:00", "17:00", "PRO1", "Programación I", "laboratorio", "Lab 9", "Prof. B", true, "l1"),
            // Lab L2 filtered out
            JsonFlatSlot("1A", "1C", "Viernes", "15:00", "17:00", "PRO1", "Programación I", "laboratorio", "Lab 2", "Prof. B", true, "L2"),
            // Added lab for PRO1
            JsonFlatSlot("1A", "1C", "Lunes", "16:00", "18:00", "PRO1", "Programación I", "laboratorio", "Lab 4", "Prof. B", true, "L1"),
            // Substring group + blank codigo fallback for CALC
            JsonFlatSlot("1A-1B", "1C", "Lunes", "11:30", "13:00", "", "Calculo Infinitesimal", "teoría", "B2.2", "Prof. C"),
            // Wrong semester slot (ignored)
            JsonFlatSlot("1A", "2C", "Lunes", "08:30", "10:00", "OLD1", "Asignatura Antigua", "teoría", "C1.1", ""),
            // Unchanged upstream slot for FIS1
            JsonFlatSlot("1A", "1C", "Miércoles", "08:30", "10:00", "FIS1", "Física I", "teoría", "F1.1", "Prof. F")
        )

        val previousHashes = mapOf(
            ScheduleDiffChecker.subjectKey("FIS1", "Física I", "1A") to
                BaselineScheduleDiffReference.computeRemoteSubjectHashes(subjects, remoteSlots, 1)
                    .getValue(ScheduleDiffChecker.subjectKey("FIS1", "Física I", "1A"))
        )

        val baselineHashes = BaselineScheduleDiffReference.computeRemoteSubjectHashes(subjects, remoteSlots, 1)
        val baselineDiffs = BaselineScheduleDiffReference.findDiffs(subjects, remoteSlots, 1, previousHashes)

        val evaluation = ScheduleDiffChecker.evaluateRemoteSchedule(subjects, remoteSlots, 1, previousHashes)

        assertEquals(baselineHashes, evaluation.currentSubjectHashes)
        assertEquals(baselineDiffs, evaluation.diffs)
        assertEquals(baselineHashes, ScheduleDiffChecker.computeRemoteSubjectHashes(subjects, remoteSlots, 1))
        assertEquals(baselineDiffs, ScheduleDiffChecker.findDiffs(subjects, remoteSlots, 1, previousHashes))
    }

    @Test
    fun `benchmark indexed single-pass engine against baseline on 287-slot and 1000-slot datasets`() {
        val smallDataset = buildSyntheticDataset(subjectCount = 10, totalRemoteSlots = 287)
        val largeDataset = buildSyntheticDataset(subjectCount = 50, totalRemoteSlots = 1_000)

        // Verify parity on both benchmark datasets before measuring.
        for (dataset in listOf(smallDataset, largeDataset)) {
            val baselineHashes = BaselineScheduleDiffReference.computeRemoteSubjectHashes(
                dataset.subjects,
                dataset.remoteSlots,
                currentSemester = 1
            )
            val baselineDiffs = BaselineScheduleDiffReference.findDiffs(
                dataset.subjects,
                dataset.remoteSlots,
                currentSemester = 1,
                previousRemoteSubjectHashes = dataset.previousHashes
            )
            val optimized = ScheduleDiffChecker.evaluateRemoteSchedule(
                dataset.subjects,
                dataset.remoteSlots,
                currentSemester = 1,
                previousRemoteSubjectHashes = dataset.previousHashes
            )
            assertEquals(baselineHashes, optimized.currentSubjectHashes)
            assertEquals(baselineDiffs, optimized.diffs)
        }

        // Warmup JVM JIT
        repeat(5) {
            BaselineScheduleDiffReference.evaluateLikeOldWorker(
                smallDataset.subjects,
                smallDataset.remoteSlots,
                1,
                smallDataset.previousHashes
            )
            ScheduleDiffChecker.evaluateRemoteSchedule(
                smallDataset.subjects,
                smallDataset.remoteSlots,
                1,
                smallDataset.previousHashes
            )
        }

        val smallBaselineMedianNs = measureMedianNanos(iterations = 15) {
            BaselineScheduleDiffReference.evaluateLikeOldWorker(
                smallDataset.subjects,
                smallDataset.remoteSlots,
                1,
                smallDataset.previousHashes
            )
        }
        val smallOptimizedMedianNs = measureMedianNanos(iterations = 15) {
            ScheduleDiffChecker.evaluateRemoteSchedule(
                smallDataset.subjects,
                smallDataset.remoteSlots,
                1,
                smallDataset.previousHashes
            )
        }

        val largeBaselineMedianNs = measureMedianNanos(iterations = 9) {
            BaselineScheduleDiffReference.evaluateLikeOldWorker(
                largeDataset.subjects,
                largeDataset.remoteSlots,
                1,
                largeDataset.previousHashes
            )
        }
        val largeOptimizedMedianNs = measureMedianNanos(iterations = 9) {
            ScheduleDiffChecker.evaluateRemoteSchedule(
                largeDataset.subjects,
                largeDataset.remoteSlots,
                1,
                largeDataset.previousHashes
            )
        }

        val smallSpeedup = smallBaselineMedianNs.toDouble() / smallOptimizedMedianNs.coerceAtLeast(1L).toDouble()
        val largeSpeedup = largeBaselineMedianNs.toDouble() / largeOptimizedMedianNs.coerceAtLeast(1L).toDouble()
        println(
            "ScheduleDiffChecker benchmark (10 subj x 287 slots): " +
                "baseline=${smallBaselineMedianNs / 1_000_000.0} ms, " +
                "optimized=${smallOptimizedMedianNs / 1_000_000.0} ms, " +
                "speedup=${"%.2f".format(smallSpeedup)}x"
        )
        println(
            "ScheduleDiffChecker benchmark (50 subj x 1000 slots): " +
                "baseline=${largeBaselineMedianNs / 1_000_000.0} ms, " +
                "optimized=${largeOptimizedMedianNs / 1_000_000.0} ms, " +
                "speedup=${"%.2f".format(largeSpeedup)}x"
        )

        // Regression guard: indexed single-pass must beat the O(3 * S * R) baseline decisively.
        assertTrue(
            "Expected optimized 10x287 pass to be faster than baseline " +
                "(baseline=${smallBaselineMedianNs}ns, optimized=${smallOptimizedMedianNs}ns)",
            smallOptimizedMedianNs < smallBaselineMedianNs
        )
        assertTrue(
            "Expected >= 3x speedup on 50 subjects x 1,000 slots " +
                "(actual=${"%.2f".format(largeSpeedup)}x, baseline=${largeBaselineMedianNs}ns, optimized=${largeOptimizedMedianNs}ns)",
            largeSpeedup >= 3.0
        )
    }

    private data class SyntheticDataset(
        val subjects: List<SubjectWithSlots>,
        val remoteSlots: List<JsonFlatSlot>,
        val previousHashes: Map<String, String>
    )

    private fun buildSyntheticDataset(subjectCount: Int, totalRemoteSlots: Int): SyntheticDataset {
        val days = listOf("Lunes", "Martes", "Miércoles", "Jueves", "Viernes")
        val dayEnums = listOf(
            DayOfWeek.MONDAY,
            DayOfWeek.TUESDAY,
            DayOfWeek.WEDNESDAY,
            DayOfWeek.THURSDAY,
            DayOfWeek.FRIDAY
        )
        val groups = listOf("Grado 1.-A Bilingüe", "Grupo 1º B", "Grado 2.-A", "Grupo 2º B")
        val shortGroups = listOf("1A", "1B", "2A", "2B")

        val subjects = ArrayList<SubjectWithSlots>(subjectCount)
        val remoteSlots = ArrayList<JsonFlatSlot>(totalRemoteSlots)

        for (i in 0 until subjectCount) {
            val code = "SUBJ$i"
            val name = "Asignatura Técnica $i"
            val groupIdx = i % groups.size
            val subject = Subject(
                id = (i + 1).toLong(),
                code = code,
                name = name,
                color = 0xFF4CAF50.toInt(),
                courseGroup = shortGroups[groupIdx],
                selectedLabGroup = "L1",
                isActive = true,
                semester = 1
            )
            val localSlots = listOf(
                ClassSlot(
                    id = (i * 10 + 1).toLong(),
                    subjectId = subject.id,
                    dayOfWeek = dayEnums[i % dayEnums.size],
                    startTime = LocalTime.of(8 + (i % 5), 30),
                    endTime = LocalTime.of(10 + (i % 5), 0),
                    classroom = "A1.${i % 9}",
                    professor = "Prof. $i",
                    entryType = EntryType.THEORY
                ),
                ClassSlot(
                    id = (i * 10 + 2).toLong(),
                    subjectId = subject.id,
                    dayOfWeek = dayEnums[(i + 2) % dayEnums.size],
                    startTime = LocalTime.of(15, 0),
                    endTime = LocalTime.of(17, 0),
                    classroom = "Lab ${i % 4}",
                    professor = "Prof. Lab $i",
                    entryType = EntryType.LAB,
                    labGroupName = "L1"
                )
            )
            subjects.add(SubjectWithSlots(subject, localSlots))

            // Matching theory slot (modified classroom for even subjects)
            remoteSlots.add(
                JsonFlatSlot(
                    grupo = groups[groupIdx],
                    cuatrimestre = "1C",
                    dia = days[i % days.size],
                    horaInicio = "%02d:30".format(8 + (i % 5)),
                    horaFin = "%02d:00".format(10 + (i % 5)),
                    codigo = code,
                    asignatura = name,
                    tipo = "teoría",
                    aula = if (i % 2 == 0) "A2.${i % 9}" else "A1.${i % 9}",
                    profesor = "Prof. $i"
                )
            )
            // Matching lab slot L1 + non-matching lab slot L2
            remoteSlots.add(
                JsonFlatSlot(
                    grupo = groups[groupIdx],
                    cuatrimestre = "1C",
                    dia = days[(i + 2) % days.size],
                    horaInicio = "15:00",
                    horaFin = "17:00",
                    codigo = code,
                    asignatura = name,
                    tipo = "laboratorio",
                    esLaboratorio = true,
                    aula = "Lab ${i % 4}",
                    profesor = "Prof. Lab $i",
                    grupoPracticas = "L1"
                )
            )
            remoteSlots.add(
                JsonFlatSlot(
                    grupo = groups[groupIdx],
                    cuatrimestre = "1C",
                    dia = days[(i + 3) % days.size],
                    horaInicio = "17:00",
                    horaFin = "19:00",
                    codigo = code,
                    asignatura = name,
                    tipo = "laboratorio",
                    esLaboratorio = true,
                    aula = "Lab ${(i + 1) % 4}",
                    profesor = "Prof. Lab $i",
                    grupoPracticas = "L2"
                )
            )
        }

        // Fill remaining slots up to totalRemoteSlots with other faculty subjects in semester 1C
        var filler = 0
        while (remoteSlots.size < totalRemoteSlots) {
            remoteSlots.add(
                JsonFlatSlot(
                    grupo = groups[filler % groups.size],
                    cuatrimestre = "1C",
                    dia = days[filler % days.size],
                    horaInicio = "%02d:00".format(9 + (filler % 8)),
                    horaFin = "%02d:30".format(10 + (filler % 8)),
                    codigo = "OTHER$filler",
                    asignatura = "Asignatura Externa Óptica $filler",
                    tipo = if (filler % 3 == 0) "laboratorio" else "teoría",
                    esLaboratorio = filler % 3 == 0,
                    aula = "B${filler % 6}.${filler % 9}",
                    profesor = "Docente $filler",
                    grupoPracticas = if (filler % 3 == 0) "L${(filler % 3) + 1}" else ""
                )
            )
            filler++
        }

        // Mark half of the subjects as unchanged from previous sync
        val allHashes = ScheduleDiffChecker.computeRemoteSubjectHashes(subjects, remoteSlots, currentSemester = 1)
        val previousHashes = subjects
            .filterIndexed { index, _ -> index % 2 == 1 }
            .associate { sws ->
                val key = ScheduleDiffChecker.subjectKey(sws.subject.code, sws.subject.name, sws.subject.courseGroup)
                key to allHashes.getValue(key)
            }

        return SyntheticDataset(subjects, remoteSlots, previousHashes)
    }

    private fun measureMedianNanos(iterations: Int, block: () -> Unit): Long {
        val samples = LongArray(iterations)
        for (i in 0 until iterations) {
            val start = System.nanoTime()
            block()
            samples[i] = System.nanoTime() - start
        }
        samples.sort()
        return samples[iterations / 2]
    }

    /**
     * Faithful copy of the pre-optimization O(3 * S * R) algorithm used for parity
     * verification and before/after benchmark measurement.
     */
    private object BaselineScheduleDiffReference {
        private data class ParsedSlot(
            val dayOfWeek: DayOfWeek,
            val startTime: LocalTime,
            val endTime: LocalTime,
            val classroom: String,
            val professor: String,
            val isLab: Boolean,
            val labGroupName: String
        )

        fun normalizeGroup(group: String?): String {
            if (group.isNullOrBlank()) return ""
            return group.uppercase()
                .replace("GRUPO", "")
                .replace("GRADO", "")
                .replace("BILINGÜE", "")
                .replace("BILINGUE", "")
                .replace("º", "")
                .replace("ª", "")
                .replace("-", "")
                .replace(".", "")
                .replace(" ", "")
                .trim()
        }

        fun evaluateLikeOldWorker(
            existingSubjects: List<SubjectWithSlots>,
            remoteSlots: List<JsonFlatSlot>,
            currentSemester: Int,
            previousRemoteSubjectHashes: Map<String, String>
        ): Pair<Map<String, String>, List<SlotDiff>> {
            val hashes = computeRemoteSubjectHashes(existingSubjects, remoteSlots, currentSemester)
            val diffs = findDiffs(existingSubjects, remoteSlots, currentSemester, previousRemoteSubjectHashes)
            return hashes to diffs
        }

        fun computeRemoteSubjectHashes(
            existingSubjects: List<SubjectWithSlots>,
            remoteSlots: List<JsonFlatSlot>,
            currentSemester: Int
        ): Map<String, String> {
            val semesterRemoteSlots = remoteSlots.filter {
                com.marcoslorcar.clementime.data.TermCodeParser.matchesSemester(it.cuatrimestre, currentSemester)
            }
            val activeSubjects = existingSubjects.filter { it.subject.isActive }
            val hashes = mutableMapOf<String, String>()
            for (subjectWithSlots in activeSubjects) {
                val subject = subjectWithSlots.subject
                val key = subjectKey(subject.code, subject.name, subject.courseGroup)
                val parsed = matchAndParseRemoteSlots(subject, semesterRemoteSlots)
                hashes[key] = hashParsedSlots(parsed)
            }
            return hashes
        }

        fun findDiffs(
            existingSubjects: List<SubjectWithSlots>,
            remoteSlots: List<JsonFlatSlot>,
            currentSemester: Int,
            previousRemoteSubjectHashes: Map<String, String> = emptyMap()
        ): List<SlotDiff> {
            val diffs = mutableListOf<SlotDiff>()
            val semesterRemoteSlots = remoteSlots.filter {
                com.marcoslorcar.clementime.data.TermCodeParser.matchesSemester(it.cuatrimestre, currentSemester)
            }
            val activeSubjects = existingSubjects.filter { it.subject.isActive }
            val currentRemoteHashes = computeRemoteSubjectHashes(activeSubjects, remoteSlots, currentSemester)

            for (subjectWithSlots in activeSubjects) {
                val subject = subjectWithSlots.subject
                val key = subjectKey(subject.code, subject.name, subject.courseGroup)
                val previousRemoteHash = previousRemoteSubjectHashes[key]
                val currentRemoteHash = currentRemoteHashes[key]
                if (!previousRemoteHash.isNullOrBlank() && previousRemoteHash == currentRemoteHash) {
                    continue
                }
                val parsedRemoteSlots = matchAndParseRemoteSlots(subject, semesterRemoteSlots)
                diffs.addAll(diffSubjectSlots(subject, key, subjectWithSlots.slots, parsedRemoteSlots))
            }
            return diffs
        }

        private fun subjectKey(subjectCode: String, subjectName: String, courseGroup: String?): String {
            val idPart = normalizeText(subjectCode.ifBlank { subjectName })
            val groupPart = normalizeGroup(courseGroup)
            return "${idPart}__${groupPart}"
        }

        private fun matchAndParseRemoteSlots(
            subject: Subject,
            semesterRemoteSlots: List<JsonFlatSlot>
        ): List<ParsedSlot> {
            val codeNorm = normalizeText(subject.code)
            val nameNorm = normalizeText(subject.name)
            val subjectGroupNorm = normalizeGroup(subject.courseGroup)

            val matched = semesterRemoteSlots.filter { rSlot ->
                val asigNorm = normalizeText(rSlot.asignatura)
                val rCodeNorm = normalizeText(rSlot.codigo)
                val codeMatch = codeNorm.isNotBlank() && (rCodeNorm == codeNorm || asigNorm == codeNorm)
                val nameMatch = nameNorm.isNotBlank() && asigNorm == nameNorm
                val rSlotGroupNorm = normalizeGroup(rSlot.grupo)
                val groupMatch = subject.courseGroup.isNullOrBlank() ||
                    rSlot.grupo.isBlank() ||
                    subjectGroupNorm == rSlotGroupNorm ||
                    (subjectGroupNorm.isNotBlank() && rSlotGroupNorm.contains(subjectGroupNorm)) ||
                    (rSlotGroupNorm.isNotBlank() && subjectGroupNorm.contains(rSlotGroupNorm))
                (codeMatch || nameMatch) && groupMatch
            }

            return matched.map { rSlot ->
                ParsedSlot(
                    dayOfWeek = com.marcoslorcar.clementime.data.importing.parser.parseDayOfWeek(rSlot.dia),
                    startTime = com.marcoslorcar.clementime.data.importing.parser.parseRemoteTime(rSlot.horaInicio),
                    endTime = com.marcoslorcar.clementime.data.importing.parser.parseRemoteTime(rSlot.horaFin),
                    classroom = rSlot.aula.trim(),
                    professor = rSlot.profesor.trim(),
                    isLab = rSlot.isLab(),
                    labGroupName = rSlot.grupoPracticas.trim()
                )
            }.filter { rSlot ->
                if (rSlot.isLab && !subject.selectedLabGroup.isNullOrBlank() && rSlot.labGroupName.isNotBlank()) {
                    rSlot.labGroupName.equals(subject.selectedLabGroup, ignoreCase = true)
                } else {
                    true
                }
            }
        }

        private fun diffSubjectSlots(
            subject: Subject,
            key: String,
            existingSlots: List<ClassSlot>,
            parsedRemoteSlots: List<ParsedSlot>
        ): List<SlotDiff> {
            val diffs = mutableListOf<SlotDiff>()
            val isSubjectMissingUpstream = parsedRemoteSlots.isEmpty() && existingSlots.isNotEmpty()
            val subjectCode = subject.code.ifBlank { subject.name }

            val remainingLocal = existingSlots.toMutableList()
            val remainingRemote = parsedRemoteSlots.toMutableList()

            val exactLocalMatches = mutableListOf<ClassSlot>()
            val exactRemoteMatches = mutableListOf<ParsedSlot>()
            for (local in remainingLocal) {
                val remoteMatch = remainingRemote.find { remote ->
                    remote !in exactRemoteMatches && isExactMatch(local, remote)
                }
                if (remoteMatch != null) {
                    exactLocalMatches.add(local)
                    exactRemoteMatches.add(remoteMatch)
                }
            }
            remainingLocal.removeAll(exactLocalMatches)
            remainingRemote.removeAll(exactRemoteMatches)

            val modifiedLocalMatches = mutableListOf<ClassSlot>()
            val modifiedRemoteMatches = mutableListOf<ParsedSlot>()
            for (local in remainingLocal) {
                val candidates = remainingRemote.filter { remote ->
                    remote !in modifiedRemoteMatches && (local.entryType == EntryType.LAB) == remote.isLab
                }
                val remoteMatch = candidates.find { it.dayOfWeek == local.dayOfWeek }
                    ?: candidates.find { it.startTime == local.startTime && it.endTime == local.endTime }
                    ?: candidates.firstOrNull()
                if (remoteMatch != null) {
                    modifiedLocalMatches.add(local)
                    modifiedRemoteMatches.add(remoteMatch)
                    diffs.add(
                        SlotDiff(
                            subjectCode = subjectCode,
                            subjectName = subject.name,
                            changeType = DiffType.MODIFIED,
                            subjectKey = key,
                            oldSlot = local.toSnapshot(),
                            newSlot = remoteMatch.toSnapshot(),
                            subjectColor = subject.color
                        )
                    )
                }
            }
            remainingLocal.removeAll(modifiedLocalMatches)
            remainingRemote.removeAll(modifiedRemoteMatches)

            for (local in remainingLocal) {
                diffs.add(
                    SlotDiff(
                        subjectCode = subjectCode,
                        subjectName = subject.name,
                        changeType = DiffType.REMOVED,
                        subjectKey = key,
                        oldSlot = local.toSnapshot(),
                        newSlot = null,
                        subjectColor = subject.color,
                        isSubjectMissingUpstream = isSubjectMissingUpstream
                    )
                )
            }
            for (remote in remainingRemote) {
                diffs.add(
                    SlotDiff(
                        subjectCode = subjectCode,
                        subjectName = subject.name,
                        changeType = DiffType.ADDED,
                        subjectKey = key,
                        oldSlot = null,
                        newSlot = remote.toSnapshot(),
                        subjectColor = subject.color
                    )
                )
            }
            return diffs
        }

        private fun isExactMatch(local: ClassSlot, remote: ParsedSlot): Boolean =
            local.dayOfWeek == remote.dayOfWeek &&
                local.startTime == remote.startTime &&
                local.endTime == remote.endTime &&
                local.classroom.orEmpty().trim() == remote.classroom &&
                local.professor.orEmpty().trim() == remote.professor &&
                (local.entryType == EntryType.LAB) == remote.isLab

        private fun ClassSlot.toSnapshot(): DiffSlotSnapshot = DiffSlotSnapshot(
            dayOfWeek = dayOfWeek,
            startTime = startTime,
            endTime = endTime,
            entryType = entryType,
            classroom = classroom?.trim()?.ifEmpty { null },
            professor = professor?.trim()?.ifEmpty { null },
            labGroupName = labGroupName?.trim()?.ifEmpty { null }
        )

        private fun ParsedSlot.toSnapshot(): DiffSlotSnapshot = DiffSlotSnapshot(
            dayOfWeek = dayOfWeek,
            startTime = startTime,
            endTime = endTime,
            entryType = if (isLab) EntryType.LAB else EntryType.THEORY,
            classroom = classroom.ifBlank { null },
            professor = professor.ifBlank { null },
            labGroupName = labGroupName.ifBlank { null }
        )

        private fun hashParsedSlots(slots: List<ParsedSlot>): String {
            val canonical = slots
                .sortedWith(
                    compareBy(
                        ParsedSlot::dayOfWeek,
                        ParsedSlot::startTime,
                        ParsedSlot::endTime,
                        ParsedSlot::isLab,
                        ParsedSlot::labGroupName,
                        ParsedSlot::classroom,
                        ParsedSlot::professor
                    )
                )
                .joinToString("\n") { slot ->
                    "${slot.dayOfWeek.value}|${slot.startTime}|${slot.endTime}|${slot.classroom}|${slot.professor}|${slot.isLab}|${slot.labGroupName}"
                }
            val digest = java.security.MessageDigest.getInstance("SHA-256")
                .digest(canonical.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }

        private fun normalizeText(text: String?): String {
            if (text.isNullOrBlank()) return ""
            val nfkd = java.text.Normalizer.normalize(text.trim(), java.text.Normalizer.Form.NFD)
            return nfkd.replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "").uppercase()
        }
    }
}

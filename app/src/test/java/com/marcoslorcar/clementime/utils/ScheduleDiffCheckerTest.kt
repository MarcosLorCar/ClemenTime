package com.marcoslorcar.clementime.utils

import com.marcoslorcar.clementime.data.ClassSlot
import com.marcoslorcar.clementime.data.EntryType
import com.marcoslorcar.clementime.data.Subject
import com.marcoslorcar.clementime.data.SubjectWithSlots
import com.marcoslorcar.clementime.data.importing.model.JsonFlatSlot
import com.marcoslorcar.clementime.data.importing.parser.normalizeGroup
import java.time.DayOfWeek
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduleDiffCheckerTest {

    private val sampleSubject =
        Subject(
            id = 1L,
            code = "FunProg1",
            name = "Fundamentos de Programación 1",
            color = 0xFF4CAF50.toInt(),
            courseGroup = "1A",
            isActive = true,
            semester = 1,
        )

    @Test
    fun `evaluateRemoteSchedule returns empty list when schedule is unchanged`() {
        val existingSlot =
            ClassSlot(
                id = 10L,
                subjectId = 1L,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(8, 30),
                endTime = LocalTime.of(10, 0),
                classroom = "John von Neumann - A1.1",
                professor = "Jesus.Serrano",
                entryType = EntryType.THEORY,
            )
        val existingSubjectWithSlots = SubjectWithSlots(sampleSubject, listOf(existingSlot))

        val remoteSlot =
            JsonFlatSlot(
                grupo = "1A",
                cuatrimestre = "1C",
                dia = "Lunes",
                horaInicio = "08:30",
                horaFin = "10:00",
                asignatura = "FunProg1",
                tipo = "teoría",
                aula = "John von Neumann - A1.1",
                profesor = "Jesus.Serrano",
            )

        val diffs =
            ScheduleDiffChecker.evaluateRemoteSchedule(
                    existingSubjects = listOf(existingSubjectWithSlots),
                    remoteSlots = listOf(remoteSlot),
                    currentSemester = 1,
                )
                .diffs

        assertTrue(diffs.isEmpty())
    }

    @Test
    fun `evaluateRemoteSchedule detects room change`() {
        val existingSlot =
            ClassSlot(
                id = 10L,
                subjectId = 1L,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(8, 30),
                endTime = LocalTime.of(10, 0),
                classroom = "A1.1",
                professor = "Jesus.Serrano",
                entryType = EntryType.THEORY,
            )
        val existingSubjectWithSlots = SubjectWithSlots(sampleSubject, listOf(existingSlot))

        val remoteSlot =
            JsonFlatSlot(
                grupo = "1A",
                cuatrimestre = "1C",
                dia = "Lunes",
                horaInicio = "08:30",
                horaFin = "10:00",
                asignatura = "FunProg1",
                tipo = "teoría",
                aula = "A1.2",
                profesor = "Jesus.Serrano",
            )

        val diffs =
            ScheduleDiffChecker.evaluateRemoteSchedule(
                    existingSubjects = listOf(existingSubjectWithSlots),
                    remoteSlots = listOf(remoteSlot),
                    currentSemester = 1,
                )
                .diffs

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
    fun `evaluateRemoteSchedule detects time change`() {
        val existingSlot =
            ClassSlot(
                id = 10L,
                subjectId = 1L,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(8, 30),
                endTime = LocalTime.of(10, 0),
                classroom = "A1.1",
                professor = "Jesus.Serrano",
                entryType = EntryType.THEORY,
            )
        val existingSubjectWithSlots = SubjectWithSlots(sampleSubject, listOf(existingSlot))

        val remoteSlot =
            JsonFlatSlot(
                grupo = "1A",
                cuatrimestre = "1C",
                dia = "Lunes",
                horaInicio = "09:00",
                horaFin = "10:30",
                asignatura = "FunProg1",
                tipo = "teoría",
                aula = "A1.1",
                profesor = "Jesus.Serrano",
            )

        val diffs =
            ScheduleDiffChecker.evaluateRemoteSchedule(
                    existingSubjects = listOf(existingSubjectWithSlots),
                    remoteSlots = listOf(remoteSlot),
                    currentSemester = 1,
                )
                .diffs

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
    fun `evaluateRemoteSchedule detects added slot`() {
        val existingSlot =
            ClassSlot(
                id = 10L,
                subjectId = 1L,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(8, 30),
                endTime = LocalTime.of(10, 0),
                classroom = "A1.1",
                entryType = EntryType.THEORY,
            )
        val existingSubjectWithSlots = SubjectWithSlots(sampleSubject, listOf(existingSlot))

        val remoteSlot1 =
            JsonFlatSlot(
                grupo = "1A",
                cuatrimestre = "1C",
                dia = "Lunes",
                horaInicio = "08:30",
                horaFin = "10:00",
                asignatura = "FunProg1",
                tipo = "teoría",
                aula = "A1.1",
            )
        val remoteSlot2 =
            JsonFlatSlot(
                grupo = "1A",
                cuatrimestre = "1C",
                dia = "Miércoles",
                horaInicio = "11:30",
                horaFin = "13:00",
                asignatura = "FunProg1",
                tipo = "teoría",
                aula = "A1.1",
            )

        val diffs =
            ScheduleDiffChecker.evaluateRemoteSchedule(
                    existingSubjects = listOf(existingSubjectWithSlots),
                    remoteSlots = listOf(remoteSlot1, remoteSlot2),
                    currentSemester = 1,
                )
                .diffs

        assertEquals(1, diffs.size)
        val diff = diffs.first()
        assertEquals(DiffType.ADDED, diff.changeType)
        assertNull(diff.oldSlot)
        assertNotNull(diff.newSlot)
        assertEquals(DayOfWeek.WEDNESDAY, diff.newSlot?.dayOfWeek)
    }

    @Test
    fun `evaluateRemoteSchedule detects removed slot`() {
        val existingSlot1 =
            ClassSlot(
                id = 10L,
                subjectId = 1L,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(8, 30),
                endTime = LocalTime.of(10, 0),
                classroom = "A1.1",
                entryType = EntryType.THEORY,
            )
        val existingSlot2 =
            ClassSlot(
                id = 11L,
                subjectId = 1L,
                dayOfWeek = DayOfWeek.WEDNESDAY,
                startTime = LocalTime.of(11, 30),
                endTime = LocalTime.of(13, 0),
                classroom = "A1.1",
                entryType = EntryType.THEORY,
            )
        val existingSubjectWithSlots = SubjectWithSlots(sampleSubject, listOf(existingSlot1, existingSlot2))

        val remoteSlot =
            JsonFlatSlot(
                grupo = "1A",
                cuatrimestre = "1C",
                dia = "Lunes",
                horaInicio = "08:30",
                horaFin = "10:00",
                asignatura = "FunProg1",
                tipo = "teoría",
                aula = "A1.1",
            )

        val diffs =
            ScheduleDiffChecker.evaluateRemoteSchedule(
                    existingSubjects = listOf(existingSubjectWithSlots),
                    remoteSlots = listOf(remoteSlot),
                    currentSemester = 1,
                )
                .diffs

        assertEquals(1, diffs.size)
        val diff = diffs.first()
        assertEquals(DiffType.REMOVED, diff.changeType)
        assertEquals(false, diff.isSubjectMissingUpstream)
        assertNotNull(diff.oldSlot)
        assertNull(diff.newSlot)
        assertEquals(DayOfWeek.WEDNESDAY, diff.oldSlot?.dayOfWeek)
    }

    @Test
    fun `evaluateRemoteSchedule flags removed slots as missing upstream when subject disappears in new syllabus`() {
        val existingSlot =
            ClassSlot(
                id = 10L,
                subjectId = 1L,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(8, 30),
                endTime = LocalTime.of(10, 0),
                classroom = "A1.1",
                entryType = EntryType.THEORY,
            )
        val existingSubjectWithSlots = SubjectWithSlots(sampleSubject, listOf(existingSlot))

        // Remote schedule only contains brand-new syllabus subjects.
        val newSyllabusRemoteSlot =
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

        val diffs =
            ScheduleDiffChecker.evaluateRemoteSchedule(
                    existingSubjects = listOf(existingSubjectWithSlots),
                    remoteSlots = listOf(newSyllabusRemoteSlot),
                    currentSemester = 1,
                )
                .diffs

        assertEquals(1, diffs.size)
        val diff = diffs.single()
        assertEquals(DiffType.REMOVED, diff.changeType)
        assertTrue(diff.isSubjectMissingUpstream)
        assertNotNull(diff.oldSlot)
        assertNull(diff.newSlot)
    }

    @Test
    fun `evaluateRemoteSchedule ignores manually edited subject when upstream remote slots are unchanged`() {
        // Student manually moved their FunProg1 slot to Friday 12:00-13:30 in Room
        val manuallyMovedSlot =
            ClassSlot(
                id = 10L,
                subjectId = 1L,
                dayOfWeek = DayOfWeek.FRIDAY,
                startTime = LocalTime.of(12, 0),
                endTime = LocalTime.of(13, 30),
                classroom = "Custom Room",
                professor = "Jesus.Serrano",
                entryType = EntryType.THEORY,
            )
        val existingSubjectWithSlots = SubjectWithSlots(sampleSubject, listOf(manuallyMovedSlot))

        val initialRemoteSlots =
            listOf(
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
                    profesor = "Jesus.Serrano",
                )
            )

        val previousRemoteHashes =
            ScheduleDiffChecker.computeRemoteSubjectHashes(
                existingSubjects = listOf(existingSubjectWithSlots),
                remoteSlots = initialRemoteSlots,
                currentSemester = 1,
            )

        // New remote JSON updates another subject, while FunProg1 remains identical upstream
        val newRemoteSlots =
            initialRemoteSlots +
                JsonFlatSlot(
                    grupo = "1A",
                    cuatrimestre = "1C",
                    dia = "Martes",
                    horaInicio = "10:00",
                    horaFin = "11:30",
                    codigo = "Cálculo",
                    asignatura = "Cálculo",
                    tipo = "teoría",
                    aula = "B2.1",
                )

        val diffs =
            ScheduleDiffChecker.evaluateRemoteSchedule(
                    existingSubjects = listOf(existingSubjectWithSlots),
                    remoteSlots = newRemoteSlots,
                    currentSemester = 1,
                    previousRemoteSubjectHashes = previousRemoteHashes,
                )
                .diffs

        assertTrue(diffs.isEmpty())
    }

    @Test
    fun `evaluateRemoteSchedule alerts manually edited subject if upstream remote slots actually change`() {
        val manuallyMovedSlot =
            ClassSlot(
                id = 10L,
                subjectId = 1L,
                dayOfWeek = DayOfWeek.FRIDAY,
                startTime = LocalTime.of(12, 0),
                endTime = LocalTime.of(13, 30),
                classroom = "Custom Room",
                professor = "Jesus.Serrano",
                entryType = EntryType.THEORY,
            )
        val existingSubjectWithSlots = SubjectWithSlots(sampleSubject, listOf(manuallyMovedSlot))

        val initialRemoteSlots =
            listOf(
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
                    profesor = "Jesus.Serrano",
                )
            )

        val previousRemoteHashes =
            ScheduleDiffChecker.computeRemoteSubjectHashes(
                existingSubjects = listOf(existingSubjectWithSlots),
                remoteSlots = initialRemoteSlots,
                currentSemester = 1,
            )

        // Now the university actually changes FunProg1's official classroom
        val updatedRemoteSlots = listOf(initialRemoteSlots.first().copy(aula = "A2.4"))

        val diffs =
            ScheduleDiffChecker.evaluateRemoteSchedule(
                    existingSubjects = listOf(existingSubjectWithSlots),
                    remoteSlots = updatedRemoteSlots,
                    currentSemester = 1,
                    previousRemoteSubjectHashes = previousRemoteHashes,
                )
                .diffs

        assertEquals(1, diffs.size)
        assertEquals("FunProg1", diffs.first().subjectCode)
        assertEquals("A2.4", diffs.first().newSlot?.classroom)
    }

    @Test
    fun `evaluateRemoteSchedule isolates third trimester slots from earlier periods`() {
        val term3Subject = sampleSubject.copy(id = 3L, code = "OPT3", name = "Optativa III", semester = 3)
        val existingSlot =
            ClassSlot(
                id = 30L,
                subjectId = 3L,
                dayOfWeek = DayOfWeek.WEDNESDAY,
                startTime = LocalTime.of(10, 0),
                endTime = LocalTime.of(11, 30),
                classroom = "B1.1",
                entryType = EntryType.THEORY,
            )
        val remoteSlots =
            listOf(
                JsonFlatSlot(
                    grupo = "1A",
                    cuatrimestre = "1T",
                    dia = "Lunes",
                    horaInicio = "08:30",
                    horaFin = "10:00",
                    codigo = "OPT3",
                    asignatura = "Optativa III",
                    tipo = "teoría",
                    aula = "A1.1",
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
                    aula = "B2.5",
                ),
            )

        val diffs =
            ScheduleDiffChecker.evaluateRemoteSchedule(
                    existingSubjects = listOf(SubjectWithSlots(term3Subject, listOf(existingSlot))),
                    remoteSlots = remoteSlots,
                    currentSemester = 3,
                )
                .diffs

        assertEquals(1, diffs.size)
        assertEquals(DiffType.MODIFIED, diffs.first().changeType)
        assertEquals("B1.1", diffs.first().oldSlot?.classroom)
        assertEquals("B2.5", diffs.first().newSlot?.classroom)
    }

    @Test
    fun `evaluateRemoteSchedule populates structured snapshots and diff preview preserves theory and weekend slots`() {
        val existingTheory =
            ClassSlot(
                id = 40L,
                subjectId = 1L,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(9, 0),
                endTime = LocalTime.of(11, 0),
                classroom = "A1.1",
                professor = "Prof. Ada",
                entryType = EntryType.THEORY,
            )
        val remoteSlots =
            listOf(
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
                    profesor = "Prof. Ada",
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
                    grupoPracticas = "L1",
                ),
            )

        val diffs =
            ScheduleDiffChecker.evaluateRemoteSchedule(
                    existingSubjects = listOf(SubjectWithSlots(sampleSubject, listOf(existingTheory))),
                    remoteSlots = remoteSlots,
                    currentSemester = 1,
                )
                .diffs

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
        val snapshot =
            DiffSlotSnapshot(
                dayOfWeek = DayOfWeek.WEDNESDAY,
                startTime = LocalTime.of(8, 30),
                endTime = LocalTime.of(10, 0),
                classroom = "A1.1",
                professor = "Prof. Ada",
            )
        val en =
            com.marcoslorcar.clementime.ui.screens.scheduleimport.formatDiffSlotDetail(
                snapshot = snapshot,
                locale = java.util.Locale.ENGLISH,
                roomFormatted = "Room: A1.1",
                profFormatted = "Prof: Prof. Ada",
            )
        val es =
            com.marcoslorcar.clementime.ui.screens.scheduleimport.formatDiffSlotDetail(
                snapshot = snapshot,
                locale = java.util.Locale.forLanguageTag("es"),
                roomFormatted = "Aula: A1.1",
                profFormatted = "Prof: Prof. Ada",
            )
        assertEquals("Wednesday 08:30 - 10:00 (Room: A1.1, Prof: Prof. Ada)", en)
        assertEquals("Miércoles 08:30 - 10:00 (Aula: A1.1, Prof: Prof. Ada)", es)
    }

    @Test
    fun `evaluateRemoteSchedule deduplicates codigo+asignatura match and keeps duplicate slots`() {
        val subject = sampleSubject.copy(code = "SO", name = "Sistemas Operativos", courseGroup = "1A")
        val existing = subject.slot(50L, DayOfWeek.MONDAY, "08:30", "10:00", "A1.1").copy(professor = "Prof. Ada")
        val slot1 = subject.remoteSlot("1A", "Lunes", "08:30", "10:00", "A1.1").copy(profesor = "Prof. Ada")
        val slot2 = slot1.copy(dia = "Miércoles", horaInicio = "11:30", horaFin = "13:00", aula = "A1.2")
        val remoteSlots = listOf(slot1, slot2, slot2.copy())
        val subjects = listOf(SubjectWithSlots(subject, listOf(existing)))

        val evaluation = ScheduleDiffChecker.evaluateRemoteSchedule(subjects, remoteSlots, currentSemester = 1)

        assertEquals(2, evaluation.diffs.size)
        assertTrue(evaluation.diffs.all { it.changeType == DiffType.ADDED })
        assertEquals(listOf(DayOfWeek.WEDNESDAY, DayOfWeek.WEDNESDAY), evaluation.diffs.map { it.newSlot?.dayOfWeek })
        assertEquals(
            ScheduleDiffChecker.computeRemoteSubjectHashes(subjects, remoteSlots, currentSemester = 1),
            evaluation.currentSubjectHashes,
        )
    }

    @Test
    fun `evaluateRemoteSchedule supports bidirectional substring group matching`() {
        val narrow = sampleSubject.copy(id = 1L, code = "ALG", name = "Álgebra", courseGroup = "1A")
        val wide = sampleSubject.copy(id = 2L, code = "CALC", name = "Cálculo", courseGroup = "1A - 1B")
        val remoteSlots =
            listOf(
                narrow.remoteSlot("Grupo 1º A - 1º B", "Lunes", "09:00", "10:30", "A1.1"),
                wide.remoteSlot("Grado 1.-A Bilingüe", "Martes", "10:30", "12:00", "A1.2"),
                narrow.remoteSlot("2B", "Viernes", "12:00", "13:30", "B2.1"),
            )

        val diffs =
            ScheduleDiffChecker.evaluateRemoteSchedule(
                    existingSubjects =
                        listOf(SubjectWithSlots(narrow, emptyList()), SubjectWithSlots(wide, emptyList())),
                    remoteSlots = remoteSlots,
                    currentSemester = 1,
                )
                .diffs

        assertEquals(listOf("ALG", "CALC"), diffs.map { it.subjectCode })
        assertEquals(listOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY), diffs.map { it.newSlot?.dayOfWeek })
    }

    @Test
    fun `evaluateRemoteSchedule falls back to asignatura when remote or subject codigo is blank`() {
        val byName = sampleSubject.copy(id = 1L, code = "CALC1", name = "Cálculo I", courseGroup = "1A")
        val blankCode = sampleSubject.copy(id = 2L, code = "", name = "Física Aplicada", courseGroup = "1A")
        val remoteSlots =
            listOf(
                byName.remoteSlot("1A", "Lunes", "08:30", "10:00", "A1.1").copy(codigo = "", asignatura = "Calculo I"),
                blankCode.remoteSlot("1A", "Jueves", "10:00", "11:30", "A2.2"),
            )

        val diffs =
            ScheduleDiffChecker.evaluateRemoteSchedule(
                    existingSubjects =
                        listOf(SubjectWithSlots(byName, emptyList()), SubjectWithSlots(blankCode, emptyList())),
                    remoteSlots = remoteSlots,
                    currentSemester = 1,
                )
                .diffs

        assertEquals(listOf("CALC1", "Física Aplicada"), diffs.map { it.subjectCode })
        assertEquals(listOf(DayOfWeek.MONDAY, DayOfWeek.THURSDAY), diffs.map { it.newSlot?.dayOfWeek })
    }

    @Test
    fun `evaluateRemoteSchedule filters lab slots by selectedLabGroup case-insensitively`() {
        val subject = sampleSubject.copy(code = "EDI", name = "Estructura de Datos", selectedLabGroup = "l1")
        val remoteSlots =
            listOf(
                subject.remoteSlot("1A", "Lunes", "09:00", "10:30", "A1.1"),
                subject.remoteSlot("1A", "Martes", "15:00", "17:00", "Lab 1").asLab("L1"),
                subject.remoteSlot("1A", "Miércoles", "15:00", "17:00", "Lab 2").asLab("L2"),
                subject.remoteSlot("1A", "Jueves", "17:00", "19:00", "Lab 3").asLab(""),
            )

        val diffs =
            ScheduleDiffChecker.evaluateRemoteSchedule(
                    existingSubjects = listOf(SubjectWithSlots(subject, emptyList())),
                    remoteSlots = remoteSlots,
                    currentSemester = 1,
                )
                .diffs

        assertEquals(
            listOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.THURSDAY),
            diffs.map { it.newSlot?.dayOfWeek },
        )
    }

    @Test
    fun `evaluateRemoteSchedule prefers same day over same time and skips labs when matching theory`() {
        val subject = sampleSubject.copy(code = "SO", name = "Sistemas Operativos", selectedLabGroup = null)
        val local = subject.slot(1L, DayOfWeek.MONDAY, "08:30", "10:00", "Old")
        val remote =
            listOf(
                subject.remoteSlot("1A", "Lunes", "09:00", "11:00", "Lab").asLab("L2"),
                subject.remoteSlot("1A", "Martes", "08:30", "10:00", "Same time"),
                subject.remoteSlot("1A", "Lunes", "12:00", "13:00", "Same day"),
            )

        val diffs =
            ScheduleDiffChecker.evaluateRemoteSchedule(listOf(SubjectWithSlots(subject, listOf(local))), remote, 1)
                .diffs

        assertEquals("Same day", diffs.single { it.changeType == DiffType.MODIFIED }.newSlot?.classroom)
        val added = diffs.filter { it.changeType == DiffType.ADDED }
        assertEquals(listOf("Lab", "Same time"), added.map { it.newSlot?.classroom })
    }

    @Test
    fun `normalizeGroup strips group noise tokens and punctuation`() {
        val cases =
            listOf(
                null to "",
                "" to "",
                "   " to "",
                "1A" to "1A",
                "1º A" to "1A",
                "1ª B" to "1B",
                "Grupo 1º A" to "1A",
                "Grado 1.-A Bilingüe" to "1A",
                "GRUPO 2º B BILINGUE" to "2B",
                "  Grado 3.-C  " to "3C",
                "1A - 1B" to "1A1B",
                "\tGrupo 1ºA\n" to "1A",
                "Grupo" to "",
                "Bilingüe 4ª-D." to "4D",
            )
        for ((input, expected) in cases) {
            assertEquals("Mismatch for input=$input", expected, normalizeGroup(input))
        }
    }

    @Test
    fun `evaluateRemoteSchedule returns expected diffs and hashes across diff types`() {
        val pro1 =
            sampleSubject.copy(
                id = 1L,
                code = "PRO1",
                name = "Programación I",
                courseGroup = "1º A",
                selectedLabGroup = "L1",
            )
        val calc = sampleSubject.copy(id = 2L, code = "CALC", name = "Cálculo Infinitesimal", courseGroup = "1A")
        val old1 = sampleSubject.copy(id = 3L, code = "OLD1", name = "Asignatura Antigua", courseGroup = "1A")
        val inact = sampleSubject.copy(id = 4L, code = "INACT", name = "Inactiva", courseGroup = "1A", isActive = false)
        val fis1 = sampleSubject.copy(id = 5L, code = "FIS1", name = "Física I", courseGroup = "1A")

        val subjects =
            listOf(
                SubjectWithSlots(
                    pro1,
                    listOf(
                        pro1.slot(101L, DayOfWeek.MONDAY, "08:30", "10:00", "A1.1").copy(professor = "Prof. A"),
                        pro1.slot(102L, DayOfWeek.TUESDAY, "10:00", "11:30", "A1.1").copy(professor = "Prof. A"),
                        pro1.slot(103L, DayOfWeek.WEDNESDAY, "12:00", "13:30", "A1.2").copy(professor = "Prof. A"),
                        pro1
                            .slot(104L, DayOfWeek.THURSDAY, "15:00", "17:00", "Lab 1")
                            .copy(professor = "Prof. B", entryType = EntryType.LAB, labGroupName = "L1"),
                        pro1.slot(105L, DayOfWeek.FRIDAY, "08:30", "10:00", "A1.9").copy(professor = "Prof. A"),
                    ),
                ),
                SubjectWithSlots(
                    calc,
                    listOf(calc.slot(201L, DayOfWeek.MONDAY, "11:30", "13:00", "B1.1").copy(professor = "Prof. C")),
                ),
                SubjectWithSlots(old1, listOf(old1.slot(301L, DayOfWeek.FRIDAY, "10:00", "11:30", "C1.1"))),
                SubjectWithSlots(inact, listOf(inact.slot(401L, DayOfWeek.MONDAY, "08:30", "10:00", "D1.1"))),
                SubjectWithSlots(fis1, listOf(fis1.slot(501L, DayOfWeek.FRIDAY, "18:00", "19:30", "Manual"))),
            )
        val remoteSlots =
            listOf(
                pro1.remoteSlot("Grado 1.-A Bilingüe", "Lunes", "08:30", "10:00", "A1.1").copy(profesor = "Prof. A"),
                pro1.remoteSlot("Grupo 1º A", "Martes", "10:00", "11:30", "A2.5").copy(profesor = "Prof. A"),
                pro1.remoteSlot("1A", "Jueves", "12:00", "13:30", "A1.2").copy(profesor = "Prof. A"),
                pro1.remoteSlot("1A", "Jueves", "15:00", "17:00", "Lab 9").asLab("l1").copy(profesor = "Prof. B"),
                pro1.remoteSlot("1A", "Viernes", "15:00", "17:00", "Lab 2").asLab("L2").copy(profesor = "Prof. B"),
                pro1.remoteSlot("1A", "Lunes", "16:00", "18:00", "Lab 4").asLab("L1").copy(profesor = "Prof. B"),
                calc
                    .remoteSlot("1A-1B", "Lunes", "11:30", "13:00", "B2.2")
                    .copy(codigo = "", asignatura = "Calculo Infinitesimal", profesor = "Prof. C"),
                old1.remoteSlot("1A", "Lunes", "08:30", "10:00", "C1.1").copy(cuatrimestre = "2C"),
                fis1.remoteSlot("1A", "Miércoles", "08:30", "10:00", "F1.1").copy(profesor = "Prof. F"),
            )

        val fisKey = ScheduleDiffChecker.subjectKey("FIS1", "Física I", "1A")
        val allHashes = ScheduleDiffChecker.computeRemoteSubjectHashes(subjects, remoteSlots, currentSemester = 1)
        val previousHashes = mapOf(fisKey to allHashes.getValue(fisKey))

        val evaluation = ScheduleDiffChecker.evaluateRemoteSchedule(subjects, remoteSlots, 1, previousHashes)

        assertEquals(allHashes, evaluation.currentSubjectHashes)
        assertEquals(
            setOf(
                ScheduleDiffChecker.subjectKey("PRO1", "Programación I", "1º A"),
                ScheduleDiffChecker.subjectKey("CALC", "Cálculo Infinitesimal", "1A"),
                ScheduleDiffChecker.subjectKey("OLD1", "Asignatura Antigua", "1A"),
                fisKey,
            ),
            evaluation.currentSubjectHashes.keys,
        )
        assertEquals(
            listOf(
                Triple("PRO1", DiffType.MODIFIED, "A2.5"),
                Triple("PRO1", DiffType.MODIFIED, "A1.2"),
                Triple("PRO1", DiffType.MODIFIED, "Lab 9"),
                Triple("PRO1", DiffType.REMOVED, null),
                Triple("PRO1", DiffType.ADDED, "Lab 4"),
                Triple("CALC", DiffType.MODIFIED, "B2.2"),
                Triple("OLD1", DiffType.REMOVED, null),
            ),
            evaluation.diffs.map { Triple(it.subjectCode, it.changeType, it.newSlot?.classroom) },
        )
        assertEquals(DayOfWeek.THURSDAY, evaluation.diffs[1].newSlot?.dayOfWeek)
        assertEquals(false, evaluation.diffs[3].isSubjectMissingUpstream)
        assertTrue(evaluation.diffs[6].isSubjectMissingUpstream)
    }

    private fun Subject.slot(
        slotId: Long,
        day: DayOfWeek,
        start: String,
        end: String,
        room: String,
    ) =
        ClassSlot(
            id = slotId,
            subjectId = id,
            dayOfWeek = day,
            startTime = LocalTime.parse(start),
            endTime = LocalTime.parse(end),
            classroom = room,
        )

    private fun Subject.remoteSlot(
        group: String,
        day: String,
        start: String,
        end: String,
        room: String,
    ) =
        JsonFlatSlot(
            grupo = group,
            dia = day,
            horaInicio = start,
            horaFin = end,
            codigo = code,
            asignatura = name,
            aula = room,
        )

    private fun JsonFlatSlot.asLab(group: String) =
        copy(
            tipo = "laboratorio",
            esLaboratorio = true,
            grupoPracticas = group,
        )
}

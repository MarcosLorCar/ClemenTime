package com.marcoslorcar.clementime.ui.screens.subject

import com.marcoslorcar.clementime.data.Exam
import com.marcoslorcar.clementime.data.ExamWithSubject
import com.marcoslorcar.clementime.data.Subject
import com.marcoslorcar.clementime.data.SubjectWithSlots
import com.marcoslorcar.clementime.testing.FakeScheduleDao
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExamModelsTest {

    private fun examItem(
        id: Long,
        date: LocalDate,
        time: LocalTime = LocalTime.of(9, 0),
        convocatoria: String = "Ordinaria",
        rooms: String = "Room A",
        subjectId: Long = 1L,
        subjectName: String = "Subject $subjectId",
        isFromRemote: Boolean = false,
    ) =
        ExamWithSubject(
            exam =
                Exam(
                    id = id,
                    subjectId = subjectId,
                    convocatoria = convocatoria,
                    date = date,
                    startTime = time,
                    rooms = rooms,
                    isFromRemote = isFromRemote,
                ),
            subjectName = subjectName,
            subjectColor = 0xFF2196F3.toInt(),
        )

    @Test
    fun parseExamRooms_handlesNewlinesCommasAndBlanks() {
        assertEquals(emptyList<String>(), parseExamRooms(""))
        assertEquals(emptyList<String>(), parseExamRooms(" , \n \r\n "))
        assertEquals(
            listOf("Charles Babbage", "Hedy Lamarr", "-1.22"),
            parseExamRooms("Charles Babbage\nHedy Lamarr\n-1.22"),
        )
        assertEquals(
            listOf("Room A", "Room B", "Room C"),
            parseExamRooms(" Room A , Room B,\r\nRoom C , "),
        )
    }

    @Test
    fun formatExamRoomPreview_truncatesAfterMaxShown() {
        assertEquals("", formatExamRoomPreview("  "))
        assertEquals("Aula 1.2", formatExamRoomPreview("Aula 1.2"))
        assertEquals("Aula 1.2, Aula 1.3", formatExamRoomPreview("Aula 1.2\nAula 1.3"))
        assertEquals(
            "Charles Babbage, Hedy Lamarr +3",
            formatExamRoomPreview(
                """
                Charles Babbage
                Hedy Lamarr
                Dijkstra
                Shannon
                -1.22
                """
                    .trimIndent()
            ),
        )
    }

    @Test
    fun convocatoriaHelpers_extractDistinctAndAutoReset() {
        val date = LocalDate.of(2026, 12, 17)
        val exams =
            listOf(
                examItem(1L, date, convocatoria = "Ordinaria"),
                examItem(2L, date.plusDays(1), convocatoria = " Ordinaria "),
                examItem(3L, date.plusDays(10), convocatoria = "Extraordinaria"),
                examItem(4L, date.plusDays(12), convocatoria = "  "),
            )

        val convocatorias = examConvocatorias(exams)
        assertEquals(listOf("Ordinaria", "Extraordinaria"), convocatorias)
        assertEquals("Ordinaria", defaultExamConvocatoria(convocatorias))
        assertEquals("Ordinary", defaultExamConvocatoria(listOf("Midterm", "Ordinary")))
        assertNull(defaultExamConvocatoria(listOf("Parcial", "Extraordinaria")))

        // Unset preference defaults to Ordinaria when present, otherwise All (null)
        assertEquals("Ordinaria", resolveConvocatoriaFilter(null, convocatorias))
        assertNull(resolveConvocatoriaFilter(null, listOf("Parcial")))
        // Explicit All sentinel stays All even when Ordinaria exists
        assertNull(resolveConvocatoriaFilter(EXAM_CONVOCATORIA_ALL, convocatorias))
        // Explicit label is preserved when available, else falls back to default
        assertEquals("Extraordinaria", resolveConvocatoriaFilter("Extraordinaria", convocatorias))
        assertEquals("Ordinaria", resolveConvocatoriaFilter("Parcial", convocatorias))
        assertNull(resolveConvocatoriaFilter("Parcial", listOf("Extraordinaria")))

        assertEquals(4, filterExamsByConvocatoria(exams, null).size)
        assertEquals(listOf(1L, 2L), filterExamsByConvocatoria(exams, "Ordinaria").map { it.exam.id })
        assertEquals(listOf(3L), filterExamsByConvocatoria(exams, "Extraordinaria").map { it.exam.id })
    }

    @Test
    fun buildExamSections_splitsUpcomingAndPastAndDetectsConflicts() {
        val today = LocalDate.of(2026, 12, 15)
        val exams =
            listOf(
                // Past exams on two days (including same-time overlap which should NOT flag conflicts)
                examItem(1L, LocalDate.of(2026, 12, 10), LocalTime.of(9, 0)),
                examItem(2L, LocalDate.of(2026, 12, 10), LocalTime.of(9, 0)),
                examItem(3L, LocalDate.of(2026, 12, 14), LocalTime.of(12, 0)),
                // Today: single exam -> NONE
                examItem(4L, today, LocalTime.of(10, 0)),
                // Same day, different times -> SAME_DAY
                examItem(5L, LocalDate.of(2026, 12, 17), LocalTime.of(16, 0)),
                examItem(6L, LocalDate.of(2026, 12, 17), LocalTime.of(9, 0)),
                // Same day, exact same start time -> SAME_TIME
                examItem(7L, LocalDate.of(2026, 12, 19), LocalTime.of(9, 0)),
                examItem(8L, LocalDate.of(2026, 12, 19), LocalTime.of(9, 0)),
                examItem(9L, LocalDate.of(2026, 12, 19), LocalTime.of(16, 0)),
            )

        val sections = buildExamSections(exams, today)

        // Upcoming chronological
        assertEquals(
            listOf(today, LocalDate.of(2026, 12, 17), LocalDate.of(2026, 12, 19)),
            sections.upcoming.map { it.date },
        )
        assertEquals(ExamConflict.NONE, sections.upcoming[0].conflict)
        assertEquals(emptySet<Long>(), sections.upcoming[0].sameTimeExamIds)

        assertEquals(ExamConflict.SAME_DAY, sections.upcoming[1].conflict)
        assertEquals(listOf(6L, 5L), sections.upcoming[1].exams.map { it.exam.id })
        assertEquals(emptySet<Long>(), sections.upcoming[1].sameTimeExamIds)

        assertEquals(ExamConflict.SAME_TIME, sections.upcoming[2].conflict)
        assertEquals(setOf(7L, 8L), sections.upcoming[2].sameTimeExamIds)

        // Past reverse-chronological, no conflicts flagged
        assertEquals(
            listOf(LocalDate.of(2026, 12, 14), LocalDate.of(2026, 12, 10)),
            sections.past.map { it.date },
        )
        assertEquals(3, sections.pastCount)
        assertTrue(sections.past.all { it.conflict == ExamConflict.NONE && it.sameTimeExamIds.isEmpty() })
        assertFalse(sections.isEmpty)
    }

    @Test
    fun buildExamSections_preservesCrossConvocatoriaConflictsWhenFiltered() {
        val today = LocalDate.of(2026, 12, 15)
        val sameDay = LocalDate.of(2026, 12, 20)
        val official = examItem(1L, sameDay, LocalTime.of(9, 0), convocatoria = "Ordinaria", isFromRemote = true)
        val manualSameTime = examItem(2L, sameDay, LocalTime.of(9, 0), convocatoria = "Parcial", isFromRemote = false)
        val allSemesterExams = listOf(official, manualSameTime)
        val filtered = filterExamsByConvocatoria(allSemesterExams, "Ordinaria")

        val sections = buildExamSections(filtered, today, conflictScope = allSemesterExams)

        assertEquals(1, sections.upcoming.size)
        assertEquals(ExamConflict.SAME_TIME, sections.upcoming[0].conflict)
        assertEquals(setOf(1L), sections.upcoming[0].sameTimeExamIds)
        assertEquals(2, sections.upcoming[0].conflictCount)
    }

    @Test
    fun examDayOffset_andDatePickerRoundTrip() {
        val today = LocalDate.of(2026, 12, 15)
        assertEquals(0L, examDayOffset(today, today))
        assertEquals(1L, examDayOffset(today.plusDays(1), today))
        assertEquals(-2L, examDayOffset(today.minusDays(2), today))

        val date = LocalDate.of(2027, 1, 13)
        assertEquals(date, datePickerMillisToLocalDate(date.toDatePickerMillis()))
    }

    @Test
    fun examDraft_validationConversionAndSaveManualExam() = runTest {
        val invalid = ExamDraft(subjectId = null, convocatoria = "Parcial", date = LocalDate.of(2026, 11, 5))
        assertFalse(invalid.isValid)
        assertNull(invalid.toExam())

        val subject = Subject(id = 1L, code = "SO", name = "Sistemas Operativos", color = 0, isActive = true)
        val dao = FakeScheduleDao(initialSubjects = listOf(SubjectWithSlots(subject, emptyList())))

        assertFalse(dao.saveManualExam(invalid))

        val createDraft =
            ExamDraft(
                subjectId = 1L,
                convocatoria = "  Parcial 1  ",
                date = LocalDate.of(2026, 11, 5),
                startTime = LocalTime.of(10, 30),
                rooms = "Room A, Room B ",
                notes = "  Bring calculator ",
            )
        assertTrue(createDraft.isValid)
        assertTrue(dao.saveManualExam(createDraft))

        val inserted = dao.observeExamsForSubject(1L).first().single()
        assertEquals("Parcial 1", inserted.convocatoria)
        assertEquals("Room A\nRoom B", inserted.rooms)
        assertEquals("Bring calculator", inserted.notes)
        assertFalse(inserted.isFromRemote)

        val roundTripped = inserted.toDraft()
        assertEquals("Room A, Room B", roundTripped.rooms)
        assertEquals(inserted.id, roundTripped.examId)

        assertTrue(dao.saveManualExam(roundTripped.copy(convocatoria = "Parcial 2", rooms = "Lab 3")))
        val updated = dao.observeExamsForSubject(1L).first().single()
        assertEquals(inserted.id, updated.id)
        assertEquals("Parcial 2", updated.convocatoria)
        assertEquals("Lab 3", updated.rooms)
    }
}

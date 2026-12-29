package com.marcoslorcar.clementime.data.importing.repository

import com.marcoslorcar.clementime.data.Exam
import com.marcoslorcar.clementime.data.ExamSyncSubject
import com.marcoslorcar.clementime.testing.catalogExam
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExamSyncReconcilerTest {
    private val today = LocalDate.of(2099, 12, 21)
    private val subject = ExamSyncSubject(id = 1, code = "CS101", name = "Programming", semester = 1, isActive = true)

    @Test
    fun matchesAliasesAndPrimaryCodeOnlyWithinParsedTerm() {
        val subjects =
            listOf(
                subject,
                subject.copy(id = 2, code = "CS101-ALT"),
                subject.copy(id = 3, semester = 2),
                subject.copy(id = 4, code = "OTHER"),
                subject.copy(id = 5, semester = 8),
            )
        val exams =
            listOf(
                catalogExam.copy(codigos = listOf("CS101-ALT", "CS101-ALT")),
                catalogExam.copy(id = "final:CS101", periodo = "P8"),
                catalogExam.copy(id = "unknown:CS101", periodo = "P9"),
            )
        val result = ExamSyncReconciler.reconcile(subjects, emptyList(), exams, today)

        assertEquals(setOf(1L, 2L, 5L), result.inserts.map { it.subjectId }.toSet())
        assertEquals(3, result.inserts.size)
        assertEquals("Lab 1\nLab 2", result.inserts.first().rooms)
        assertTrue(result.changedSubjectNames.isEmpty())
    }

    @Test
    fun preservesHiddenAndManualStateAndDropsOnlyRemovedOfficialRows() {
        val hidden = stored(id = 20).copy(isHidden = true)
        val dropped = stored(id = 21).copy(remoteKey = "removed")
        val manual = stored(id = 22).copy(isFromRemote = false, remoteKey = null, notes = "Keep this")
        val result =
            ExamSyncReconciler.reconcile(
                listOf(subject),
                listOf(hidden, dropped, manual),
                listOf(catalogExam.copy(hora = "11:30")),
                today,
            )

        assertEquals(listOf(hidden.copy(startTime = LocalTime.of(11, 30))), result.updates)
        assertEquals(listOf(dropped.id), result.deletedExamIds)
        assertTrue(result.changedSubjectNames.isEmpty())
        assertTrue(result.inserts.isEmpty())
    }

    @Test
    fun detectsDateTimeAndRoomChangesForUpcomingVisibleActiveExams() {
        val materialChanges =
            listOf(
                catalogExam.copy(fecha = today.plusDays(2).toString()),
                catalogExam.copy(hora = "11:30"),
                catalogExam.copy(aulas = listOf("Auditorium")),
            )
        for (remote in materialChanges) {
            val result = ExamSyncReconciler.reconcile(listOf(subject), listOf(stored()), listOf(remote), today)
            assertEquals(listOf(subject.name), result.changedSubjectNames)
        }
    }

    @Test
    fun ignoresPastInactiveAndNonMaterialChanges() {
        val old = stored()
        val cases =
            listOf(
                subject.copy(isActive = false) to catalogExam.copy(hora = "11:30"),
                subject to catalogExam.copy(fecha = today.minusDays(1).toString(), hora = "11:30"),
                subject to catalogExam.copy(convocatoria = "Otra", aulas = catalogExam.aulas.reversed()),
            )
        for ((target, remote) in cases) {
            val result = ExamSyncReconciler.reconcile(listOf(target), listOf(old), listOf(remote), today)
            assertEquals(1, result.updates.size)
            assertTrue(result.changedSubjectNames.isEmpty())
        }
    }

    private fun stored(id: Long = 1) =
        Exam(
            id = id,
            subjectId = subject.id,
            convocatoria = catalogExam.convocatoria,
            date = today,
            startTime = LocalTime.of(9, 0),
            rooms = "Lab 1\nLab 2",
            isFromRemote = true,
            remoteKey = catalogExam.id,
        )
}

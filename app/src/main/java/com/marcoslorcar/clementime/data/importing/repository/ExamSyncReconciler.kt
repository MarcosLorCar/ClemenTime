package com.marcoslorcar.clementime.data.importing.repository

import com.marcoslorcar.clementime.data.Exam
import com.marcoslorcar.clementime.data.ExamSyncSubject
import com.marcoslorcar.clementime.data.TermCodeParser
import com.marcoslorcar.clementime.data.importing.model.RemoteExamItem
import java.time.LocalDate
import java.time.LocalTime

internal data class ExamReconciliation(
    val inserts: List<Exam>,
    val updates: List<Exam>,
    val deletedExamIds: List<Long>,
    val changedSubjectNames: List<String>,
)

internal object ExamSyncReconciler {
    fun reconcile(
        subjects: List<ExamSyncSubject>,
        storedExams: List<Exam>,
        remoteExams: List<RemoteExamItem>,
        today: LocalDate,
    ): ExamReconciliation {
        val subjectsByCode = subjects.filter { it.code.isNotBlank() }.groupBy { it.semester to it.code }
        val previous = storedExams.filter { it.isFromRemote }.associateBy { it.subjectId to it.remoteKey }
        val retainedKeys = mutableSetOf<Pair<Long, String?>>()
        val inserts = mutableListOf<Exam>()
        val updates = mutableListOf<Exam>()
        val changedSubjectNames = linkedSetOf<String>()

        for (remote in remoteExams) {
            val semester = TermCodeParser.parseTermIndex(remote.periodo) ?: continue
            val matched =
                (remote.codigos + remote.codigo).distinct().flatMap { code ->
                    subjectsByCode[semester to code].orEmpty()
                }
            for (subject in matched) {
                val key = subject.id to remote.id
                if (!retainedKeys.add(key)) continue
                val old = previous[key]
                val exam = remote.toExam(subject.id, old)
                if (old == null) {
                    inserts.add(exam)
                } else if (old != exam) {
                    updates.add(exam)
                    if (subject.isActive && exam.hasUpcomingChangeFrom(old, today)) {
                        changedSubjectNames.add(subject.name)
                    }
                }
            }
        }

        return ExamReconciliation(
            inserts = inserts,
            updates = updates,
            deletedExamIds = previous.filterKeys { it !in retainedKeys }.values.map { it.id },
            changedSubjectNames = changedSubjectNames.toList(),
        )
    }

    private fun RemoteExamItem.toExam(subjectId: Long, old: Exam?): Exam =
        Exam(
            id = old?.id ?: 0,
            subjectId = subjectId,
            convocatoria = convocatoria,
            date = LocalDate.parse(fecha),
            startTime = LocalTime.parse(hora),
            rooms = aulas.joinToString("\n"),
            notes = old?.notes.orEmpty(),
            isFromRemote = true,
            remoteKey = id,
            isHidden = old?.isHidden ?: false,
        )

    private fun Exam.hasUpcomingChangeFrom(old: Exam, today: LocalDate): Boolean =
        !isHidden &&
            date >= today &&
            (date != old.date ||
                startTime != old.startTime ||
                rooms.lineSequence().toSet() != old.rooms.lineSequence().toSet())
}

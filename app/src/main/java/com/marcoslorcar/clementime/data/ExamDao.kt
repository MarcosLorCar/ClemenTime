package com.marcoslorcar.clementime.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.marcoslorcar.clementime.data.importing.model.RemoteExamItem
import com.marcoslorcar.clementime.data.importing.repository.ExamSyncReconciler
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.flow.Flow

@Dao
interface ExamDao {
    @Query(
        """
        SELECT e.*, s.name AS subjectName, s.color AS subjectColor
        FROM exams e JOIN subjects s ON e.subjectId = s.id
        WHERE s.isActive = 1 AND s.semester = :semester AND e.isHidden = 0
        ORDER BY e.date, e.startTime, e.id
        """
    )
    fun observeVisibleExamsBySemester(semester: Int): Flow<List<ExamWithSubject>>

    @Query("SELECT * FROM exams WHERE subjectId = :subjectId ORDER BY date, startTime, id")
    fun observeExamsForSubject(subjectId: Long): Flow<List<Exam>>

    @Query("SELECT id, code, name, semester, isActive FROM subjects")
    suspend fun getSubjectsForExamSync(): List<ExamSyncSubject>

    @Query("SELECT * FROM exams WHERE isFromRemote = 1") suspend fun getRemoteExams(): List<Exam>

    @Insert suspend fun insertExamRows(exams: List<Exam>): List<Long>

    @Update suspend fun updateExamRows(exams: List<Exam>)

    suspend fun insertManualExam(exam: Exam): Long =
        insertExamRows(listOf(exam.copy(id = 0, isFromRemote = false, remoteKey = null, isHidden = false))).single()

    @Query(
        """
        UPDATE exams SET subjectId = :subjectId, convocatoria = :convocatoria, date = :date,
            startTime = :startTime, rooms = :rooms, notes = :notes
        WHERE id = :examId AND isFromRemote = 0
        """
    )
    suspend fun updateManualExam(
        examId: Long,
        subjectId: Long,
        convocatoria: String,
        date: LocalDate,
        startTime: LocalTime,
        rooms: String,
        notes: String,
    )

    suspend fun updateManualExam(exam: Exam) =
        updateManualExam(exam.id, exam.subjectId, exam.convocatoria, exam.date, exam.startTime, exam.rooms, exam.notes)

    @Query("DELETE FROM exams WHERE id = :examId AND isFromRemote = 0") suspend fun deleteManualExamById(examId: Long)

    @Query("UPDATE exams SET isHidden = :isHidden WHERE id = :examId AND isFromRemote = 1")
    suspend fun setRemoteExamHidden(examId: Long, isHidden: Boolean)

    @Query("DELETE FROM exams WHERE id = :examId AND isFromRemote = 1") suspend fun deleteRemoteExamById(examId: Long)

    @Transaction
    suspend fun reconcileRemoteExams(remoteExams: List<RemoteExamItem>, today: LocalDate): List<String> {
        val reconciliation =
            ExamSyncReconciler.reconcile(getSubjectsForExamSync(), getRemoteExams(), remoteExams, today)
        reconciliation.deletedExamIds.forEach { deleteRemoteExamById(it) }
        updateExamRows(reconciliation.updates)
        insertExamRows(reconciliation.inserts)
        return reconciliation.changedSubjectNames
    }
}

data class ExamSyncSubject(
    val id: Long,
    val code: String,
    val name: String,
    val semester: Int,
    val isActive: Boolean,
)

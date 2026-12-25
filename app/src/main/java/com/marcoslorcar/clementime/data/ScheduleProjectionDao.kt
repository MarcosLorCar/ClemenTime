package com.marcoslorcar.clementime.data

import androidx.room.Dao
import androidx.room.Query
import kotlinx.coroutines.flow.Flow
import java.time.LocalTime

@Dao
interface ScheduleProjectionDao {

    @Query("SELECT semester, COUNT(*) AS count FROM subjects GROUP BY semester")
    fun observeSubjectCountsBySemester(): Flow<List<SemesterSubjectCount>>

    @Query("SELECT DISTINCT semester FROM subjects WHERE isActive = 1")
    suspend fun getActiveSemesters(): List<Int>

    @Query("SELECT EXISTS(SELECT 1 FROM subjects)")
    suspend fun hasAnySubjects(): Boolean

    @Query(
        """
        SELECT MIN(cs.startTime) AS earliestStart, MAX(cs.endTime) AS latestEnd
        FROM class_slots cs
        INNER JOIN subjects s ON cs.subjectId = s.id
        WHERE s.isActive = 1
          AND (
              cs.entryType = 'THEORY'
              OR s.selectedLabGroup IS NULL
              OR cs.labGroupName = s.selectedLabGroup
          )
        """
    )
    suspend fun getActiveVisibleSlotTimeBounds(): ActiveSlotTimeBounds?
}

data class SemesterSubjectCount(
    val semester: Int,
    val count: Int
)

data class ActiveSlotTimeBounds(
    val earliestStart: LocalTime?,
    val latestEnd: LocalTime?
)

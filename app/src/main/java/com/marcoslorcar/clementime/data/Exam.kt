package com.marcoslorcar.clementime.data

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.time.LocalDate
import java.time.LocalTime

@Entity(
    tableName = "exams",
    foreignKeys =
        [
            ForeignKey(
                entity = Subject::class,
                parentColumns = ["id"],
                childColumns = ["subjectId"],
                onDelete = ForeignKey.CASCADE,
            )
        ],
    indices = [Index("subjectId"), Index(value = ["subjectId", "remoteKey"], unique = true)],
)
data class Exam(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val subjectId: Long,
    val convocatoria: String,
    val date: LocalDate,
    val startTime: LocalTime,
    val rooms: String,
    @ColumnInfo(defaultValue = "''") val notes: String = "",
    val isFromRemote: Boolean = false,
    val remoteKey: String? = null,
    @ColumnInfo(defaultValue = "0") val isHidden: Boolean = false,
)

data class ExamWithSubject(
    @Embedded val exam: Exam,
    val subjectName: String,
    val subjectColor: Int,
)

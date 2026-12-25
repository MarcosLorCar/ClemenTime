package com.marcoslorcar.clementime.ui.screens.subject

import com.marcoslorcar.clementime.data.Exam
import com.marcoslorcar.clementime.data.ExamDao
import com.marcoslorcar.clementime.data.ExamWithSubject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * Pure (Android-free) presentation helpers shared by the Exams list, the exam sheets and the per-subject Exams section.
 * Keep UI-only concerns (strings, formatting) out of this file so it stays a plain JVM unit-test target.
 */

/**
 * Quick-pick convocatoria labels for manual exams. They intentionally equal the labels published by the faculty feed,
 * so manual and synced exams of the same call share one filter chip.
 */
val EXAM_CONVOCATORIA_PRESETS = listOf("Parcial", "Ordinaria", "Extraordinaria")

/** Sentinel stored in DataStore when the user explicitly selects the "All" filter. */
const val EXAM_CONVOCATORIA_ALL = ""

private val DEFAULT_CONVOCATORIA_CANDIDATES = setOf("ordinaria", "ordinary")

private const val DEFAULT_EXAM_HOUR = 9
private const val DEFAULT_ROOM_PREVIEW_COUNT = 2

/** Subject choice offered by the exam editor. */
data class ExamSubjectOption(val id: Long, val name: String, val color: Int)

/**
 * Splits a stored rooms value into clean room names. Synced exams are newline-joined, manual ones may be comma- or
 * newline-separated; this is the single parser for both.
 */
fun parseExamRooms(rooms: String): List<String> =
    rooms.split('\n', '\r', ',').map { it.trim() }.filter { it.isNotEmpty() }

/** Single-line room preview such as `Room A, Room B +3`. Empty when no rooms are known. */
fun formatExamRoomPreview(rooms: String, maxShown: Int = DEFAULT_ROOM_PREVIEW_COUNT): String {
    val parsed = parseExamRooms(rooms)
    val shown = parsed.take(maxShown).joinToString(", ")
    val hidden = parsed.size - maxShown
    return if (hidden > 0) "$shown +$hidden" else shown
}

/** Distinct convocatoria labels in order of first (chronological) appearance. */
fun examConvocatorias(exams: List<ExamWithSubject>): List<String> =
    exams.map { it.exam.convocatoria.trim() }.filter { it.isNotEmpty() }.distinct()

/** Returns the default convocatoria ("Ordinaria" / "Ordinary") when present, otherwise `null` (All). */
fun defaultExamConvocatoria(available: List<String>): String? = available.firstOrNull {
    it.trim().lowercase(Locale.ROOT) in DEFAULT_CONVOCATORIA_CANDIDATES
}

/**
 * Resolves the active convocatoria filter against [available] labels.
 * - `saved == null` (unset): defaults to [defaultExamConvocatoria] (`Ordinaria` when present, else All).
 * - `saved == ""` ([EXAM_CONVOCATORIA_ALL]): user explicitly picked All (`null`).
 * - Otherwise: keeps [saved] if still offered, falling back to [defaultExamConvocatoria].
 */
fun resolveConvocatoriaFilter(saved: String?, available: List<String>): String? =
    when {
        saved == null -> defaultExamConvocatoria(available)
        saved == EXAM_CONVOCATORIA_ALL -> null
        saved in available -> saved
        else -> defaultExamConvocatoria(available)
    }

fun filterExamsByConvocatoria(exams: List<ExamWithSubject>, convocatoria: String?): List<ExamWithSubject> =
    if (convocatoria == null) exams else exams.filter { it.exam.convocatoria.trim() == convocatoria }

fun examDayOffset(date: LocalDate, today: LocalDate): Long = ChronoUnit.DAYS.between(today, date)

enum class ExamConflict {
    NONE,
    SAME_DAY,
    SAME_TIME,
}

data class ExamDateGroup(
    val date: LocalDate,
    val exams: List<ExamWithSubject>,
    val conflict: ExamConflict,
    /** Exams sharing their exact start time with another exam on the same day. */
    val sameTimeExamIds: Set<Long>,
    /** Total exams on this date across the conflict scope (may exceed [exams].size when filtered). */
    val conflictCount: Int = exams.size,
)

data class ExamSections(val upcoming: List<ExamDateGroup>, val past: List<ExamDateGroup>) {
    val pastCount: Int
        get() = past.sumOf { it.exams.size }

    val isEmpty: Boolean
        get() = upcoming.isEmpty() && past.isEmpty()
}

/**
 * Groups [exams] by date. Upcoming (today or later) groups are chronological and carry conflict information computed
 * against [conflictScope] (typically all visible exams in the semester so convocatoria filtering never hides a real
 * overlap); past groups are listed most recent first and never flag conflicts.
 */
fun buildExamSections(
    exams: List<ExamWithSubject>,
    today: LocalDate,
    conflictScope: List<ExamWithSubject> = exams,
): ExamSections {
    val byDate = exams.groupBy { it.exam.date }
    val scopeByDate = conflictScope.groupBy { it.exam.date }
    val (pastDates, upcomingDates) = byDate.keys.sorted().partition { it < today }
    val upcoming = upcomingDates.map { date ->
        examDateGroup(date, byDate.getValue(date), scopeByDate[date].orEmpty(), detectConflicts = true)
    }
    val past =
        pastDates.asReversed().map { date ->
            examDateGroup(date, byDate.getValue(date), scopeByDate[date].orEmpty(), detectConflicts = false)
        }
    return ExamSections(upcoming, past)
}

internal fun examDateGroup(
    date: LocalDate,
    dayExams: List<ExamWithSubject>,
    scopeDayExams: List<ExamWithSubject>,
    detectConflicts: Boolean,
): ExamDateGroup {
    val sorted = dayExams.sortedWith(compareBy({ it.exam.startTime }, { it.exam.id }))
    val shouldDetectConflicts = detectConflicts && sorted.isNotEmpty()
    val sameTimeIds =
        if (shouldDetectConflicts) {
            val visibleIds = sorted.mapTo(mutableSetOf()) { it.exam.id }
            scopeDayExams
                .groupBy { it.exam.startTime }
                .values
                .filter { it.size > 1 }
                .flatten()
                .map { it.exam.id }
                .filterTo(mutableSetOf()) { it in visibleIds }
        } else {
            emptySet()
        }
    val conflict =
        when {
            sameTimeIds.isNotEmpty() -> ExamConflict.SAME_TIME
            shouldDetectConflicts && scopeDayExams.size > 1 -> ExamConflict.SAME_DAY
            else -> ExamConflict.NONE
        }
    return ExamDateGroup(date, sorted, conflict, sameTimeIds, conflictCount = scopeDayExams.size)
}

/** Editable form state for the manual exam sheet. [examId] is null when creating. */
data class ExamDraft(
    val examId: Long? = null,
    val subjectId: Long? = null,
    val convocatoria: String = "",
    val date: LocalDate? = null,
    val startTime: LocalTime = LocalTime.of(DEFAULT_EXAM_HOUR, 0),
    val rooms: String = "",
    val notes: String = "",
) {
    val isValid: Boolean
        get() = subjectId != null && convocatoria.isNotBlank() && date != null

    fun toExam(): Exam? {
        val subject = subjectId ?: return null
        val day = date ?: return null
        if (convocatoria.isBlank()) return null
        return Exam(
            id = examId ?: 0L,
            subjectId = subject,
            convocatoria = convocatoria.trim(),
            date = day,
            startTime = startTime,
            rooms = parseExamRooms(rooms).joinToString("\n"),
            notes = notes.trim(),
            isFromRemote = false,
        )
    }
}

fun Exam.toDraft(): ExamDraft =
    ExamDraft(
        examId = id,
        subjectId = subjectId,
        convocatoria = convocatoria,
        date = date,
        startTime = startTime,
        rooms = parseExamRooms(rooms).joinToString(", "),
        notes = notes,
    )

/** Inserts or updates a manual exam. Returns false when the draft is incomplete. */
suspend fun ExamDao.saveManualExam(draft: ExamDraft): Boolean {
    val exam = draft.toExam() ?: return false
    if (draft.examId == null) insertManualExam(exam) else updateManualExam(exam)
    return true
}

/** Material date pickers exchange UTC-midnight milliseconds. */
fun LocalDate.toDatePickerMillis(): Long = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

fun datePickerMillisToLocalDate(millis: Long): LocalDate =
    Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()

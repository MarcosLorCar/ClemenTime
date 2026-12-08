package com.marcoslorcar.clementime.ui.screens.subject

import com.marcoslorcar.clementime.data.ExamWithSubject
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/**
 * Pure (Android-free) calendar grid and navigation helpers for the Exams calendar view.
 * Keep Android/Compose imports out of this file so it stays a plain JVM unit-test target.
 */

private const val DAYS_PER_WEEK = 7
private const val FIRST_DAY_OF_MONTH = 1

enum class ExamViewMode { CALENDAR, LIST }

data class ExamCalendarDay(
    val date: LocalDate,
    val inCurrentMonth: Boolean,
    val isToday: Boolean,
    val isPast: Boolean,
    val exams: List<ExamWithSubject>,
    val conflict: ExamConflict,
    val sameTimeExamIds: Set<Long>
)

/**
 * Builds Monday-first 7-day week rows (4 to 6 rows) covering [month].
 *
 * Exams within each cell are sorted by start time then id. Upcoming and today cells with visible
 * exams compute conflicts against [conflictScope] using the same rules as [buildExamSections] so
 * convocatoria filters never hide real overlaps; past cells and cells without visible exams report
 * [ExamConflict.NONE].
 */
fun buildCalendarMonthWeeks(
    month: YearMonth,
    exams: List<ExamWithSubject>,
    today: LocalDate,
    conflictScope: List<ExamWithSubject> = exams
): List<List<ExamCalendarDay>> {
    val gridStart = month.atDay(FIRST_DAY_OF_MONTH)
        .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    val gridEnd = month.atEndOfMonth()
        .with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY))
    val byDate = exams.groupBy { it.exam.date }
    val scopeByDate = conflictScope.groupBy { it.exam.date }
    val totalDays = ChronoUnit.DAYS.between(gridStart, gridEnd).toInt() + 1

    val days = List(totalDays) { offset ->
        val date = gridStart.plusDays(offset.toLong())
        buildCalendarDay(
            date = date,
            month = month,
            today = today,
            dayExams = byDate[date].orEmpty(),
            scopeDayExams = scopeByDate[date].orEmpty()
        )
    }
    return days.chunked(DAYS_PER_WEEK)
}

private fun buildCalendarDay(
    date: LocalDate,
    month: YearMonth,
    today: LocalDate,
    dayExams: List<ExamWithSubject>,
    scopeDayExams: List<ExamWithSubject>
): ExamCalendarDay {
    val isPast = date.isBefore(today)
    val sorted = dayExams.sortedWith(compareBy({ it.exam.startTime }, { it.exam.id }))
    val detectConflicts = !isPast && sorted.isNotEmpty()
    val visibleIds = sorted.mapTo(mutableSetOf()) { it.exam.id }
    val sameTimeIds = if (detectConflicts) {
        scopeDayExams.groupBy { it.exam.startTime }
            .values
            .filter { it.size > 1 }
            .flatten()
            .map { it.exam.id }
            .filterTo(mutableSetOf()) { it in visibleIds }
    } else {
        emptySet()
    }
    val conflict = when {
        sameTimeIds.isNotEmpty() -> ExamConflict.SAME_TIME
        detectConflicts && scopeDayExams.size > 1 -> ExamConflict.SAME_DAY
        else -> ExamConflict.NONE
    }
    return ExamCalendarDay(
        date = date,
        inCurrentMonth = YearMonth.from(date) == month,
        isToday = date == today,
        isPast = isPast,
        exams = sorted,
        conflict = conflict,
        sameTimeExamIds = sameTimeIds
    )
}

/**
 * Returns the initial month to display: the earliest upcoming exam's month (`date >= today`),
 * falling back to the most recent past exam's month, or [today]'s month when [exams] is empty.
 */
fun initialExamCalendarMonth(exams: List<ExamWithSubject>, today: LocalDate): YearMonth {
    val targetDate = exams
        .asSequence()
        .map { it.exam.date }
        .filter { !it.isBefore(today) }
        .minOrNull()
        ?: exams.maxOfOrNull { it.exam.date }
    return targetDate?.let(YearMonth::from) ?: YearMonth.from(today)
}

/**
 * Returns the initial selected date within [month]: the earliest upcoming exam date (`date >= today`)
 * in [month], else the earliest exam date in [month], or `null` if [month] contains no exams.
 */
fun initialSelectedDateInMonth(
    month: YearMonth,
    exams: List<ExamWithSubject>,
    today: LocalDate
): LocalDate? {
    val datesInMonth = exams
        .asSequence()
        .map { it.exam.date }
        .filter { YearMonth.from(it) == month }
        .toList()
    if (datesInMonth.isEmpty()) return null
    return datesInMonth.filter { !it.isBefore(today) }.minOrNull() ?: datesInMonth.minOrNull()
}

/** Distinct sorted [YearMonth]s that have at least one exam in [exams]. */
fun examMonthsWithExams(exams: List<ExamWithSubject>): List<YearMonth> =
    exams.map { YearMonth.from(it.exam.date) }.distinct().sorted()

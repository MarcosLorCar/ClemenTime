package com.marcoslorcar.clementime.ui.screens.subject

import com.marcoslorcar.clementime.data.ExamWithSubject
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/**
 * Pure (Android-free) calendar grid and navigation helpers for the Exams calendar view. Keep Android/Compose imports
 * out of this file so it stays a plain JVM unit-test target.
 */
private const val DAYS_PER_WEEK = 7
private const val FIRST_DAY_OF_MONTH = 1

enum class ExamViewMode {
    CALENDAR,
    LIST,
}

data class ExamCalendarDay(
    val date: LocalDate,
    val inCurrentMonth: Boolean,
    val isToday: Boolean,
    val isPast: Boolean,
    val exams: List<ExamWithSubject>,
    val conflict: ExamConflict,
    val sameTimeExamIds: Set<Long>,
) {
    // A filter can leave one visible exam while another still conflicts with it.
    val directExam: ExamWithSubject?
        get() = exams.singleOrNull()?.takeIf { conflict == ExamConflict.NONE }
}

/** One entry in the dynamic multi-month vertical calendar timeline. */
sealed interface ExamCalendarMonthItem {
    val month: YearMonth

    /** Full Monday-first month grid for a month containing exams (or the fallback current month). */
    data class ActiveMonth(
        override val month: YearMonth,
        val weeks: List<List<ExamCalendarDay>>,
    ) : ExamCalendarMonthItem

    /** Compact collapsed separator for an empty month strictly between two exam months. */
    data class EmptyGapMonth(override val month: YearMonth) : ExamCalendarMonthItem
}

/**
 * Builds Monday-first 7-day week rows (4 to 6 rows) covering [month].
 *
 * Exams within each cell are sorted by start time then id. Upcoming and today cells with visible exams compute
 * conflicts against [conflictScope] using the same rules as [buildExamSections] so convocatoria filters never hide real
 * overlaps; past cells and cells without visible exams report [ExamConflict.NONE].
 */
fun buildCalendarMonthWeeks(
    month: YearMonth,
    exams: List<ExamWithSubject>,
    today: LocalDate,
    conflictScope: List<ExamWithSubject> = exams,
): List<List<ExamCalendarDay>> {
    val byDate = exams.groupBy { it.exam.date }
    val scopeByDate = if (conflictScope === exams) byDate else conflictScope.groupBy { it.exam.date }
    return buildCalendarMonthWeeks(month, byDate, today, scopeByDate)
}

private fun buildCalendarMonthWeeks(
    month: YearMonth,
    examsByDate: Map<LocalDate, List<ExamWithSubject>>,
    today: LocalDate,
    conflictScopeByDate: Map<LocalDate, List<ExamWithSubject>>,
): List<List<ExamCalendarDay>> {
    val gridStart = month.atDay(FIRST_DAY_OF_MONTH).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    val gridEnd = month.atEndOfMonth().with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY))
    val totalDays = ChronoUnit.DAYS.between(gridStart, gridEnd).toInt() + 1

    val days =
        List(totalDays) { offset ->
            val date = gridStart.plusDays(offset.toLong())
            buildCalendarDay(
                date = date,
                month = month,
                today = today,
                dayExams = examsByDate[date].orEmpty(),
                scopeDayExams = conflictScopeByDate[date].orEmpty(),
            )
        }
    return days.chunked(DAYS_PER_WEEK)
}

/**
 * Builds the dynamic multi-month chronological timeline covering [exams] without hardcoding a fixed month count.
 * Renders an [ExamCalendarMonthItem.ActiveMonth] for every month with exams and collapses empty intermediate months
 * into [ExamCalendarMonthItem.EmptyGapMonth] strips. Falls back to a single active month for [today] when [exams] is
 * empty.
 */
fun buildExamCalendarTimeline(
    exams: List<ExamWithSubject>,
    today: LocalDate,
    conflictScope: List<ExamWithSubject> = exams,
): List<ExamCalendarMonthItem> {
    if (exams.isEmpty()) {
        val fallback = YearMonth.from(today)
        return listOf(
            ExamCalendarMonthItem.ActiveMonth(
                month = fallback,
                weeks = buildCalendarMonthWeeks(fallback, emptyMap(), today, emptyMap()),
            )
        )
    }
    val byDate = exams.groupBy { it.exam.date }
    val scopeByDate = if (conflictScope === exams) byDate else conflictScope.groupBy { it.exam.date }
    val activeMonthSet = byDate.keys.mapTo(HashSet()) { YearMonth.from(it) }
    val firstMonth = activeMonthSet.min()
    val lastMonth = activeMonthSet.max()
    val items = mutableListOf<ExamCalendarMonthItem>()
    var cursor = firstMonth
    while (!cursor.isAfter(lastMonth)) {
        if (cursor in activeMonthSet) {
            items +=
                ExamCalendarMonthItem.ActiveMonth(
                    month = cursor,
                    weeks = buildCalendarMonthWeeks(cursor, byDate, today, scopeByDate),
                )
        } else {
            items += ExamCalendarMonthItem.EmptyGapMonth(month = cursor)
        }
        cursor = cursor.plusMonths(1)
    }
    return items
}

private fun buildCalendarDay(
    date: LocalDate,
    month: YearMonth,
    today: LocalDate,
    dayExams: List<ExamWithSubject>,
    scopeDayExams: List<ExamWithSubject>,
): ExamCalendarDay {
    val isPast = date.isBefore(today)
    val group = examDateGroup(date, dayExams, scopeDayExams, detectConflicts = !isPast)
    return ExamCalendarDay(
        date = date,
        inCurrentMonth = YearMonth.from(date) == month,
        isToday = date == today,
        isPast = isPast,
        exams = group.exams,
        conflict = group.conflict,
        sameTimeExamIds = group.sameTimeExamIds,
    )
}

/**
 * Returns the initial exam date to scroll to in the calendar: the earliest upcoming exam date (`date >= today`),
 * falling back to the most recent past exam date, or `null` when [exams] is empty.
 */
fun initialSelectedExamDate(exams: List<ExamWithSubject>, today: LocalDate): LocalDate? =
    exams.asSequence().map { it.exam.date }.filter { !it.isBefore(today) }.minOrNull()
        ?: exams.maxOfOrNull { it.exam.date }

/** Distinct sorted [YearMonth]s that have at least one exam in [exams]. */
fun examMonthsWithExams(exams: List<ExamWithSubject>): List<YearMonth> =
    exams.map { YearMonth.from(it.exam.date) }.distinct().sorted()

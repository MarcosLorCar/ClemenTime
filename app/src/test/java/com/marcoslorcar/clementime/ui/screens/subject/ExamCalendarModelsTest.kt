package com.marcoslorcar.clementime.ui.screens.subject

import com.marcoslorcar.clementime.data.Exam
import com.marcoslorcar.clementime.data.ExamWithSubject
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExamCalendarModelsTest {

    private fun examItem(
        id: Long,
        date: LocalDate,
        time: LocalTime = LocalTime.of(9, 0),
        convocatoria: String = "Ordinaria",
        subjectId: Long = 1L,
    ) =
        ExamWithSubject(
            exam =
                Exam(
                    id = id,
                    subjectId = subjectId,
                    convocatoria = convocatoria,
                    date = date,
                    startTime = time,
                    rooms = "Room A",
                ),
            subjectName = "Subject $subjectId",
            subjectColor = 0xFF2196F3.toInt(),
        )

    @Test
    fun buildCalendarMonthWeeks_buildsFourFiveAndSixMondayFirstRows() {
        val today = LocalDate.of(2026, 12, 15)

        // 4 weeks: Feb 2021 starts on Monday and ends on Sunday (28 days)
        val feb2021 = buildCalendarMonthWeeks(YearMonth.of(2021, 2), emptyList(), today)
        assertEquals(4, feb2021.size)
        assertTrue(feb2021.all { it.size == 7 })
        assertEquals(LocalDate.of(2021, 2, 1), feb2021.first().first().date)
        assertEquals(LocalDate.of(2021, 2, 28), feb2021.last().last().date)
        assertTrue(feb2021.flatten().all { it.inCurrentMonth })

        // 5 weeks across year boundary: Dec 2026 (Tue Dec 1 .. Thu Dec 31)
        val dec2026 = buildCalendarMonthWeeks(YearMonth.of(2026, 12), emptyList(), today)
        assertEquals(5, dec2026.size)
        assertEquals(LocalDate.of(2026, 11, 30), dec2026.first().first().date)
        assertEquals(LocalDate.of(2027, 1, 3), dec2026.last().last().date)
        assertFalse(dec2026.first().first().inCurrentMonth)
        assertTrue(dec2026.first()[1].inCurrentMonth)
        assertFalse(dec2026.last().last().inCurrentMonth)
        dec2026.forEach { week ->
            assertEquals(DayOfWeek.entries, week.map { it.date.dayOfWeek })
        }

        // 6 weeks: Aug 2026 (Sat Aug 1 .. Mon Aug 31)
        val aug2026 = buildCalendarMonthWeeks(YearMonth.of(2026, 8), emptyList(), today)
        assertEquals(6, aug2026.size)
        assertEquals(LocalDate.of(2026, 7, 27), aug2026.first().first().date)
        assertEquals(LocalDate.of(2026, 9, 6), aug2026.last().last().date)

        // Leap year Feb 2028 includes Feb 29
        val feb2028 = buildCalendarMonthWeeks(YearMonth.of(2028, 2), emptyList(), today)
        assertEquals(5, feb2028.size)
        assertTrue(feb2028.flatten().any { it.date == LocalDate.of(2028, 2, 29) && it.inCurrentMonth })
    }

    @Test
    fun buildCalendarMonthWeeks_setsTodayPastAndSortsDayExams() {
        val today = LocalDate.of(2026, 12, 15)
        val exams =
            listOf(
                examItem(3L, LocalDate.of(2026, 12, 17), LocalTime.of(16, 0)),
                examItem(2L, LocalDate.of(2026, 12, 17), LocalTime.of(9, 0)),
                examItem(1L, LocalDate.of(2026, 12, 17), LocalTime.of(9, 0)),
                examItem(4L, LocalDate.of(2026, 11, 30), LocalTime.of(10, 0)),
            )

        val days = buildCalendarMonthWeeks(YearMonth.of(2026, 12), exams, today).flatten().associateBy { it.date }

        val todayCell = days.getValue(today)
        assertTrue(todayCell.isToday)
        assertFalse(todayCell.isPast)

        val pastCell = days.getValue(LocalDate.of(2026, 12, 14))
        assertFalse(pastCell.isToday)
        assertTrue(pastCell.isPast)

        val futureCell = days.getValue(LocalDate.of(2026, 12, 17))
        assertFalse(futureCell.isToday)
        assertFalse(futureCell.isPast)
        assertEquals(listOf(1L, 2L, 3L), futureCell.exams.map { it.exam.id })

        // Out-of-month leading cell still exposes its exams
        val leadingCell = days.getValue(LocalDate.of(2026, 11, 30))
        assertFalse(leadingCell.inCurrentMonth)
        assertTrue(leadingCell.isPast)
        assertEquals(listOf(4L), leadingCell.exams.map { it.exam.id })
    }

    @Test
    fun buildCalendarMonthWeeks_detectsConflictsAcrossScopeAndIgnoresPastOrEmptyDays() {
        val today = LocalDate.of(2026, 12, 15)
        val pastDay = LocalDate.of(2026, 12, 10)
        val singleDay = today
        val sameDayDifferentTime = LocalDate.of(2026, 12, 17)
        val sameTimeDay = LocalDate.of(2026, 12, 18)
        val crossConvSameTimeDay = LocalDate.of(2026, 12, 20)
        val crossConvSameDay = LocalDate.of(2026, 12, 21)
        val hiddenOnlyConflictDay = LocalDate.of(2026, 12, 22)

        val allExams =
            listOf(
                // Past same-time -> NONE
                examItem(1L, pastDay, LocalTime.of(9, 0), "Ordinaria"),
                examItem(2L, pastDay, LocalTime.of(9, 0), "Ordinaria"),
                // Single exam today -> NONE
                examItem(3L, singleDay, LocalTime.of(10, 0), "Ordinaria"),
                // Same day, different times -> SAME_DAY
                examItem(4L, sameDayDifferentTime, LocalTime.of(9, 0), "Ordinaria"),
                examItem(5L, sameDayDifferentTime, LocalTime.of(16, 0), "Ordinaria"),
                // Same day, two at same time + one at another time -> SAME_TIME
                examItem(6L, sameTimeDay, LocalTime.of(9, 0), "Ordinaria"),
                examItem(7L, sameTimeDay, LocalTime.of(9, 0), "Ordinaria"),
                examItem(8L, sameTimeDay, LocalTime.of(16, 0), "Ordinaria"),
                // Filtered Ordinaria overlaps with hidden Parcial at same time -> SAME_TIME with visible id
                examItem(9L, crossConvSameTimeDay, LocalTime.of(9, 0), "Ordinaria"),
                examItem(10L, crossConvSameTimeDay, LocalTime.of(9, 0), "Parcial"),
                // Filtered Ordinaria shares day with hidden Parcial at another time -> SAME_DAY
                examItem(11L, crossConvSameDay, LocalTime.of(9, 0), "Ordinaria"),
                examItem(12L, crossConvSameDay, LocalTime.of(16, 0), "Parcial"),
                // Two hidden Parcial exams at same time on a day with no Ordinaria exams -> NONE
                examItem(13L, hiddenOnlyConflictDay, LocalTime.of(9, 0), "Parcial"),
                examItem(14L, hiddenOnlyConflictDay, LocalTime.of(9, 0), "Parcial"),
            )
        val filtered = filterExamsByConvocatoria(allExams, "Ordinaria")

        val days =
            buildCalendarMonthWeeks(
                    month = YearMonth.of(2026, 12),
                    exams = filtered,
                    today = today,
                    conflictScope = allExams,
                )
                .flatten()
                .associateBy { it.date }

        assertEquals(3L, days.getValue(singleDay).directExam?.exam?.id)
        listOf(
                pastDay,
                sameDayDifferentTime,
                sameTimeDay,
                crossConvSameTimeDay,
                crossConvSameDay,
                hiddenOnlyConflictDay,
            )
            .forEach { assertEquals(null, days.getValue(it).directExam) }

        assertEquals(ExamConflict.NONE, days.getValue(pastDay).conflict)
        assertEquals(emptySet<Long>(), days.getValue(pastDay).sameTimeExamIds)

        assertEquals(ExamConflict.NONE, days.getValue(singleDay).conflict)
        assertEquals(emptySet<Long>(), days.getValue(singleDay).sameTimeExamIds)

        assertEquals(ExamConflict.SAME_DAY, days.getValue(sameDayDifferentTime).conflict)
        assertEquals(emptySet<Long>(), days.getValue(sameDayDifferentTime).sameTimeExamIds)

        assertEquals(ExamConflict.SAME_TIME, days.getValue(sameTimeDay).conflict)
        assertEquals(setOf(6L, 7L), days.getValue(sameTimeDay).sameTimeExamIds)

        assertEquals(ExamConflict.SAME_TIME, days.getValue(crossConvSameTimeDay).conflict)
        assertEquals(setOf(9L), days.getValue(crossConvSameTimeDay).sameTimeExamIds)

        assertEquals(ExamConflict.SAME_DAY, days.getValue(crossConvSameDay).conflict)
        assertEquals(emptySet<Long>(), days.getValue(crossConvSameDay).sameTimeExamIds)

        assertEquals(ExamConflict.NONE, days.getValue(hiddenOnlyConflictDay).conflict)
        assertEquals(emptySet<Long>(), days.getValue(hiddenOnlyConflictDay).sameTimeExamIds)
    }

    @Test
    fun buildExamCalendarTimeline_adaptsToOneTwoAndGappedMonths() {
        val today = LocalDate.of(2026, 12, 8)

        // Empty exams -> falls back to today's single active month
        val emptyTimeline = buildExamCalendarTimeline(emptyList(), today)
        assertEquals(1, emptyTimeline.size)
        assertTrue(emptyTimeline[0] is ExamCalendarMonthItem.ActiveMonth)
        assertEquals(YearMonth.of(2026, 12), emptyTimeline[0].month)

        // Single month (e.g. 2C Extraordinaria in June) -> 1 active month
        val singleMonth =
            buildExamCalendarTimeline(
                listOf(
                    examItem(1L, LocalDate.of(2027, 6, 14)),
                    examItem(2L, LocalDate.of(2027, 6, 25)),
                ),
                today,
            )
        assertEquals(listOf(YearMonth.of(2027, 6)), singleMonth.map { it.month })
        assertTrue(singleMonth.all { it is ExamCalendarMonthItem.ActiveMonth })

        // Cross-year consecutive months (Dec 2026 -> Jan 2027) -> 2 active months
        val twoMonths =
            buildExamCalendarTimeline(
                listOf(
                    examItem(1L, LocalDate.of(2026, 12, 17)),
                    examItem(2L, LocalDate.of(2027, 1, 13)),
                ),
                today,
            )
        assertEquals(
            listOf(YearMonth.of(2026, 12), YearMonth.of(2027, 1)),
            twoMonths.map { it.month },
        )
        assertTrue(twoMonths.all { it is ExamCalendarMonthItem.ActiveMonth })

        // Intermediate empty month (Oct Parcial + Dec/Jan Ordinaria) -> collapsed EmptyGapMonth for Nov
        val withGap =
            buildExamCalendarTimeline(
                listOf(
                    examItem(1L, LocalDate.of(2026, 10, 28), convocatoria = "Parcial"),
                    examItem(2L, LocalDate.of(2026, 12, 17)),
                    examItem(3L, LocalDate.of(2027, 1, 13)),
                ),
                today,
            )
        assertEquals(
            listOf(
                YearMonth.of(2026, 10),
                YearMonth.of(2026, 11),
                YearMonth.of(2026, 12),
                YearMonth.of(2027, 1),
            ),
            withGap.map { it.month },
        )
        assertTrue(withGap[0] is ExamCalendarMonthItem.ActiveMonth)
        assertTrue(withGap[1] is ExamCalendarMonthItem.EmptyGapMonth)
        assertTrue(withGap[2] is ExamCalendarMonthItem.ActiveMonth)
        assertTrue(withGap[3] is ExamCalendarMonthItem.ActiveMonth)
    }

    @Test
    fun initialSelectedExamDate_picksEarliestUpcomingElseMostRecentPastElseNull() {
        val today = LocalDate.of(2026, 12, 15)

        assertNull(initialSelectedExamDate(emptyList(), today))

        // Mix of past and upcoming (unsorted): earliest upcoming wins
        val mixed =
            listOf(
                examItem(1L, LocalDate.of(2027, 1, 13)),
                examItem(2L, LocalDate.of(2026, 11, 5)),
                examItem(3L, LocalDate.of(2026, 12, 18)),
            )
        assertEquals(LocalDate.of(2026, 12, 18), initialSelectedExamDate(mixed, today))

        // Exam on today counts as upcoming
        assertEquals(today, initialSelectedExamDate(mixed + examItem(4L, today), today))

        // Only past exams: most recent past exam date wins
        val onlyPast =
            listOf(
                examItem(1L, LocalDate.of(2026, 5, 10)),
                examItem(2L, LocalDate.of(2026, 10, 22)),
                examItem(3L, LocalDate.of(2026, 6, 15)),
            )
        assertEquals(LocalDate.of(2026, 10, 22), initialSelectedExamDate(onlyPast, today))
    }

    @Test
    fun examMonthsWithExams_returnsDistinctSortedMonths() {
        assertEquals(emptyList<YearMonth>(), examMonthsWithExams(emptyList()))

        val exams =
            listOf(
                examItem(1L, LocalDate.of(2027, 1, 15)),
                examItem(2L, LocalDate.of(2026, 12, 18)),
                examItem(3L, LocalDate.of(2026, 12, 22)),
                examItem(4L, LocalDate.of(2026, 6, 5)),
                examItem(5L, LocalDate.of(2027, 1, 20)),
            )
        assertEquals(
            listOf(YearMonth.of(2026, 6), YearMonth.of(2026, 12), YearMonth.of(2027, 1)),
            examMonthsWithExams(exams),
        )
    }

    @Test
    fun buildExamCalendarTimeline_preservesCrossConvocatoriaConflictsAcrossMultipleMonths() {
        val today = LocalDate.of(2026, 12, 1)
        val allExams =
            listOf(
                // Active month 1: Dec 2026 (cross-convocatoria same-time conflict)
                examItem(
                    1L,
                    LocalDate.of(2026, 12, 18),
                    LocalTime.of(9, 0),
                    convocatoria = "Ordinaria",
                    subjectId = 1L,
                ),
                examItem(2L, LocalDate.of(2026, 12, 18), LocalTime.of(9, 0), convocatoria = "Parcial", subjectId = 2L),
                // Active month 2: Jan 2027 (same-day different-time conflict across convocatorias)
                examItem(3L, LocalDate.of(2027, 1, 14), LocalTime.of(9, 0), convocatoria = "Ordinaria", subjectId = 3L),
                examItem(4L, LocalDate.of(2027, 1, 14), LocalTime.of(16, 0), convocatoria = "Parcial", subjectId = 4L),
                // Gap month: Feb 2027 (no exams)
                // Active month 3: Mar 2027 (single clean Ordinaria exam, plus same-time within Ordinaria)
                examItem(
                    5L,
                    LocalDate.of(2027, 3, 10),
                    LocalTime.of(10, 0),
                    convocatoria = "Ordinaria",
                    subjectId = 5L,
                ),
                examItem(6L, LocalDate.of(2027, 3, 20), LocalTime.of(9, 0), convocatoria = "Ordinaria", subjectId = 6L),
                examItem(7L, LocalDate.of(2027, 3, 20), LocalTime.of(9, 0), convocatoria = "Ordinaria", subjectId = 7L),
            )
        val filtered = filterExamsByConvocatoria(allExams, "Ordinaria")

        val timeline = buildExamCalendarTimeline(filtered, today, conflictScope = allExams)

        assertEquals(
            listOf(
                YearMonth.of(2026, 12),
                YearMonth.of(2027, 1),
                YearMonth.of(2027, 2),
                YearMonth.of(2027, 3),
            ),
            timeline.map { it.month },
        )
        assertTrue(timeline[0] is ExamCalendarMonthItem.ActiveMonth)
        assertTrue(timeline[1] is ExamCalendarMonthItem.ActiveMonth)
        assertTrue(timeline[2] is ExamCalendarMonthItem.EmptyGapMonth)
        assertTrue(timeline[3] is ExamCalendarMonthItem.ActiveMonth)

        // Each active month must match standalone buildCalendarMonthWeeks identically.
        timeline.filterIsInstance<ExamCalendarMonthItem.ActiveMonth>().forEach { active ->
            assertEquals(
                buildCalendarMonthWeeks(active.month, filtered, today, conflictScope = allExams),
                active.weeks,
            )
        }

        val allDays =
            timeline
                .filterIsInstance<ExamCalendarMonthItem.ActiveMonth>()
                .flatMap { it.weeks.flatten() }
                .filter { it.inCurrentMonth }
                .associateBy { it.date }

        val dec18 = allDays.getValue(LocalDate.of(2026, 12, 18))
        assertEquals(ExamConflict.SAME_TIME, dec18.conflict)
        assertEquals(setOf(1L), dec18.sameTimeExamIds)
        assertNull(dec18.directExam)

        val jan14 = allDays.getValue(LocalDate.of(2027, 1, 14))
        assertEquals(ExamConflict.SAME_DAY, jan14.conflict)
        assertEquals(emptySet<Long>(), jan14.sameTimeExamIds)
        assertNull(jan14.directExam)

        val mar10 = allDays.getValue(LocalDate.of(2027, 3, 10))
        assertEquals(ExamConflict.NONE, mar10.conflict)
        assertEquals(5L, mar10.directExam?.exam?.id)

        val mar20 = allDays.getValue(LocalDate.of(2027, 3, 20))
        assertEquals(ExamConflict.SAME_TIME, mar20.conflict)
        assertEquals(setOf(6L, 7L), mar20.sameTimeExamIds)
        assertNull(mar20.directExam)

        // Filtered empty list with non-empty conflictScope still falls back cleanly with no conflicts.
        val emptyFiltered = buildExamCalendarTimeline(emptyList(), today, conflictScope = allExams)
        assertEquals(1, emptyFiltered.size)
        val fallback = emptyFiltered.single() as ExamCalendarMonthItem.ActiveMonth
        assertEquals(YearMonth.from(today), fallback.month)
        assertTrue(fallback.weeks.flatten().all { it.exams.isEmpty() && it.conflict == ExamConflict.NONE })
    }
}

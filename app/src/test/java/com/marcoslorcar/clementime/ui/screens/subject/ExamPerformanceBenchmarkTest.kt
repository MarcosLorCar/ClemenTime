package com.marcoslorcar.clementime.ui.screens.subject

import com.marcoslorcar.clementime.data.Exam
import com.marcoslorcar.clementime.data.ExamWithSubject
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Repeatable before-and-after JVM benchmarks comparing:
 * 1. Baseline O(M * E) per-month grouping vs hoisted O(E) grouping in [buildExamCalendarTimeline] on the 136-exam,
 *    4-active-month UCLM ESII dataset (`schedules/dist/uclm/esii/exams.json`).
 * 2. Baseline uncached per-date `DateTimeFormatter` compilation vs [ExamDateFormatterCache] across 120 distinct dates.
 */
class ExamPerformanceBenchmarkTest {

    @Serializable
    private data class RawScheduleExam(
        val id: String,
        val convocatoria: String,
        val asignatura: String,
        @SerialName("fecha") val date: String,
        @SerialName("hora") val time: String,
        @SerialName("aulas") val rooms: List<String> = emptyList(),
    )

    private val json = Json { ignoreUnknownKeys = true }

    private fun loadEsii136ExamDataset(): List<ExamWithSubject> {
        val candidates =
            listOf(
                File("../schedules/dist/uclm/esii/exams.json"),
                File("schedules/dist/uclm/esii/exams.json"),
            )
        val file = candidates.firstOrNull { it.isFile }
        if (file != null) {
            val raw = json.decodeFromString<List<RawScheduleExam>>(file.readText())
            return raw.mapIndexed { index, item ->
                ExamWithSubject(
                    exam =
                        Exam(
                            id = index.toLong() + 1L,
                            subjectId = (index % 40).toLong() + 1L,
                            convocatoria = item.convocatoria,
                            date = LocalDate.parse(item.date),
                            startTime = LocalTime.parse(item.time),
                            rooms = item.rooms.joinToString("\n"),
                        ),
                    subjectName = item.asignatura,
                    subjectColor = 0xFF2196F3.toInt(),
                )
            }
        }
        // Deterministic fallback matching ESII's 136 exams across 4 active months (Jan, May, Jun, Jul).
        val monthCounts =
            listOf(
                YearMonth.of(2027, 1) to 34,
                YearMonth.of(2027, 5) to 24,
                YearMonth.of(2027, 6) to 73,
                YearMonth.of(2027, 7) to 5,
            )
        var nextId = 1L
        return buildList(136) {
            monthCounts.forEach { (month, count) ->
                repeat(count) { idx ->
                    val day = (idx % 12) + 8
                    val hour = if (idx % 2 == 0) 9 else 16
                    add(
                        ExamWithSubject(
                            exam =
                                Exam(
                                    id = nextId,
                                    subjectId = (nextId % 40) + 1L,
                                    convocatoria = if (idx % 2 == 0) "Ordinaria" else "Extraordinaria",
                                    date = month.atDay(day),
                                    startTime = LocalTime.of(hour, 0),
                                    rooms = "Room A",
                                ),
                            subjectName = "Subject $nextId",
                            subjectColor = 0xFF2196F3.toInt(),
                        )
                    )
                    nextId++
                }
            }
        }
    }

    /** Reference baseline matching the pre-optimization O(M * E) per-month grouping implementation. */
    private fun baselineBuildExamCalendarTimeline(
        exams: List<ExamWithSubject>,
        today: LocalDate,
        conflictScope: List<ExamWithSubject> = exams,
    ): List<ExamCalendarMonthItem> {
        val examMonths = examMonthsWithExams(exams)
        if (examMonths.isEmpty()) {
            val fallback = YearMonth.from(today)
            return listOf(
                ExamCalendarMonthItem.ActiveMonth(
                    month = fallback,
                    weeks = baselineBuildCalendarMonthWeeks(fallback, exams, today, conflictScope),
                )
            )
        }
        val activeMonthSet = examMonths.toSet()
        val firstMonth = examMonths.first()
        val lastMonth = examMonths.last()
        val items = mutableListOf<ExamCalendarMonthItem>()
        var cursor = firstMonth
        while (!cursor.isAfter(lastMonth)) {
            if (cursor in activeMonthSet) {
                items +=
                    ExamCalendarMonthItem.ActiveMonth(
                        month = cursor,
                        weeks = baselineBuildCalendarMonthWeeks(cursor, exams, today, conflictScope),
                    )
            } else {
                items += ExamCalendarMonthItem.EmptyGapMonth(month = cursor)
            }
            cursor = cursor.plusMonths(1)
        }
        return items
    }

    private fun baselineBuildCalendarMonthWeeks(
        month: YearMonth,
        exams: List<ExamWithSubject>,
        today: LocalDate,
        conflictScope: List<ExamWithSubject>,
    ): List<List<ExamCalendarDay>> {
        val gridStart = month.atDay(1).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val gridEnd = month.atEndOfMonth().with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY))
        val byDate = exams.groupBy { it.exam.date }
        val scopeByDate = conflictScope.groupBy { it.exam.date }
        val totalDays = ChronoUnit.DAYS.between(gridStart, gridEnd).toInt() + 1

        val days =
            List(totalDays) { offset ->
                val date = gridStart.plusDays(offset.toLong())
                val isPast = date.isBefore(today)
                val group =
                    examDateGroup(date, byDate[date].orEmpty(), scopeByDate[date].orEmpty(), detectConflicts = !isPast)
                ExamCalendarDay(
                    date = date,
                    inCurrentMonth = YearMonth.from(date) == month,
                    isToday = date == today,
                    isPast = isPast,
                    exams = group.exams,
                    conflict = group.conflict,
                    sameTimeExamIds = group.sameTimeExamIds,
                )
            }
        return days.chunked(7)
    }

    private class CountingList<T>(private val delegate: List<T>) : List<T> by delegate {
        var iteratorCalls: Int = 0
            private set

        override fun iterator(): Iterator<T> {
            iteratorCalls++
            return delegate.iterator()
        }
    }

    @Test
    fun benchmark_buildExamCalendarTimeline_136Exams4ActiveMonths_hoistedGroupingEliminatesRepeatedPasses() {
        val exams = loadEsii136ExamDataset()
        assertEquals(136, exams.size)
        val activeMonths = examMonthsWithExams(exams)
        assertEquals(4, activeMonths.size)

        val today = LocalDate.of(2027, 1, 5)

        // 1. Verify exact output equivalence for both same-reference conflictScope and filtered convocatoria.
        val baselineAll = baselineBuildExamCalendarTimeline(exams, today)
        val updatedAll = buildExamCalendarTimeline(exams, today)
        assertEquals(baselineAll, updatedAll)

        val ordinaria = filterExamsByConvocatoria(exams, "Ordinaria")
        val baselineFiltered = baselineBuildExamCalendarTimeline(ordinaria, today, conflictScope = exams)
        val updatedFiltered = buildExamCalendarTimeline(ordinaria, today, conflictScope = exams)
        assertEquals(baselineFiltered, updatedFiltered)

        // 2. Instrument full-list iterations: updated timeline scans exams once (vs 1 + 2*M = 9x in baseline).
        val baselineCounting = CountingList(exams)
        baselineBuildExamCalendarTimeline(baselineCounting, today)
        assertEquals(1 + 2 * activeMonths.size, baselineCounting.iteratorCalls)

        val updatedCounting = CountingList(exams)
        buildExamCalendarTimeline(updatedCounting, today)
        assertEquals(1, updatedCounting.iteratorCalls)

        val updatedFilteredCounting = CountingList(ordinaria)
        val updatedScopeCounting = CountingList(exams)
        buildExamCalendarTimeline(updatedFilteredCounting, today, conflictScope = updatedScopeCounting)
        assertEquals(1, updatedFilteredCounting.iteratorCalls)
        assertEquals(1, updatedScopeCounting.iteratorCalls)

        // 3. Repeatable before-and-after timing benchmark.
        val warmupRuns = 200
        val measuredRuns = 1_500
        repeat(warmupRuns) {
            baselineBuildExamCalendarTimeline(exams, today)
            buildExamCalendarTimeline(exams, today)
        }

        val baselineStart = System.nanoTime()
        var baselineSink = 0
        repeat(measuredRuns) {
            baselineSink += baselineBuildExamCalendarTimeline(exams, today).size
        }
        val baselineNs = System.nanoTime() - baselineStart

        val updatedStart = System.nanoTime()
        var updatedSink = 0
        repeat(measuredRuns) {
            updatedSink += buildExamCalendarTimeline(exams, today).size
        }
        val updatedNs = System.nanoTime() - updatedStart

        assertEquals(baselineSink, updatedSink)
        val baselineMs = baselineNs / 1_000_000.0
        val updatedMs = updatedNs / 1_000_000.0
        val speedup = baselineNs.toDouble() / updatedNs.coerceAtLeast(1L).toDouble()
        println(
            String.format(
                Locale.US,
                "BENCHMARK buildExamCalendarTimeline (136 exams, 4 active months, %d runs): baseline=%.2f ms, updated=%.2f ms, speedup=%.2fx",
                measuredRuns,
                baselineMs,
                updatedMs,
                speedup,
            )
        )
        assertTrue(
            "Expected hoisted timeline grouping (%.2f ms) to be faster than baseline (%.2f ms)"
                .format(Locale.US, updatedMs, baselineMs),
            updatedNs < baselineNs,
        )
    }

    @Test
    fun benchmark_localizedDateFormatting_120DistinctDates_cachedFormatterEliminatesRecompilation() {
        val locale = Locale.forLanguageTag("es-ES")
        val dates = List(120) { offset -> LocalDate.of(2027, 1, 1).plusDays(offset.toLong()) }
        val months = List(7) { offset -> YearMonth.of(2027, 1).plusMonths(offset.toLong()) }

        fun resolvePattern(loc: Locale, skeleton: String): String =
            when (skeleton) {
                EXAM_SHORT_DATE_SKELETON -> if (loc.language == "es") "EEE, d MMM" else "EEE, MMM d"
                EXAM_FULL_DATE_SKELETON -> if (loc.language == "es") "EEEE, d 'de' MMMM 'de' y" else "EEEE, MMMM d, y"
                else -> skeleton
            }

        val baselineResolutions = AtomicInteger(0)
        val baselineCompilations = AtomicInteger(0)
        fun baselineFormatAll(): List<String> =
            buildList(dates.size + months.size) {
                dates.forEach { date ->
                    baselineResolutions.incrementAndGet()
                    val pattern = resolvePattern(locale, EXAM_FULL_DATE_SKELETON)
                    baselineCompilations.incrementAndGet()
                    add(
                        DateTimeFormatter.ofPattern(pattern, locale).format(date).replaceFirstChar {
                            it.titlecase(locale)
                        }
                    )
                }
                months.forEach { month ->
                    baselineCompilations.incrementAndGet()
                    add(
                        DateTimeFormatter.ofPattern(CALENDAR_MONTH_TITLE_PATTERN, locale)
                            .format(month)
                            .replaceFirstChar { it.titlecase(locale) }
                    )
                }
            }

        val cachedResolutions = AtomicInteger(0)
        val cachedCompilations = AtomicInteger(0)
        val cache =
            ExamDateFormatterCache(
                skeletonPatternResolver = { loc, skeleton ->
                    cachedResolutions.incrementAndGet()
                    resolvePattern(loc, skeleton)
                },
                formatterFactory = { pattern, loc ->
                    cachedCompilations.incrementAndGet()
                    DateTimeFormatter.ofPattern(pattern, loc)
                },
            )
        fun cachedFormatAll(): List<String> =
            buildList(dates.size + months.size) {
                dates.forEach { date -> add(cache.formatDate(date, EXAM_FULL_DATE_SKELETON, locale)) }
                months.forEach { month -> add(cache.formatMonthTitle(month, locale)) }
            }

        // Verify identical output and exact resolution/compilation counts on a single full calendar pass.
        val baselinePass = baselineFormatAll()
        val cachedPass = cachedFormatAll()
        assertEquals(baselinePass, cachedPass)
        assertEquals(dates.size, baselineResolutions.get())
        assertEquals(dates.size + months.size, baselineCompilations.get())
        assertEquals(1, cachedResolutions.get())
        assertEquals(2, cachedCompilations.get())

        val warmupRuns = 50
        val measuredRuns = 300
        repeat(warmupRuns) {
            baselineFormatAll()
            cachedFormatAll()
        }

        val baselineStart = System.nanoTime()
        var baselineChars = 0
        repeat(measuredRuns) {
            baselineChars += baselineFormatAll().sumOf(String::length)
        }
        val baselineNs = System.nanoTime() - baselineStart

        val cachedStart = System.nanoTime()
        var cachedChars = 0
        repeat(measuredRuns) {
            cachedChars += cachedFormatAll().sumOf(String::length)
        }
        val cachedNs = System.nanoTime() - cachedStart

        assertEquals(baselineChars, cachedChars)
        // Still only 1 skeleton resolution and 2 compilations across all warmup + measured runs.
        assertEquals(1, cachedResolutions.get())
        assertEquals(2, cachedCompilations.get())

        val baselineMs = baselineNs / 1_000_000.0
        val cachedMs = cachedNs / 1_000_000.0
        val speedup = baselineNs.toDouble() / cachedNs.coerceAtLeast(1L).toDouble()
        println(
            String.format(
                Locale.US,
                "BENCHMARK localizedFormatting (120 dates + 7 months, %d runs): baseline=%.2f ms, cached=%.2f ms, speedup=%.2fx",
                measuredRuns,
                baselineMs,
                cachedMs,
                speedup,
            )
        )
        assertTrue(
            "Expected cached formatter (%.2f ms) to be faster than baseline (%.2f ms)"
                .format(Locale.US, cachedMs, baselineMs),
            cachedNs < baselineNs,
        )
    }
}

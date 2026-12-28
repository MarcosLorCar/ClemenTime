package com.marcoslorcar.clementime.ui.screens.subject

import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

class ExamFormattingTest {

    private fun testSkeletonPattern(locale: Locale, skeleton: String): String =
        when (skeleton) {
            EXAM_SHORT_DATE_SKELETON -> if (locale.language == "es") "EEE, d MMM" else "EEE, MMM d"
            EXAM_FULL_DATE_SKELETON -> if (locale.language == "es") "EEEE, d 'de' MMMM 'de' y" else "EEEE, MMMM d, y"
            else -> skeleton
        }

    @Test
    fun formatterCache_reusesFormatterAcrossDistinctDatesInSameLocale() {
        val patternResolutions = AtomicInteger(0)
        val formatterCompilations = AtomicInteger(0)
        val cache =
            ExamDateFormatterCache(
                skeletonPatternResolver = { locale, skeleton ->
                    patternResolutions.incrementAndGet()
                    testSkeletonPattern(locale, skeleton)
                },
                formatterFactory = { pattern, locale ->
                    formatterCompilations.incrementAndGet()
                    DateTimeFormatter.ofPattern(pattern, locale)
                },
            )
        val locale = Locale.forLanguageTag("es-ES")
        val startDate = LocalDate.of(2027, 1, 1)

        val expectedShortFormatter =
            DateTimeFormatter.ofPattern(testSkeletonPattern(locale, EXAM_SHORT_DATE_SKELETON), locale)
        val expectedFullFormatter =
            DateTimeFormatter.ofPattern(testSkeletonPattern(locale, EXAM_FULL_DATE_SKELETON), locale)
        val expectedMonthFormatter = DateTimeFormatter.ofPattern(CALENDAR_MONTH_TITLE_PATTERN, locale)

        for (dayOffset in 0L until 120L) {
            val date = startDate.plusDays(dayOffset)
            assertEquals(
                expectedShortFormatter.format(date).replaceFirstChar { it.titlecase(locale) },
                cache.formatDate(date, EXAM_SHORT_DATE_SKELETON, locale),
            )
            assertEquals(
                expectedFullFormatter.format(date).replaceFirstChar { it.titlecase(locale) },
                cache.formatDate(date, EXAM_FULL_DATE_SKELETON, locale),
            )
        }
        for (monthOffset in 0L until 7L) {
            val month = YearMonth.of(2027, 1).plusMonths(monthOffset)
            assertEquals(
                expectedMonthFormatter.format(month).replaceFirstChar { it.titlecase(locale) },
                cache.formatMonthTitle(month, locale),
            )
        }

        // At most one skeleton resolution per (locale, skeleton) and one compilation per (locale, spec).
        assertEquals(2, patternResolutions.get())
        assertEquals(3, formatterCompilations.get())
        assertSame(
            cache.formatterForSkeleton(EXAM_SHORT_DATE_SKELETON, locale),
            cache.formatterForSkeleton(EXAM_SHORT_DATE_SKELETON, Locale.forLanguageTag("es-ES")),
        )
    }

    @Test
    fun formatterCache_separatesEntriesAcrossLocalesAndSkeletonVsPattern() {
        val patternResolutions = AtomicInteger(0)
        val formatterCompilations = AtomicInteger(0)
        val cache =
            ExamDateFormatterCache(
                skeletonPatternResolver = { locale, skeleton ->
                    patternResolutions.incrementAndGet()
                    testSkeletonPattern(locale, skeleton)
                },
                formatterFactory = { pattern, locale ->
                    formatterCompilations.incrementAndGet()
                    DateTimeFormatter.ofPattern(pattern, locale)
                },
            )
        val usLocale = Locale.US
        val esLocale = Locale.forLanguageTag("es-ES")
        val frLocale = Locale.FRANCE
        val date = LocalDate.of(2027, 1, 14)
        val month = YearMonth.of(2027, 1)

        val usFull = cache.formatDate(date, EXAM_FULL_DATE_SKELETON, usLocale)
        val esFull = cache.formatDate(date, EXAM_FULL_DATE_SKELETON, esLocale)
        val frFull = cache.formatDate(date, EXAM_FULL_DATE_SKELETON, frLocale)

        assertNotEquals(usFull, esFull)
        assertNotEquals(esFull, frFull)
        assertEquals(
            DateTimeFormatter.ofPattern(testSkeletonPattern(usLocale, EXAM_FULL_DATE_SKELETON), usLocale)
                .format(date)
                .replaceFirstChar { it.titlecase(usLocale) },
            usFull,
        )
        assertEquals(
            DateTimeFormatter.ofPattern(testSkeletonPattern(esLocale, EXAM_FULL_DATE_SKELETON), esLocale)
                .format(date)
                .replaceFirstChar { it.titlecase(esLocale) },
            esFull,
        )

        val usMonth = cache.formatMonthTitle(month, usLocale)
        val esMonth = cache.formatMonthTitle(month, esLocale)
        val frMonth = cache.formatMonthTitle(month, frLocale)
        assertEquals(
            DateTimeFormatter.ofPattern(CALENDAR_MONTH_TITLE_PATTERN, usLocale).format(month).replaceFirstChar {
                it.titlecase(usLocale)
            },
            usMonth,
        )
        assertEquals(
            DateTimeFormatter.ofPattern(CALENDAR_MONTH_TITLE_PATTERN, esLocale).format(month).replaceFirstChar {
                it.titlecase(esLocale)
            },
            esMonth,
        )
        assertEquals(
            DateTimeFormatter.ofPattern(CALENDAR_MONTH_TITLE_PATTERN, frLocale).format(month).replaceFirstChar {
                it.titlecase(frLocale)
            },
            frMonth,
        )

        assertNotSame(
            cache.formatterForSkeleton(EXAM_FULL_DATE_SKELETON, usLocale),
            cache.formatterForSkeleton(EXAM_FULL_DATE_SKELETON, esLocale),
        )
        // Skeleton and literal pattern namespaces are distinct even if the same string is passed.
        assertNotSame(
            cache.formatterForSkeleton("LLLL yyyy", usLocale),
            cache.formatterForPattern("LLLL yyyy", usLocale),
        )
        assertEquals(4, patternResolutions.get())
        assertEquals(7, formatterCompilations.get())
    }

    @Test
    fun formatCalendarMonthTitle_returnsCapitalizedLocalizedMonthTitle() {
        val month = YearMonth.of(2027, 1)
        val locales = listOf(Locale.US, Locale.forLanguageTag("es-ES"), Locale.FRANCE)
        locales.forEach { locale ->
            val expected =
                DateTimeFormatter.ofPattern(CALENDAR_MONTH_TITLE_PATTERN, locale).format(month).replaceFirstChar {
                    it.titlecase(locale)
                }
            assertEquals(expected, formatCalendarMonthTitle(month, locale))
        }
    }

    @Test
    fun formatterCache_isThreadSafeUnderConcurrentLookups() {
        val patternResolutions = AtomicInteger(0)
        val formatterCompilations = AtomicInteger(0)
        val cache =
            ExamDateFormatterCache(
                skeletonPatternResolver = { locale, skeleton ->
                    patternResolutions.incrementAndGet()
                    testSkeletonPattern(locale, skeleton)
                },
                formatterFactory = { pattern, locale ->
                    formatterCompilations.incrementAndGet()
                    DateTimeFormatter.ofPattern(pattern, locale)
                },
            )
        val locales = listOf(Locale.US, Locale.forLanguageTag("es-ES"))
        val executor = Executors.newFixedThreadPool(4)
        try {
            val tasks =
                List(16) { worker ->
                    Callable {
                        val locale = locales[worker % locales.size]
                        for (day in 0L until 30L) {
                            cache.formatDate(LocalDate.of(2027, 1, 1).plusDays(day), EXAM_FULL_DATE_SKELETON, locale)
                            cache.formatMonthTitle(YearMonth.of(2027, 1).plusMonths(day % 4), locale)
                        }
                    }
                }
            executor.invokeAll(tasks).forEach { it.get() }
        } finally {
            executor.shutdownNow()
        }

        assertEquals(locales.size, patternResolutions.get())
        assertEquals(locales.size * 2, formatterCompilations.get())
    }
}

package com.marcoslorcar.clementime.ui.screens.subject

import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.marcoslorcar.clementime.R
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

internal const val EXAM_SHORT_DATE_SKELETON = "EEEdMMM"
internal const val EXAM_FULL_DATE_SKELETON = "EEEEdMMMMy"
internal const val CALENDAR_MONTH_TITLE_PATTERN = "LLLL yyyy"

private val examTimeFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

internal class ExamDateFormatterCache(
    private val skeletonPatternResolver: (Locale, String) -> String = DateFormat::getBestDateTimePattern,
    private val formatterFactory: (String, Locale) -> DateTimeFormatter = DateTimeFormatter::ofPattern,
) {
    private data class CacheKey(val localeTag: String, val spec: String, val isSkeleton: Boolean)

    private val cache = ConcurrentHashMap<CacheKey, DateTimeFormatter>()

    fun formatterForSkeleton(skeleton: String, locale: Locale): DateTimeFormatter =
        cache.computeIfAbsent(CacheKey(locale.toLanguageTag(), skeleton, isSkeleton = true)) {
            formatterFactory(skeletonPatternResolver(locale, skeleton), locale)
        }

    fun formatterForPattern(pattern: String, locale: Locale): DateTimeFormatter =
        cache.computeIfAbsent(CacheKey(locale.toLanguageTag(), pattern, isSkeleton = false)) {
            formatterFactory(pattern, locale)
        }

    fun formatDate(date: LocalDate, skeleton: String, locale: Locale): String =
        formatterForSkeleton(skeleton, locale).format(date).replaceFirstChar { it.titlecase(locale) }

    fun formatMonthTitle(month: YearMonth, locale: Locale): String =
        formatterForPattern(CALENDAR_MONTH_TITLE_PATTERN, locale).format(month).replaceFirstChar {
            it.titlecase(locale)
        }
}

private val defaultFormatterCache = ExamDateFormatterCache()

fun formatExamTime(time: LocalTime): String = time.format(examTimeFormatter)

fun formatCalendarMonthTitle(month: YearMonth, locale: Locale): String =
    defaultFormatterCache.formatMonthTitle(month, locale)

private fun formatLocalizedDate(date: LocalDate, skeleton: String, locale: Locale): String =
    defaultFormatterCache.formatDate(date, skeleton, locale)

/** Short date header, e.g. `Thu, 17 Dec`. */
@Composable
fun examShortDate(date: LocalDate): String {
    val locale = LocalLocale.current.platformLocale
    return remember(date, locale) { formatLocalizedDate(date, EXAM_SHORT_DATE_SKELETON, locale) }
}

/** Full date, e.g. `Thursday, 17 December 2026`. */
@Composable
fun examFullDate(date: LocalDate): String {
    val locale = LocalLocale.current.platformLocale
    return remember(date, locale) { formatLocalizedDate(date, EXAM_FULL_DATE_SKELETON, locale) }
}

/** Understated relative timing for a day offset from today (negative values are in the past). */
@Composable
fun examRelativeLabel(dayOffset: Long): String {
    val days = dayOffset.coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()
    return when {
        days == 0 -> stringResource(R.string.exam_relative_today)
        days == 1 -> stringResource(R.string.exam_relative_tomorrow)
        days == -1 -> stringResource(R.string.exam_relative_yesterday)
        days > 1 -> pluralStringResource(R.plurals.exam_relative_in_days, days, days)
        else -> pluralStringResource(R.plurals.exam_relative_days_ago, -days, -days)
    }
}

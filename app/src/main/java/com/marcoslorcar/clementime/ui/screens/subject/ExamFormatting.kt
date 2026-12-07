package com.marcoslorcar.clementime.ui.screens.subject

import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.marcoslorcar.clementime.R
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val examTimeFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

fun formatExamTime(time: LocalTime): String = time.format(examTimeFormatter)

private fun formatLocalizedDate(date: LocalDate, skeleton: String, locale: Locale): String =
    DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale)
        .format(date)
        .replaceFirstChar { it.titlecase(locale) }

/** Short date header, e.g. `Thu, 17 Dec`. */
@Composable
fun examShortDate(date: LocalDate): String {
    val locale = LocalConfiguration.current.locales[0]
    return remember(date, locale) { formatLocalizedDate(date, "EEEdMMM", locale) }
}

/** Full date, e.g. `Thursday, 17 December 2026`. */
@Composable
fun examFullDate(date: LocalDate): String {
    val locale = LocalConfiguration.current.locales[0]
    return remember(date, locale) { formatLocalizedDate(date, "EEEEdMMMMy", locale) }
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

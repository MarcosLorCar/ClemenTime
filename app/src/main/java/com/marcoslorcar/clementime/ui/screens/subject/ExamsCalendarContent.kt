package com.marcoslorcar.clementime.ui.screens.subject

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Error
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.marcoslorcar.clementime.R
import com.marcoslorcar.clementime.data.ExamWithSubject
import com.marcoslorcar.clementime.utils.fadingEdges
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

private const val PAST_DATE_ALPHA = 0.64f
private const val MONTH_DIVIDER_ALPHA = 0.65f

/** Keep the month grid stationary while inspecting an exam or choosing among exams. */
@Composable
internal fun ExamsCalendarContent(
    uiState: SubjectsUiState,
    onCalendarHintSeen: () -> Unit,
    today: LocalDate,
    showConvocatoria: Boolean,
    onExamClick: (ExamWithSubject) -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val locale = LocalLocale.current.platformLocale

    val timeline =
        remember(uiState.filteredExams, uiState.exams, today) {
            buildExamCalendarTimeline(
                exams = uiState.filteredExams,
                today = today,
                conflictScope = uiState.exams,
            )
        }
    val examDatesSignature =
        remember(uiState.filteredExams) {
            uiState.filteredExams.map { it.exam.date }.distinct().sorted().joinToString(",")
        }
    val scopeSignature =
        remember(uiState.selectedSemester, uiState.examConvocatoriaFilter, examDatesSignature) {
            "${uiState.selectedSemester}|${uiState.examConvocatoriaFilter.orEmpty()}|$examDatesSignature"
        }

    var anchoredScope by rememberSaveable { mutableStateOf<String?>(null) }
    var agendaDate by rememberSaveable(scopeSignature) { mutableStateOf<String?>(null) }
    LaunchedEffect(scopeSignature) {
        if (anchoredScope != scopeSignature) {
            val target = initialSelectedExamDate(uiState.filteredExams, today)
            val index = findMonthHeaderItemIndex(timeline, target?.let(YearMonth::from))
            if (index != null) listState.scrollToItem(index)
            anchoredScope = scopeSignature
        }
    }

    agendaDate?.let { iso ->
        val date = LocalDate.parse(iso)
        val day =
            timeline
                .filterIsInstance<ExamCalendarMonthItem.ActiveMonth>()
                .firstOrNull { it.month == YearMonth.from(date) }
                ?.weeks
                ?.flatten()
                ?.firstOrNull { it.date == date && it.exams.isNotEmpty() }
        if (day != null) {
            DayAgendaSheet(
                day = day,
                today = today,
                conflictCount = uiState.exams.count { it.exam.date == date },
                showConvocatoria = showConvocatoria,
                highContrastEnabled = uiState.highContrast,
                onDismiss = { agendaDate = null },
                onExamClick = {
                    agendaDate = null
                    onExamClick(it)
                },
            )
        }
    }

    Column(modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerLow)) {
        if (uiState.showExamCalendarHint) {
            Text(
                text = stringResource(R.string.exams_calendar_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }
        WeekdayHeaderRow(
            locale = locale,
            modifier =
                Modifier.fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    .padding(horizontal = 16.dp, vertical = 6.dp),
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth().fadingEdges(listState),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 92.dp),
        ) {
            timeline.forEachIndexed { monthIndex, monthItem ->
                calendarMonthItems(
                    monthItem = monthItem,
                    isFirst = monthIndex == 0,
                    locale = locale,
                    highContrast = uiState.highContrast,
                    onDayClick = { day ->
                        if (uiState.showExamCalendarHint) onCalendarHintSeen()
                        val exam = day.directExam
                        if (exam != null) onExamClick(exam) else agendaDate = day.date.toString()
                    },
                )
            }
        }
    }
}

private fun LazyListScope.calendarMonthItems(
    monthItem: ExamCalendarMonthItem,
    isFirst: Boolean,
    locale: Locale,
    highContrast: Boolean,
    onDayClick: (ExamCalendarDay) -> Unit,
) {
    when (monthItem) {
        is ExamCalendarMonthItem.EmptyGapMonth -> {
            item(key = "gap_${monthItem.month}") {
                EmptyGapMonthStrip(
                    month = monthItem.month,
                    locale = locale,
                    isFirst = isFirst,
                )
            }
        }
        is ExamCalendarMonthItem.ActiveMonth -> {
            item(key = "month_header_${monthItem.month}") {
                CalendarMonthHeader(
                    month = monthItem.month,
                    locale = locale,
                    isFirst = isFirst,
                )
            }
            monthItem.weeks.forEachIndexed { weekIndex, week ->
                item(key = "week_${monthItem.month}_$weekIndex") {
                    CalendarWeek(week, highContrast, onDayClick)
                }
            }
        }
    }
}

@Composable
private fun CalendarMonthHeader(
    month: YearMonth,
    locale: Locale,
    isFirst: Boolean,
) {
    val title = remember(month, locale) { formatCalendarMonthTitle(month, locale) }
    Column(modifier = Modifier.fillMaxWidth().padding(top = if (isFirst) 4.dp else 16.dp, bottom = 4.dp)) {
        if (!isFirst) {
            HorizontalDivider(
                modifier = Modifier.padding(bottom = 14.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = MONTH_DIVIDER_ALPHA),
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
}

@Composable
private fun EmptyGapMonthStrip(
    month: YearMonth,
    locale: Locale,
    isFirst: Boolean,
) {
    val title = remember(month, locale) { formatCalendarMonthTitle(month, locale) }
    Column(modifier = Modifier.fillMaxWidth().padding(top = if (isFirst) 4.dp else 14.dp, bottom = 2.dp)) {
        if (!isFirst) {
            HorizontalDivider(
                modifier = Modifier.padding(bottom = 12.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = MONTH_DIVIDER_ALPHA),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(R.string.exams_calendar_no_exams_month),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun CalendarWeek(
    week: List<ExamCalendarDay>,
    highContrast: Boolean,
    onDayClick: (ExamCalendarDay) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        week.forEach { day ->
            if (day.inCurrentMonth) {
                ExamCalendarDayCell(
                    day = day,
                    highContrast = highContrast,
                    onClick = { onDayClick(day) },
                    modifier = Modifier.weight(1f),
                )
            } else {
                Spacer(modifier = Modifier.weight(1f))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DayAgendaSheet(
    day: ExamCalendarDay,
    today: LocalDate,
    conflictCount: Int,
    showConvocatoria: Boolean,
    highContrastEnabled: Boolean,
    onDismiss: () -> Unit,
    onExamClick: (ExamWithSubject) -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState =
            rememberBottomSheetState(
                initialValue = SheetValue.Hidden,
                enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
            ),
    ) {
        Box(Modifier.verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
            ExamDateSection(
                group = ExamDateGroup(day.date, day.exams, day.conflict, day.sameTimeExamIds, conflictCount),
                today = today,
                muted = day.isPast,
                showConvocatoria = showConvocatoria,
                highContrastEnabled = highContrastEnabled,
                isFirst = true,
                onExamClick = onExamClick,
            )
        }
    }
}

@Composable
private fun WeekdayHeaderRow(
    locale: Locale,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        DayOfWeek.entries.forEach { dayOfWeek ->
            val label =
                remember(dayOfWeek, locale) {
                    dayOfWeek.getDisplayName(TextStyle.SHORT_STANDALONE, locale).trimEnd('.').replaceFirstChar {
                        it.titlecase(locale)
                    }
                }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun ExamCalendarDayCell(
    day: ExamCalendarDay,
    highContrast: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val hasExams = day.exams.isNotEmpty()
    val clash = day.conflict == ExamConflict.SAME_TIME
    val shape = RoundedCornerShape(12.dp)
    val cell =
        if (hasExams) {
            remember(day, highContrast, colors) {
                examCellColors(
                    first = Color(day.exams.first().subjectColor),
                    second = day.exams.getOrNull(1)?.let { Color(it.subjectColor) },
                    isPast = day.isPast,
                    highContrast = highContrast,
                    colors = colors,
                )
            }
        } else {
            null
        }
    val textColor =
        cell?.content
            ?: if (day.isPast && !highContrast) {
                colors.onSurface.copy(alpha = PAST_DATE_ALPHA)
            } else {
                colors.onSurface
            }
    val label = calendarDayDescription(day)
    val decoration =
        if (cell != null) {
            Modifier.examBackground(cell)
                .then(if (clash) Modifier.border(1.5.dp, colors.error, shape) else Modifier)
                .clickable(role = Role.Button, onClick = onClick)
        } else {
            Modifier
        }

    Box(
        modifier =
            modifier.heightIn(min = 50.dp).clip(shape).then(decoration).clearAndSetSemantics {
                contentDescription = label
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(vertical = 4.dp),
        ) {
            Text(
                text = day.date.dayOfMonth.toString(),
                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                fontWeight = if (hasExams || day.isToday) FontWeight.Bold else FontWeight.Normal,
                color = textColor,
            )
            if (day.isToday) {
                val underline = if (highContrast && hasExams) textColor else colors.primary
                Spacer(Modifier.width(14.dp).height(2.dp).background(underline, CircleShape))
            }
            if (hasExams) {
                val caption =
                    day.exams.singleOrNull()?.let { formatExamTime(it.exam.startTime) }
                        ?: stringResource(R.string.exams_calendar_count, day.exams.size)
                Text(
                    text = caption,
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.SemiBold,
                    color = textColor,
                    autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = 12.sp),
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        if (clash) {
            Icon(
                imageVector = Icons.Filled.Error,
                contentDescription = null,
                tint = if (highContrast) colors.onError else colors.error,
                modifier =
                    Modifier.align(Alignment.TopEnd)
                        .size(14.dp)
                        .then(if (highContrast) Modifier.background(colors.error, CircleShape) else Modifier),
            )
        }
    }
}

@Composable
private fun calendarDayDescription(day: ExamCalendarDay): String {
    val today = if (day.isToday) stringResource(R.string.exam_relative_today) else null
    val count =
        if (day.exams.isNotEmpty()) {
            pluralStringResource(R.plurals.exam_conflict_same_day, day.exams.size, day.exams.size)
        } else {
            null
        }
    val clash = if (day.conflict == ExamConflict.SAME_TIME) stringResource(R.string.exam_conflict_same_time) else null
    val exam = day.exams.singleOrNull()
    return listOfNotNull(
            today,
            examFullDate(day.date),
            count,
            exam?.subjectName,
            exam?.let { formatExamTime(it.exam.startTime) },
            clash,
        )
        .joinToString(", ")
}

private fun Modifier.examBackground(cell: ExamCellColors): Modifier {
    val second = cell.second ?: return background(cell.first)
    return background(Brush.linearGradient(0f to cell.first, 0.5f to cell.first, 0.5f to second, 1f to second))
}

private fun formatCalendarMonthTitle(month: YearMonth, locale: Locale): String =
    DateTimeFormatter.ofPattern("LLLL yyyy", locale).format(month).replaceFirstChar { it.titlecase(locale) }

/** Returns the LazyColumn item index of [targetMonth]'s header so initial focus lands cleanly on it. */
private fun findMonthHeaderItemIndex(
    timeline: List<ExamCalendarMonthItem>,
    targetMonth: YearMonth?,
): Int? {
    if (targetMonth == null) return null
    var itemIndex = 0
    for (entry in timeline) {
        if (entry.month == targetMonth) return itemIndex
        itemIndex +=
            when (entry) {
                is ExamCalendarMonthItem.EmptyGapMonth -> 1
                is ExamCalendarMonthItem.ActiveMonth -> 1 + entry.weeks.size
            }
    }
    return null
}

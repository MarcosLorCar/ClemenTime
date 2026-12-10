package com.marcoslorcar.clementime.ui.screens.subject

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.marcoslorcar.clementime.R
import com.marcoslorcar.clementime.data.ExamWithSubject
import com.marcoslorcar.clementime.utils.fadingEdges
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

private const val PAST_EXAM_INDICATOR_ALPHA = 0.5f
private const val UPCOMING_EXAM_CELL_FILL_ALPHA = 0.22f
private const val PAST_EXAM_CELL_FILL_ALPHA = 0.10f
private const val UPCOMING_EXAM_CELL_BORDER_ALPHA = 0.55f
private const val MAX_CALENDAR_INDICATORS = 3
private const val MONTH_DIVIDER_ALPHA = 0.65f

/**
 * Dynamic multi-month vertical exam calendar under a sticky weekday header.
 *
 * Automatically covers all months spanned by the active filter (collapsing empty intermediate
 * months into compact strips) and expands the tapped day's exam cards inline directly beneath its
 * week row using M3 Expressive spring motion.
 */
@Composable
internal fun ExamsCalendarContent(
    uiState: SubjectsUiState,
    today: LocalDate,
    showConvocatoria: Boolean,
    onExamClick: (ExamWithSubject) -> Unit,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()
    val locale = LocalConfiguration.current.locales[0]

    val timeline = remember(uiState.filteredExams, uiState.exams, today) {
        buildExamCalendarTimeline(
            exams = uiState.filteredExams,
            today = today,
            conflictScope = uiState.exams
        )
    }
    val conflictCountByDate = remember(uiState.exams) {
        uiState.exams.groupingBy { it.exam.date }.eachCount()
    }
    val examDatesSignature = remember(uiState.filteredExams) {
        uiState.filteredExams.map { it.exam.date }.distinct().sorted().joinToString(",")
    }
    val scopeSignature = remember(uiState.selectedSemester, uiState.examConvocatoriaFilter, examDatesSignature) {
        "${uiState.selectedSemester}|${uiState.examConvocatoriaFilter.orEmpty()}|$examDatesSignature"
    }

    var lastScopeSignature by rememberSaveable { mutableStateOf(scopeSignature) }
    var selectedDateIso by rememberSaveable {
        mutableStateOf(initialSelectedExamDate(uiState.filteredExams, today)?.toString())
    }
    var hasScrolledInitial by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(scopeSignature) {
        val targetDate = initialSelectedExamDate(uiState.filteredExams, today)
        if (scopeSignature != lastScopeSignature) {
            selectedDateIso = targetDate?.toString()
            lastScopeSignature = scopeSignature
            val anchorIndex = findMonthHeaderItemIndex(timeline, targetDate?.let(YearMonth::from))
            if (anchorIndex != null) {
                listState.scrollToItem(anchorIndex)
            }
        } else if (!hasScrolledInitial) {
            hasScrolledInitial = true
            val anchorMonth = selectedDateIso?.let { YearMonth.from(LocalDate.parse(it)) }
                ?: targetDate?.let(YearMonth::from)
            val anchorIndex = findMonthHeaderItemIndex(timeline, anchorMonth)
            if (anchorIndex != null && anchorIndex > 0) {
                listState.scrollToItem(anchorIndex)
            }
        }
    }

    val selectedDate = remember(selectedDateIso) { selectedDateIso?.let(LocalDate::parse) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        WeekdayHeaderRow(
            locale = locale,
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .padding(horizontal = 16.dp, vertical = 6.dp)
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .fadingEdges(listState),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 92.dp)
        ) {
            timeline.forEachIndexed { monthIndex, monthItem ->
                calendarMonthItems(
                    monthItem = monthItem,
                    isFirst = monthIndex == 0,
                    selectedDate = selectedDate,
                    today = today,
                    locale = locale,
                    showConvocatoria = showConvocatoria,
                    highContrastEnabled = uiState.highContrast,
                    conflictCountByDate = conflictCountByDate,
                    onDayClick = { day ->
                        selectedDateIso = when {
                            day.exams.isEmpty() -> null
                            day.date == selectedDate -> null
                            else -> day.date.toString()
                        }
                    },
                    onExamClick = onExamClick
                )
            }
        }
    }
}

private fun LazyListScope.calendarMonthItems(
    monthItem: ExamCalendarMonthItem,
    isFirst: Boolean,
    selectedDate: LocalDate?,
    today: LocalDate,
    locale: Locale,
    showConvocatoria: Boolean,
    highContrastEnabled: Boolean,
    conflictCountByDate: Map<LocalDate, Int>,
    onDayClick: (ExamCalendarDay) -> Unit,
    onExamClick: (ExamWithSubject) -> Unit
) {
    when (monthItem) {
        is ExamCalendarMonthItem.EmptyGapMonth -> {
            item(key = "gap_${monthItem.month}") {
                EmptyGapMonthStrip(
                    month = monthItem.month,
                    locale = locale,
                    isFirst = isFirst
                )
            }
        }
        is ExamCalendarMonthItem.ActiveMonth -> {
            item(key = "month_header_${monthItem.month}") {
                CalendarMonthHeader(
                    month = monthItem.month,
                    locale = locale,
                    isFirst = isFirst
                )
            }
            monthItem.weeks.forEachIndexed { weekIndex, week ->
                item(key = "week_${monthItem.month}_$weekIndex") {
                    CalendarWeekWithInlineDrawer(
                        week = week,
                        selectedDate = selectedDate,
                        today = today,
                        showConvocatoria = showConvocatoria,
                        highContrastEnabled = highContrastEnabled,
                        conflictCountByDate = conflictCountByDate,
                        onDayClick = onDayClick,
                        onExamClick = onExamClick
                    )
                }
            }
        }
    }
}

@Composable
private fun CalendarMonthHeader(
    month: YearMonth,
    locale: Locale,
    isFirst: Boolean
) {
    val title = remember(month, locale) { formatCalendarMonthTitle(month, locale) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = if (isFirst) 4.dp else 16.dp, bottom = 4.dp)
    ) {
        if (!isFirst) {
            HorizontalDivider(
                modifier = Modifier.padding(bottom = 14.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = MONTH_DIVIDER_ALPHA)
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
    }
}

@Composable
private fun EmptyGapMonthStrip(
    month: YearMonth,
    locale: Locale,
    isFirst: Boolean
) {
    val title = remember(month, locale) { formatCalendarMonthTitle(month, locale) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = if (isFirst) 4.dp else 14.dp, bottom = 2.dp)
    ) {
        if (!isFirst) {
            HorizontalDivider(
                modifier = Modifier.padding(bottom = 12.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = MONTH_DIVIDER_ALPHA)
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = stringResource(R.string.exams_calendar_no_exams_month),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun CalendarWeekWithInlineDrawer(
    week: List<ExamCalendarDay>,
    selectedDate: LocalDate?,
    today: LocalDate,
    showConvocatoria: Boolean,
    highContrastEnabled: Boolean,
    conflictCountByDate: Map<LocalDate, Int>,
    onDayClick: (ExamCalendarDay) -> Unit,
    onExamClick: (ExamWithSubject) -> Unit
) {
    val activeDay = week.firstOrNull { it.inCurrentMonth && it.date == selectedDate && it.exams.isNotEmpty() }
    var lastExpandedDay by remember { mutableStateOf<ExamCalendarDay?>(null) }
    if (activeDay != null) {
        lastExpandedDay = activeDay
    }
    val drawerDay = activeDay ?: lastExpandedDay

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            week.forEach { day ->
                if (day.inCurrentMonth) {
                    ExamCalendarDayCell(
                        day = day,
                        isSelected = day.date == selectedDate,
                        onClick = { onDayClick(day) },
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }

        AnimatedVisibility(
            visible = activeDay != null,
            enter = expandVertically(animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec()) +
                fadeIn(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec()),
            exit = shrinkVertically(animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec()) +
                fadeOut(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec())
        ) {
            if (drawerDay != null) {
                InlineDayAgendaDrawer(
                    day = drawerDay,
                    today = today,
                    conflictCount = conflictCountByDate[drawerDay.date] ?: drawerDay.exams.size,
                    showConvocatoria = showConvocatoria,
                    highContrastEnabled = highContrastEnabled,
                    onExamClick = onExamClick,
                    modifier = Modifier.padding(top = 6.dp, bottom = 10.dp)
                )
            }
        }
    }
}

@Composable
private fun InlineDayAgendaDrawer(
    day: ExamCalendarDay,
    today: LocalDate,
    conflictCount: Int,
    showConvocatoria: Boolean,
    highContrastEnabled: Boolean,
    onExamClick: (ExamWithSubject) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ExamDateHeader(
                date = day.date,
                today = today,
                muted = day.isPast,
                conflict = day.conflict,
                conflictCount = conflictCount,
                modifier = Modifier.padding(horizontal = 2.dp)
            )
            day.exams.forEach { item ->
                ExamCard(
                    item = item,
                    showConvocatoria = showConvocatoria,
                    sameTime = item.exam.id in day.sameTimeExamIds,
                    muted = day.isPast,
                    highContrastEnabled = highContrastEnabled,
                    onClick = { onExamClick(item) }
                )
            }
        }
    }
}

@Composable
private fun WeekdayHeaderRow(
    locale: Locale,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        DayOfWeek.entries.forEach { dayOfWeek ->
            val label = remember(dayOfWeek, locale) {
                dayOfWeek.getDisplayName(TextStyle.SHORT_STANDALONE, locale)
                    .trimEnd('.')
                    .replaceFirstChar { it.titlecase(locale) }
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun ExamCalendarDayCell(
    day: ExamCalendarDay,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val hasExams = day.exams.isNotEmpty()
    val hasSameTimeConflict = !day.isPast && day.conflict == ExamConflict.SAME_TIME
    val accentColor = day.exams.firstOrNull()?.let { Color(it.subjectColor) }
    val containerColor = when {
        isSelected -> MaterialTheme.colorScheme.primaryContainer
        accentColor != null -> accentColor.copy(
            alpha = if (day.isPast) PAST_EXAM_CELL_FILL_ALPHA else UPCOMING_EXAM_CELL_FILL_ALPHA
        )
        else -> Color.Transparent
    }
    val border = when {
        hasSameTimeConflict -> BorderStroke(1.5.dp, MaterialTheme.colorScheme.error)
        isSelected -> BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
        day.isToday -> BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
        accentColor != null && !day.isPast -> BorderStroke(1.dp, accentColor.copy(alpha = UPCOMING_EXAM_CELL_BORDER_ALPHA))
        else -> null
    }
    val textColor = when {
        isSelected -> MaterialTheme.colorScheme.onPrimaryContainer
        day.isToday -> MaterialTheme.colorScheme.primary
        day.isPast -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> MaterialTheme.colorScheme.onSurface
    }
    val fontWeight = when {
        isSelected || day.isToday || (hasExams && !day.isPast) -> FontWeight.Bold
        hasExams -> FontWeight.Medium
        else -> FontWeight.Normal
    }

    Surface(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = containerColor,
        border = border
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = day.date.dayOfMonth.toString(),
                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                fontWeight = fontWeight,
                color = textColor,
                maxLines = 1
            )
            Spacer(modifier = Modifier.height(4.dp))
            val shownExams = day.exams.take(MAX_CALENDAR_INDICATORS)
            val pillWidth = when (shownExams.size) {
                1 -> 18.dp
                2 -> 10.dp
                else -> 7.dp
            }
            Row(
                modifier = Modifier.height(5.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                shownExams.forEach { exam ->
                    Box(
                        modifier = Modifier
                            .width(pillWidth)
                            .height(4.dp)
                            .clip(CircleShape)
                            .background(
                                Color(exam.subjectColor).copy(
                                    alpha = if (day.isPast) PAST_EXAM_INDICATOR_ALPHA else 1f
                                )
                            )
                    )
                }
            }
        }
    }
}

private fun formatCalendarMonthTitle(month: YearMonth, locale: Locale): String =
    DateTimeFormatter.ofPattern("LLLL yyyy", locale)
        .format(month)
        .replaceFirstChar { it.titlecase(locale) }

/** Returns the LazyColumn item index of [targetMonth]'s header so initial focus lands cleanly on it. */
private fun findMonthHeaderItemIndex(
    timeline: List<ExamCalendarMonthItem>,
    targetMonth: YearMonth?
): Int? {
    if (targetMonth == null) return null
    var itemIndex = 0
    for (entry in timeline) {
        if (entry.month == targetMonth) return itemIndex
        itemIndex += when (entry) {
            is ExamCalendarMonthItem.EmptyGapMonth -> 1
            is ExamCalendarMonthItem.ActiveMonth -> 1 + entry.weeks.size
        }
    }
    return null
}

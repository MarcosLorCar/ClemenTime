package com.marcoslorcar.clementime.ui.screens.subject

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.draw.alpha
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
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs

private const val OUT_OF_MONTH_ALPHA = 0.35f
private const val PAST_DOT_ALPHA = 0.55f
private const val MAX_CALENDAR_DOTS = 3

/** Month calendar grid paired with the selected day's exam agenda. */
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

    val examDatesSignature = remember(uiState.filteredExams) {
        uiState.filteredExams.map { it.exam.date }.distinct().sorted().joinToString(",")
    }
    val scopeSignature = remember(uiState.selectedSemester, uiState.examConvocatoriaFilter, examDatesSignature) {
        "${uiState.selectedSemester}|${uiState.examConvocatoriaFilter.orEmpty()}|$examDatesSignature"
    }

    var lastScopeSignature by rememberSaveable { mutableStateOf(scopeSignature) }
    var displayedMonthIso by rememberSaveable {
        mutableStateOf(initialExamCalendarMonth(uiState.filteredExams, today).toString())
    }
    var selectedDateIso by rememberSaveable {
        val initialMonth = YearMonth.parse(displayedMonthIso)
        mutableStateOf(initialSelectedDateInMonth(initialMonth, uiState.filteredExams, today)?.toString())
    }

    LaunchedEffect(scopeSignature) {
        if (scopeSignature != lastScopeSignature) {
            val targetMonth = initialExamCalendarMonth(uiState.filteredExams, today)
            displayedMonthIso = targetMonth.toString()
            selectedDateIso = initialSelectedDateInMonth(targetMonth, uiState.filteredExams, today)?.toString()
            lastScopeSignature = scopeSignature
        }
    }

    val displayedMonth = remember(displayedMonthIso) { YearMonth.parse(displayedMonthIso) }
    val selectedDate = remember(selectedDateIso) { selectedDateIso?.let(LocalDate::parse) }

    val weeks = remember(displayedMonth, uiState.filteredExams, uiState.exams, today) {
        buildCalendarMonthWeeks(
            month = displayedMonth,
            exams = uiState.filteredExams,
            today = today,
            conflictScope = uiState.exams
        )
    }
    val monthsWithExams = remember(uiState.filteredExams) {
        examMonthsWithExams(uiState.filteredExams)
    }
    val monthHasExams = remember(displayedMonth, monthsWithExams) {
        displayedMonth in monthsWithExams
    }
    val nearestMonth = remember(displayedMonth, monthsWithExams, monthHasExams) {
        if (monthHasExams) null else nearestExamMonth(displayedMonth, monthsWithExams)
    }
    val selectedDay = remember(weeks, selectedDate) {
        selectedDate?.let { target ->
            weeks.asSequence().flatten().firstOrNull { it.date == target }
        }
    }
    val selectedDayConflictCount = remember(selectedDay, uiState.exams) {
        selectedDay?.let { day -> uiState.exams.count { it.exam.date == day.date } } ?: 0
    }

    val navigateToMonth: (YearMonth) -> Unit = { targetMonth ->
        displayedMonthIso = targetMonth.toString()
        selectedDateIso = initialSelectedDateInMonth(targetMonth, uiState.filteredExams, today)?.toString()
    }

    LazyColumn(
        state = listState,
        modifier = modifier
            .fillMaxSize()
            .fadingEdges(listState),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 92.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item(key = "calendar_card") {
            ExamMonthCalendarCard(
                month = displayedMonth,
                weeks = weeks,
                selectedDate = selectedDate,
                locale = locale,
                onPreviousMonth = { navigateToMonth(displayedMonth.minusMonths(1)) },
                onNextMonth = { navigateToMonth(displayedMonth.plusMonths(1)) },
                onDayClick = { day ->
                    if (!day.inCurrentMonth) {
                        displayedMonthIso = YearMonth.from(day.date).toString()
                    }
                    selectedDateIso = day.date.toString()
                },
                modifier = Modifier.padding(bottom = 8.dp)
            )
        }

        when {
            !monthHasExams -> {
                item(key = "calendar_empty_month") {
                    EmptyCalendarMonthNotice(
                        nearestMonth = nearestMonth,
                        locale = locale,
                        onJumpToMonth = navigateToMonth
                    )
                }
            }
            selectedDay != null && selectedDay.exams.isNotEmpty() -> {
                item(key = "agenda_header_${selectedDay.date}") {
                    ExamDateHeader(
                        date = selectedDay.date,
                        today = today,
                        muted = selectedDay.isPast,
                        conflict = selectedDay.conflict,
                        conflictCount = selectedDayConflictCount,
                        modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 2.dp)
                    )
                }
                items(
                    items = selectedDay.exams,
                    key = { "calendar_exam_${it.exam.id}" }
                ) { item ->
                    ExamCard(
                        item = item,
                        showConvocatoria = showConvocatoria,
                        sameTime = item.exam.id in selectedDay.sameTimeExamIds,
                        muted = selectedDay.isPast,
                        highContrastEnabled = uiState.highContrast,
                        onClick = { onExamClick(item) }
                    )
                }
            }
            else -> {
                item(key = "agenda_empty_day_${selectedDay?.date}") {
                    EmptyCalendarDayNotice(
                        selectedDay = selectedDay,
                        today = today
                    )
                }
            }
        }
    }
}

@Composable
private fun ExamMonthCalendarCard(
    month: YearMonth,
    weeks: List<List<ExamCalendarDay>>,
    selectedDate: LocalDate?,
    locale: Locale,
    onPreviousMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onDayClick: (ExamCalendarDay) -> Unit,
    modifier: Modifier = Modifier
) {
    val monthTitle = remember(month, locale) { formatCalendarMonthTitle(month, locale) }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onPreviousMonth) {
                    Icon(
                        imageVector = Icons.Default.ChevronLeft,
                        contentDescription = stringResource(R.string.exams_calendar_prev_month)
                    )
                }
                Text(
                    text = monthTitle,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onNextMonth) {
                    Icon(
                        imageVector = Icons.Default.ChevronRight,
                        contentDescription = stringResource(R.string.exams_calendar_next_month)
                    )
                }
            }

            WeekdayHeaderRow(locale = locale)

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                weeks.forEach { week ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        week.forEach { day ->
                            ExamCalendarDayCell(
                                day = day,
                                isSelected = day.date == selectedDate,
                                onClick = { onDayClick(day) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WeekdayHeaderRow(locale: Locale) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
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
    val hasSameTimeConflict = !day.isPast && day.conflict == ExamConflict.SAME_TIME
    val containerColor = if (isSelected) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        Color.Transparent
    }
    val border = when {
        hasSameTimeConflict -> BorderStroke(1.5.dp, MaterialTheme.colorScheme.error)
        day.isToday && !isSelected -> BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
        else -> null
    }
    val textColor = when {
        isSelected -> MaterialTheme.colorScheme.onPrimaryContainer
        day.isToday -> MaterialTheme.colorScheme.primary
        day.isPast -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> MaterialTheme.colorScheme.onSurface
    }
    val fontWeight = when {
        isSelected || day.isToday -> FontWeight.Bold
        day.exams.isNotEmpty() && !day.isPast -> FontWeight.SemiBold
        else -> FontWeight.Normal
    }

    Surface(
        modifier = modifier
            .height(46.dp)
            .alpha(if (day.inCurrentMonth) 1f else OUT_OF_MONTH_ALPHA)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = containerColor,
        border = border
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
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
            Spacer(modifier = Modifier.height(3.dp))
            Row(
                modifier = Modifier.height(6.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                day.exams.take(MAX_CALENDAR_DOTS).forEach { exam ->
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(
                                Color(exam.subjectColor).copy(
                                    alpha = if (day.isPast) PAST_DOT_ALPHA else 1f
                                )
                            )
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyCalendarMonthNotice(
    nearestMonth: YearMonth?,
    locale: Locale,
    onJumpToMonth: (YearMonth) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = stringResource(R.string.exams_calendar_no_exams_month),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        if (nearestMonth != null) {
            val monthLabel = remember(nearestMonth, locale) {
                formatCalendarMonthTitle(nearestMonth, locale)
            }
            FilledTonalButton(onClick = { onJumpToMonth(nearestMonth) }) {
                Text(text = stringResource(R.string.exams_calendar_jump_to_exams, monthLabel))
            }
        }
    }
}

@Composable
private fun EmptyCalendarDayNotice(
    selectedDay: ExamCalendarDay?,
    today: LocalDate
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (selectedDay != null) {
            ExamDateHeader(
                date = selectedDay.date,
                today = today,
                muted = selectedDay.isPast,
                conflict = ExamConflict.NONE,
                conflictCount = 0,
                showImminentIndicator = false
            )
        }
        Text(
            text = stringResource(R.string.exams_calendar_no_exams_day),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

private fun formatCalendarMonthTitle(month: YearMonth, locale: Locale): String =
    DateTimeFormatter.ofPattern("LLLL yyyy", locale)
        .format(month)
        .replaceFirstChar { it.titlecase(locale) }

private fun nearestExamMonth(current: YearMonth, examMonths: List<YearMonth>): YearMonth? =
    examMonths.minWithOrNull(
        compareBy<YearMonth> { abs(ChronoUnit.MONTHS.between(current, it)) }
            .thenBy { if (it.isAfter(current)) 0 else 1 }
            .thenBy { it }
    )

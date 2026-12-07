package com.marcoslorcar.clementime.ui.screens.subject

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Quiz
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.marcoslorcar.clementime.R
import com.marcoslorcar.clementime.data.ExamWithSubject
import com.marcoslorcar.clementime.utils.fadingEdges
import java.time.LocalDate

private const val MUTED_ALPHA = 0.6f

/** Body of the Subjects screen in Exams mode: filter chips, date-grouped exams, empty states. */
@Composable
internal fun ExamsContent(
    uiState: SubjectsUiState,
    onSelectConvocatoria: (String?) -> Unit,
    onExamClick: (ExamWithSubject) -> Unit,
    onAddExam: () -> Unit,
    onNavigateToImport: () -> Unit,
    onAddSubject: () -> Unit,
    modifier: Modifier = Modifier
) {
    when {
        uiState.activeSubjectsInSelectedSemester.isEmpty() -> ExamsNoSubjectsState(
            isFacultyLinked = uiState.isFacultyLinked,
            onImport = onNavigateToImport,
            onAddSubject = onAddSubject,
            modifier = modifier
        )
        uiState.exams.isEmpty() -> ExamsNoExamsState(
            hasExamFeed = uiState.hasExamFeed,
            onAddExam = onAddExam,
            modifier = modifier
        )
        else -> ExamsList(
            uiState = uiState,
            onSelectConvocatoria = onSelectConvocatoria,
            onExamClick = onExamClick,
            modifier = modifier
        )
    }
}

@Composable
private fun ExamsList(
    uiState: SubjectsUiState,
    onSelectConvocatoria: (String?) -> Unit,
    onExamClick: (ExamWithSubject) -> Unit,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()
    var isPastExpanded by rememberSaveable { mutableStateOf(false) }
    val today = remember(uiState.exams) { LocalDate.now() }
    val sections = remember(uiState.filteredExams, uiState.exams, today) {
        buildExamSections(uiState.filteredExams, today, conflictScope = uiState.exams)
    }
    val showConvocatoria = uiState.examConvocatoriaFilter == null

    Column(modifier = modifier.fillMaxSize()) {
        if (uiState.examConvocatorias.size > 1) {
            ConvocatoriaFilterRow(
                convocatorias = uiState.examConvocatorias,
                selected = uiState.examConvocatoriaFilter,
                onSelect = onSelectConvocatoria
            )
        }
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fadingEdges(listState),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 88.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (sections.upcoming.isEmpty()) {
                item(key = "no_upcoming") {
                    Text(
                        text = stringResource(R.string.exams_no_upcoming),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 16.dp, horizontal = 4.dp)
                    )
                }
            }
            examGroupItems(sections.upcoming, today, muted = false, showConvocatoria, onExamClick)
            if (sections.past.isNotEmpty()) {
                item(key = "past_toggle") {
                    PastExamsToggle(
                        count = sections.pastCount,
                        expanded = isPastExpanded,
                        onToggle = { isPastExpanded = !isPastExpanded }
                    )
                }
                if (isPastExpanded) {
                    examGroupItems(sections.past, today, muted = true, showConvocatoria, onExamClick)
                }
            }
        }
    }
}

private fun LazyListScope.examGroupItems(
    groups: List<ExamDateGroup>,
    today: LocalDate,
    muted: Boolean,
    showConvocatoria: Boolean,
    onExamClick: (ExamWithSubject) -> Unit
) {
    val keyPrefix = if (muted) "past" else "upcoming"
    groups.forEach { group ->
        item(key = "${keyPrefix}_header_${group.date}") {
            ExamDateHeader(group = group, today = today, muted = muted)
        }
        items(group.exams, key = { "${keyPrefix}_exam_${it.exam.id}" }) { item ->
            ExamRow(
                item = item,
                showConvocatoria = showConvocatoria,
                muted = muted,
                sameTime = item.exam.id in group.sameTimeExamIds,
                onClick = { onExamClick(item) }
            )
        }
    }
}

@Composable
private fun ConvocatoriaFilterRow(
    convocatorias: List<String>,
    selected: String?,
    onSelect: (String?) -> Unit
) {
    val rowState = rememberLazyListState()
    LazyRow(
        state = rowState,
        modifier = Modifier
            .fillMaxWidth()
            .fadingEdges(rowState, horizontal = true),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item(key = "filter_all") {
            FilterChip(
                selected = selected == null,
                onClick = { onSelect(null) },
                label = { Text(stringResource(R.string.exams_filter_all)) }
            )
        }
        items(convocatorias, key = { "filter_$it" }) { convocatoria ->
            FilterChip(
                selected = selected == convocatoria,
                onClick = { onSelect(if (selected == convocatoria) null else convocatoria) },
                label = { Text(convocatoria) }
            )
        }
    }
}

@Composable
private fun ExamDateHeader(group: ExamDateGroup, today: LocalDate, muted: Boolean) {
    Column(modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 12.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = examShortDate(group.date),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (muted) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = examRelativeLabel(examDayOffset(group.date, today)),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        ExamConflictCue(group)
    }
}

@Composable
private fun ExamConflictCue(group: ExamDateGroup) {
    if (group.conflict == ExamConflict.NONE) return
    val text = if (group.conflict == ExamConflict.SAME_TIME) {
        stringResource(R.string.exam_conflict_same_time)
    } else {
        pluralStringResource(R.plurals.exam_conflict_same_day, group.exams.size, group.exams.size)
    }
    Row(
        modifier = Modifier.padding(top = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(
            imageVector = Icons.Outlined.ErrorOutline,
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = MaterialTheme.colorScheme.error
        )
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.error
        )
    }
}

@Composable
private fun ExamRow(
    item: ExamWithSubject,
    showConvocatoria: Boolean,
    muted: Boolean,
    sameTime: Boolean,
    onClick: () -> Unit
) {
    val exam = item.exam
    val roomPreview = remember(exam.rooms) { formatExamRoomPreview(exam.rooms) }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (muted) MUTED_ALPHA else 1f)
    ) {
        Row(modifier = Modifier.height(IntrinsicSize.Min)) {
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .fillMaxHeight()
                    .background(Color(item.subjectColor))
            )
            Row(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.subjectName,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (roomPreview.isNotEmpty()) {
                        Text(
                            text = roomPreview,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = formatExamTime(exam.startTime),
                        style = MaterialTheme.typography.titleMedium,
                        color = if (sameTime) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                    )
                    if (showConvocatoria) {
                        Text(
                            text = exam.convocatoria,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PastExamsToggle(count: Int, expanded: Boolean, onToggle: () -> Unit) {
    val rotation by animateFloatAsState(if (expanded) 180f else 0f, label = "pastExamsChevron")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(horizontal = 4.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(R.string.exams_past_section, count),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        Icon(
            imageVector = Icons.Default.ExpandMore,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.rotate(rotation)
        )
    }
}

@Composable
private fun ExamsNoSubjectsState(
    isFacultyLinked: Boolean,
    onImport: () -> Unit,
    onAddSubject: () -> Unit,
    modifier: Modifier = Modifier
) {
    ExamsEmptyState(
        title = stringResource(R.string.exams_empty_no_subjects_title),
        subtitle = stringResource(
            if (isFacultyLinked) R.string.exams_empty_no_subjects_linked else R.string.exams_empty_no_subjects_unlinked
        ),
        modifier = modifier
    ) {
        Button(onClick = onImport) {
            Icon(imageVector = Icons.Default.CloudUpload, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text(stringResource(R.string.import_schedule_title))
        }
        Spacer(modifier = Modifier.height(8.dp))
        TextButton(onClick = onAddSubject) {
            Icon(imageVector = Icons.Default.Add, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text(stringResource(R.string.add_subject_manually_button))
        }
    }
}

@Composable
private fun ExamsNoExamsState(hasExamFeed: Boolean, onAddExam: () -> Unit, modifier: Modifier = Modifier) {
    ExamsEmptyState(
        title = stringResource(R.string.exams_empty_title),
        subtitle = stringResource(
            if (hasExamFeed) R.string.exams_empty_feed_subtitle else R.string.exams_empty_manual_subtitle
        ),
        modifier = modifier
    ) {
        FilledTonalButton(onClick = onAddExam) {
            Icon(imageVector = Icons.Default.Add, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text(stringResource(R.string.exams_add_title))
        }
    }
}

@Composable
private fun ExamsEmptyState(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    actions: @Composable ColumnScope.() -> Unit
) {
    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(32.dp)) {
            Icon(
                imageVector = Icons.Outlined.Quiz,
                contentDescription = null,
                modifier = Modifier.size(64.dp),
                tint = MaterialTheme.colorScheme.primary.copy(alpha = MUTED_ALPHA)
            )
            Spacer(modifier = Modifier.height(16.dp))
            Text(text = title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(24.dp))
            actions()
        }
    }
}

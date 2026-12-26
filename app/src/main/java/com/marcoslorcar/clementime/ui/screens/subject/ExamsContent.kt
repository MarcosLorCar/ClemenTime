package com.marcoslorcar.clementime.ui.screens.subject

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Assignment
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.marcoslorcar.clementime.R
import com.marcoslorcar.clementime.data.ExamWithSubject
import com.marcoslorcar.clementime.data.SUBJECT_CARD_ALPHA
import com.marcoslorcar.clementime.data.SUBJECT_HIGH_CONTRAST_ALPHA
import com.marcoslorcar.clementime.ui.theme.contrastingTextColor
import com.marcoslorcar.clementime.utils.fadingEdges
import java.time.LocalDate

private const val VIEW_MODE_SWITCH_MS = 160
private const val PAST_SUBJECT_CARD_ALPHA = 0.14f
private const val PAST_HIGH_CONTRAST_ALPHA = 0.28f
private const val IMMINENT_DAYS_THRESHOLD = 3L
private const val HIGH_CONTRAST_SECONDARY_ALPHA = 0.75f

/** Body of the Subjects screen in Exams mode: view switcher, filter chips, calendar/list views, empty states. */
@Composable
internal fun ExamsContent(
    uiState: SubjectsUiState,
    onSelectViewMode: (ExamViewMode) -> Unit,
    onSelectConvocatoria: (String?) -> Unit,
    onCalendarHintSeen: () -> Unit,
    onExamClick: (ExamWithSubject) -> Unit,
    onAddExam: () -> Unit,
    onNavigateToImport: () -> Unit,
    onAddSubject: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when {
        uiState.activeSubjectsInSelectedSemester.isEmpty() ->
            ExamsNoSubjectsState(
                isFacultyLinked = uiState.isFacultyLinked,
                onImport = onNavigateToImport,
                onAddSubject = onAddSubject,
                modifier = modifier,
            )
        uiState.exams.isEmpty() ->
            ExamsNoExamsState(
                hasExamFeed = uiState.hasExamFeed,
                onAddExam = onAddExam,
                modifier = modifier,
            )
        else ->
            ExamsOverview(
                uiState = uiState,
                onSelectViewMode = onSelectViewMode,
                onSelectConvocatoria = onSelectConvocatoria,
                onCalendarHintSeen = onCalendarHintSeen,
                onExamClick = onExamClick,
                modifier = modifier,
            )
    }
}

@Composable
private fun ExamsOverview(
    uiState: SubjectsUiState,
    onSelectViewMode: (ExamViewMode) -> Unit,
    onSelectConvocatoria: (String?) -> Unit,
    onCalendarHintSeen: () -> Unit,
    onExamClick: (ExamWithSubject) -> Unit,
    modifier: Modifier = Modifier,
) {
    val today = remember(uiState.exams) { LocalDate.now() }
    val showConvocatoria = uiState.examConvocatoriaFilter == null || uiState.examConvocatorias.size <= 1

    Column(modifier = modifier.fillMaxSize()) {
        ExamsControlsRow(
            convocatorias = uiState.examConvocatorias,
            selectedConvocatoria = uiState.examConvocatoriaFilter,
            onSelectConvocatoria = onSelectConvocatoria,
            selectedViewMode = uiState.examViewMode,
            onSelectViewMode = onSelectViewMode,
        )
        Crossfade(
            targetState = uiState.examViewMode,
            animationSpec = tween(VIEW_MODE_SWITCH_MS),
            label = "examsViewMode",
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) { viewMode ->
            when (viewMode) {
                ExamViewMode.CALENDAR ->
                    ExamsCalendarContent(
                        onCalendarHintSeen = onCalendarHintSeen,
                        uiState = uiState,
                        today = today,
                        showConvocatoria = showConvocatoria,
                        onExamClick = onExamClick,
                        modifier = Modifier.fillMaxSize(),
                    )
                ExamViewMode.LIST ->
                    ExamsListContent(
                        uiState = uiState,
                        today = today,
                        showConvocatoria = showConvocatoria,
                        onExamClick = onExamClick,
                        modifier = Modifier.fillMaxSize(),
                    )
            }
        }
    }
}

@Composable
private fun ExamsControlsRow(
    convocatorias: List<String>,
    selectedConvocatoria: String?,
    onSelectConvocatoria: (String?) -> Unit,
    selectedViewMode: ExamViewMode,
    onSelectViewMode: (ExamViewMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        if (convocatorias.size > 1) {
            ConvocatoriaDropdownButton(
                convocatorias = convocatorias,
                selected = selectedConvocatoria,
                onSelect = onSelectConvocatoria,
            )
        } else {
            Spacer(modifier = Modifier.width(1.dp))
        }
        ExamViewModeConnectedGroup(
            selectedMode = selectedViewMode,
            onSelect = onSelectViewMode,
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ConvocatoriaDropdownButton(
    convocatorias: List<String>,
    selected: String?,
    onSelect: (String?) -> Unit,
) {
    val allLabel = stringResource(R.string.exams_filter_all)
    val options =
        remember(convocatorias, allLabel) {
            buildList<Pair<String?, String>> {
                add(null to allLabel)
                convocatorias.forEach { add(it to it) }
            }
        }
    var expanded by remember { mutableStateOf(false) }
    val chevronRotation by
        animateFloatAsState(
            targetValue = if (expanded) 180f else 0f,
            animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
            label = "convocatoriaDropdownChevron",
        )

    Box {
        FilledTonalButton(
            onClick = { expanded = true },
            shapes = ButtonDefaults.shapes(),
            contentPadding = PaddingValues(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        ) {
            Text(
                text = selected ?: allLabel,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.width(6.dp))
            Icon(
                imageVector = Icons.Default.ExpandMore,
                contentDescription = null,
                modifier = Modifier.size(18.dp).rotate(chevronRotation),
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            options.forEach { (value, label) ->
                val isSelected = selected == value
                DropdownMenuItem(
                    text = {
                        Text(
                            text = label,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    },
                    trailingIcon =
                        if (isSelected) {
                            {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            }
                        } else {
                            null
                        },
                    onClick = {
                        expanded = false
                        onSelect(value)
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ExamViewModeConnectedGroup(
    selectedMode: ExamViewMode,
    onSelect: (ExamViewMode) -> Unit,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ToggleButton(
            checked = selectedMode == ExamViewMode.CALENDAR,
            onCheckedChange = { if (it) onSelect(ExamViewMode.CALENDAR) },
            shapes = ButtonGroupDefaults.connectedLeadingButtonShapes(),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            modifier = Modifier.semantics { role = Role.RadioButton },
        ) {
            Icon(
                imageVector = Icons.Outlined.CalendarMonth,
                contentDescription = stringResource(R.string.exams_view_calendar),
                modifier = Modifier.size(20.dp),
            )
        }
        ToggleButton(
            checked = selectedMode == ExamViewMode.LIST,
            onCheckedChange = { if (it) onSelect(ExamViewMode.LIST) },
            shapes = ButtonGroupDefaults.connectedTrailingButtonShapes(),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            modifier = Modifier.semantics { role = Role.RadioButton },
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.ViewList,
                contentDescription = stringResource(R.string.exams_view_list),
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun ExamsListContent(
    uiState: SubjectsUiState,
    today: LocalDate,
    showConvocatoria: Boolean,
    onExamClick: (ExamWithSubject) -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    var isPastExpanded by rememberSaveable { mutableStateOf(false) }
    val sections =
        remember(uiState.filteredExams, uiState.exams, today) {
            buildExamSections(uiState.filteredExams, today, conflictScope = uiState.exams)
        }

    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize().fadingEdges(listState),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 92.dp),
    ) {
        if (sections.upcoming.isEmpty()) {
            item(key = "no_upcoming") {
                Text(
                    text = stringResource(R.string.exams_no_upcoming),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 20.dp, horizontal = 4.dp),
                )
            }
        }
        examGroupItems(
            groups = sections.upcoming,
            today = today,
            muted = false,
            showConvocatoria = showConvocatoria,
            highContrastEnabled = uiState.highContrast,
            onExamClick = onExamClick,
        )
        if (sections.past.isNotEmpty()) {
            item(key = "past_toggle") {
                PastExamsToggle(
                    count = sections.pastCount,
                    expanded = isPastExpanded,
                    onToggle = { isPastExpanded = !isPastExpanded },
                    modifier = Modifier.padding(top = if (sections.upcoming.isEmpty()) 4.dp else 16.dp),
                )
            }
            if (isPastExpanded) {
                examGroupItems(
                    groups = sections.past,
                    today = today,
                    muted = true,
                    showConvocatoria = showConvocatoria,
                    highContrastEnabled = uiState.highContrast,
                    onExamClick = onExamClick,
                )
            }
        }
    }
}

private fun LazyListScope.examGroupItems(
    groups: List<ExamDateGroup>,
    today: LocalDate,
    muted: Boolean,
    showConvocatoria: Boolean,
    highContrastEnabled: Boolean,
    onExamClick: (ExamWithSubject) -> Unit,
) {
    val keyPrefix = if (muted) "past" else "upcoming"
    groups.forEachIndexed { index, group ->
        item(key = "${keyPrefix}_group_${group.date}") {
            ExamDateSection(
                group = group,
                today = today,
                muted = muted,
                showConvocatoria = showConvocatoria,
                highContrastEnabled = highContrastEnabled,
                isFirst = index == 0,
                onExamClick = onExamClick,
            )
        }
    }
}

@Composable
internal fun ExamDateSection(
    group: ExamDateGroup,
    today: LocalDate,
    muted: Boolean,
    showConvocatoria: Boolean,
    highContrastEnabled: Boolean,
    isFirst: Boolean,
    onExamClick: (ExamWithSubject) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(top = if (isFirst) 8.dp else 20.dp)) {
        ExamDateHeader(
            date = group.date,
            today = today,
            muted = muted,
            conflict = group.conflict,
            conflictCount = group.conflictCount,
            modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 8.dp),
        )

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            group.exams.forEach { item ->
                ExamCard(
                    item = item,
                    showConvocatoria = showConvocatoria,
                    sameTime = item.exam.id in group.sameTimeExamIds,
                    muted = muted,
                    highContrastEnabled = highContrastEnabled,
                    onClick = { onExamClick(item) },
                )
            }
        }
    }
}

@Composable
private fun ExamDateHeader(
    date: LocalDate,
    today: LocalDate,
    muted: Boolean,
    conflict: ExamConflict,
    conflictCount: Int,
    modifier: Modifier = Modifier,
    showImminentIndicator: Boolean = true,
) {
    val dayOffset = examDayOffset(date, today)
    val isImminent = showImminentIndicator && !muted && dayOffset in 0L..IMMINENT_DAYS_THRESHOLD

    Column(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isImminent) {
                Box(
                    modifier =
                        Modifier.padding(end = 8.dp)
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary)
                )
            }
            Text(
                text = examShortDate(date),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (muted) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = examRelativeLabel(dayOffset),
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                fontWeight = if (isImminent) FontWeight.SemiBold else FontWeight.Medium,
                color =
                    if (isImminent) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
            )
        }
        ExamConflictCue(conflict = conflict, conflictCount = conflictCount)
    }
}

@Composable
internal fun ExamConflictCue(conflict: ExamConflict, conflictCount: Int) {
    if (conflict == ExamConflict.NONE) return
    val text =
        if (conflict == ExamConflict.SAME_TIME) {
            stringResource(R.string.exam_conflict_same_time)
        } else {
            pluralStringResource(R.plurals.exam_conflict_same_day, conflictCount, conflictCount)
        }
    Row(
        modifier = Modifier.padding(top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(
            imageVector = Icons.Outlined.ErrorOutline,
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = MaterialTheme.colorScheme.error,
        )
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
private fun ExamCard(
    item: ExamWithSubject,
    showConvocatoria: Boolean,
    sameTime: Boolean,
    muted: Boolean,
    highContrastEnabled: Boolean,
    onClick: () -> Unit,
) {
    val exam = item.exam
    val roomPreview = remember(exam.rooms) { formatExamRoomPreview(exam.rooms) }
    val subjectColor = Color(item.subjectColor)
    val cardBgColor =
        when {
            highContrastEnabled && muted -> subjectColor.copy(alpha = PAST_HIGH_CONTRAST_ALPHA)
            highContrastEnabled -> subjectColor.copy(alpha = SUBJECT_HIGH_CONTRAST_ALPHA)
            muted -> subjectColor.copy(alpha = PAST_SUBJECT_CARD_ALPHA)
            else -> subjectColor.copy(alpha = SUBJECT_CARD_ALPHA)
        }
    val contentColor =
        when {
            highContrastEnabled && !muted -> subjectColor.contrastingTextColor()
            muted && !highContrastEnabled -> MaterialTheme.colorScheme.onSurfaceVariant
            else -> MaterialTheme.colorScheme.onSurface
        }
    val secondaryContentColor =
        if (highContrastEnabled && !muted) {
            contentColor.copy(alpha = HIGH_CONTRAST_SECONDARY_ALPHA)
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        }
    val timeColor =
        if (!muted && sameTime && !highContrastEnabled) {
            MaterialTheme.colorScheme.error
        } else {
            contentColor
        }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = if (!muted && sameTime) BorderStroke(1.5.dp, MaterialTheme.colorScheme.error) else null,
        shape = RoundedCornerShape(12.dp),
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
            color = cardBgColor,
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = item.subjectName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = if (highContrastEnabled) FontWeight.Bold else FontWeight.SemiBold,
                        color = contentColor,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (!muted && sameTime) {
                            Icon(
                                imageVector = Icons.Outlined.ErrorOutline,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = timeColor,
                            )
                        }
                        Text(
                            text = formatExamTime(exam.startTime),
                            style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.SemiBold,
                            color = timeColor,
                            maxLines = 1,
                        )
                    }
                }
                ExamRowMetadata(
                    roomPreview = roomPreview,
                    convocatoria = exam.convocatoria.takeIf { showConvocatoria },
                    color = secondaryContentColor,
                )
            }
        }
    }
}

@Composable
private fun ExamRowMetadata(roomPreview: String, convocatoria: String?, color: Color) {
    val secondaryText =
        remember(roomPreview, convocatoria) {
            listOfNotNull(
                    roomPreview.takeIf { it.isNotEmpty() },
                    convocatoria?.takeIf { it.isNotBlank() },
                )
                .joinToString(" · ")
        }
    if (secondaryText.isEmpty()) return

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (roomPreview.isNotEmpty()) {
            Icon(
                imageVector = Icons.Outlined.Place,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                tint = color,
            )
        }
        Text(
            text = secondaryText,
            style = MaterialTheme.typography.bodySmall,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PastExamsToggle(
    count: Int,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val rotation by animateFloatAsState(if (expanded) 180f else 0f, label = "pastExamsChevron")
    Column(modifier = modifier.fillMaxWidth()) {
        HorizontalDivider(
            modifier = Modifier.padding(bottom = 4.dp),
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
        )
        Row(
            modifier =
                Modifier.fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onToggle)
                    .padding(horizontal = 4.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.exams_past_section, count),
                style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = Icons.Default.ExpandMore,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.rotate(rotation),
            )
        }
    }
}

@Composable
private fun ExamsNoSubjectsState(
    isFacultyLinked: Boolean,
    onImport: () -> Unit,
    onAddSubject: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ExamsEmptyState(
        title = stringResource(R.string.exams_empty_no_subjects_title),
        subtitle =
            stringResource(
                if (isFacultyLinked) R.string.exams_empty_no_subjects_linked
                else R.string.exams_empty_no_subjects_unlinked
            ),
        modifier = modifier,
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
        subtitle =
            stringResource(
                if (hasExamFeed) R.string.exams_empty_feed_subtitle else R.string.exams_empty_manual_subtitle
            ),
        modifier = modifier,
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
    actions: @Composable ColumnScope.() -> Unit,
) {
    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(32.dp)) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                modifier = Modifier.size(72.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.Assignment,
                        contentDescription = null,
                        modifier = Modifier.size(34.dp),
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }
            Spacer(modifier = Modifier.height(20.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(24.dp))
            actions()
        }
    }
}

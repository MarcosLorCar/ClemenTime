package com.marcoslorcar.clementime.ui.screens.subject

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.marcoslorcar.clementime.R
import com.marcoslorcar.clementime.data.ExamWithSubject
import java.time.LocalDate

/** What the exam bottom sheet host is currently showing. */
sealed interface ExamSheetTarget {
    data class Detail(val exam: ExamWithSubject) : ExamSheetTarget

    /** [exam] is null when adding a new manual exam. */
    data class Editor(val exam: ExamWithSubject?) : ExamSheetTarget
}

/**
 * Shared host for the Exam Detail and Add/Edit Manual Exam sheets, used by the Subjects screen and
 * by the per-subject Exams section. When [isSubjectLocked] is set, [subjectOptions] must contain
 * the single subject the exam is bound to.
 */
@Composable
fun ExamSheetHost(
    target: ExamSheetTarget?,
    subjectOptions: List<ExamSubjectOption>,
    isSubjectLocked: Boolean,
    onTargetChange: (ExamSheetTarget?) -> Unit,
    onSaveExam: (ExamDraft) -> Unit,
    onDeleteExam: (Long) -> Unit,
    onHideExam: (Long) -> Unit,
    onOpenSubject: ((Long) -> Unit)? = null
) {
    when (target) {
        null -> Unit
        is ExamSheetTarget.Detail -> ExamDetailSheet(
            item = target.exam,
            onDismiss = { onTargetChange(null) },
            onEdit = { onTargetChange(ExamSheetTarget.Editor(target.exam)) },
            onDelete = {
                onDeleteExam(target.exam.exam.id)
                onTargetChange(null)
            },
            onHide = {
                onHideExam(target.exam.exam.id)
                onTargetChange(null)
            },
            onOpenSubject = onOpenSubject?.let { open ->
                {
                    onTargetChange(null)
                    open(target.exam.exam.subjectId)
                }
            }
        )
        is ExamSheetTarget.Editor -> ExamEditorSheet(
            initial = target.exam,
            subjectOptions = subjectOptions,
            isSubjectLocked = isSubjectLocked,
            onDismiss = { onTargetChange(null) },
            onSave = { draft ->
                onSaveExam(draft)
                onTargetChange(null)
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ExamDetailSheet(
    item: ExamWithSubject,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onHide: () -> Unit,
    onOpenSubject: (() -> Unit)?
) {
    val exam = item.exam
    val today = remember { LocalDate.now() }
    val rooms = remember(exam.rooms) { parseExamRooms(exam.rooms) }
    var showDeleteConfirmation by remember { mutableStateOf(false) }
    val subjectColor = Color(item.subjectColor)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
        ),
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(subjectColor.copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(12.dp)
                            .clip(CircleShape)
                            .background(subjectColor)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.subjectName,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = exam.convocatoria,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    ExamDetailRow(icon = Icons.Outlined.Event) {
                        Text(
                            text = examFullDate(exam.date),
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "${formatExamTime(exam.startTime)} · ${examRelativeLabel(examDayOffset(exam.date, today))}",
                            style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    HorizontalDivider(
                        modifier = Modifier.padding(start = 52.dp, end = 16.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                    )

                    ExamDetailRow(icon = Icons.Outlined.Place) {
                        if (rooms.isEmpty()) {
                            Text(
                                text = stringResource(R.string.exam_detail_no_rooms),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                rooms.forEach { room ->
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh
                                    ) {
                                        Text(
                                            text = room,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (exam.notes.isNotBlank()) {
                        HorizontalDivider(
                            modifier = Modifier.padding(start = 52.dp, end = 16.dp),
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                        )
                        ExamDetailRow(icon = Icons.Outlined.Description) {
                            Text(text = exam.notes, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }

            if (exam.isFromRemote) {
                Text(
                    text = stringResource(R.string.exam_detail_official_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (onOpenSubject != null) {
                    TextButton(onClick = onOpenSubject) { Text(stringResource(R.string.exam_action_open_subject)) }
                } else {
                    Spacer(modifier = Modifier.width(1.dp))
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (exam.isFromRemote) {
                        OutlinedButton(onClick = onHide) {
                            Icon(Icons.Default.VisibilityOff, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.exam_action_hide))
                        }
                    } else {
                        IconButton(onClick = { showDeleteConfirmation = true }) {
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = stringResource(R.string.exam_action_delete),
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                        Button(onClick = onEdit) {
                            Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.exam_action_edit))
                        }
                    }
                }
            }
        }
    }

    if (showDeleteConfirmation) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirmation = false },
            title = { Text(stringResource(R.string.exam_delete_title)) },
            text = { Text(stringResource(R.string.exam_delete_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirmation = false
                        onDelete()
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) { Text(stringResource(R.string.exam_action_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirmation = false }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }
}

@Composable
private fun ExamDetailRow(icon: ImageVector, content: @Composable () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .padding(top = 1.dp)
                .size(22.dp)
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) { content() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExamEditorSheet(
    initial: ExamWithSubject?,
    subjectOptions: List<ExamSubjectOption>,
    isSubjectLocked: Boolean,
    onDismiss: () -> Unit,
    onSave: (ExamDraft) -> Unit
) {
    var draft by remember(initial) {
        mutableStateOf(initial?.exam?.toDraft() ?: ExamDraft(subjectId = subjectOptions.singleOrNull()?.id))
    }
    var showDatePicker by remember { mutableStateOf(false) }
    var showTimePicker by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
        ),
        dragHandle = { BottomSheetDefaults.DragHandle() },
        contentWindowInsets = { BottomSheetDefaults.modalWindowInsets.union(WindowInsets.ime) }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = stringResource(if (initial == null) R.string.exams_add_title else R.string.exams_edit_title),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )

            ExamSubjectPicker(
                options = subjectOptions,
                selectedId = draft.subjectId,
                isLocked = isSubjectLocked,
                onSelect = { draft = draft.copy(subjectId = it) }
            )

            ExamConvocatoriaField(
                value = draft.convocatoria,
                onValueChange = { draft = draft.copy(convocatoria = it) }
            )

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = { showDatePicker = true }, modifier = Modifier.weight(1.6f)) {
                    Icon(Icons.Outlined.Event, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = draft.date?.let { examShortDate(it) } ?: stringResource(R.string.exam_editor_pick_date),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                OutlinedButton(onClick = { showTimePicker = true }, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.Schedule, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(formatExamTime(draft.startTime))
                }
            }

            OutlinedTextField(
                value = draft.rooms,
                onValueChange = { draft = draft.copy(rooms = it) },
                label = { Text(stringResource(R.string.exam_editor_rooms_label)) },
                supportingText = { Text(stringResource(R.string.exam_editor_rooms_hint)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = draft.notes,
                onValueChange = { draft = draft.copy(notes = it) },
                label = { Text(stringResource(R.string.exam_editor_notes_label)) },
                minLines = 2,
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
                Spacer(modifier = Modifier.width(12.dp))
                Button(onClick = { onSave(draft) }, enabled = draft.isValid) {
                    Text(stringResource(R.string.save_button))
                }
            }
        }
    }

    if (showDatePicker) {
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = (draft.date ?: LocalDate.now()).toDatePickerMillis()
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        pickerState.selectedDateMillis?.let { draft = draft.copy(date = datePickerMillisToLocalDate(it)) }
                        showDatePicker = false
                    },
                    enabled = pickerState.selectedDateMillis != null
                ) { Text(stringResource(android.R.string.ok)) }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) { Text(stringResource(R.string.cancel)) }
            }
        ) {
            DatePicker(state = pickerState)
        }
    }

    if (showTimePicker) {
        RadialTimePickerDialog(
            initialTime = draft.startTime,
            onDismiss = { showTimePicker = false },
            onTimeConfirm = {
                draft = draft.copy(startTime = it)
                showTimePicker = false
            }
        )
    }
}

@Composable
private fun ExamSubjectPicker(
    options: List<ExamSubjectOption>,
    selectedId: Long?,
    isLocked: Boolean,
    onSelect: (Long) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = stringResource(R.string.exam_editor_subject_label),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            items(options, key = { it.id }) { option ->
                FilterChip(
                    selected = option.id == selectedId,
                    onClick = { onSelect(option.id) },
                    enabled = !isLocked,
                    label = { Text(option.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(Color(option.color))
                        )
                    }
                )
            }
        }
    }
}

@Composable
private fun ExamConvocatoriaField(value: String, onValueChange: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            items(EXAM_CONVOCATORIA_PRESETS, key = { it }) { preset ->
                FilterChip(
                    selected = value.trim() == preset,
                    onClick = { onValueChange(preset) },
                    label = { Text(preset) }
                )
            }
        }
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            label = { Text(stringResource(R.string.exam_editor_convocatoria_label)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

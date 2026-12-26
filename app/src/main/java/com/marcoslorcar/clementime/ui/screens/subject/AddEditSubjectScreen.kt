package com.marcoslorcar.clementime.ui.screens.subject

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.marcoslorcar.clementime.R
import com.marcoslorcar.clementime.data.ExamWithSubject
import com.marcoslorcar.clementime.data.Subject
import com.marcoslorcar.clementime.ui.components.ClassSlotItemCard
import com.marcoslorcar.clementime.ui.components.ClemenTimeTopBar
import com.marcoslorcar.clementime.ui.components.OnboardingTooltip
import com.marcoslorcar.clementime.ui.components.ScheduleMiniPreview
import com.marcoslorcar.clementime.ui.model.ClassSlotUiModel
import com.marcoslorcar.clementime.ui.model.toEntity
import com.marcoslorcar.clementime.ui.theme.ClemenTimeTheme
import com.marcoslorcar.clementime.utils.fadingEdges
import com.marcoslorcar.clementime.utils.openFile
import java.time.DayOfWeek
import java.time.LocalTime

@Composable
fun AddEditSubjectScreen(
    onBack: () -> Unit,
    onNavigateToSchedule: (DayOfWeek, Long?) -> Unit,
    viewModel: AddEditSubjectViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(uiState.isSaved) {
        if (uiState.isSaved) {
            onBack()
        }
    }

    AddEditSubjectContent(
        uiState = uiState,
        onBack = onBack,
        onNavigateToSchedule = onNavigateToSchedule,
        onUpdateCode = viewModel::updateCode,
        onUpdateName = viewModel::updateName,
        onUpdateColor = viewModel::updateColor,
        onUpdateSemester = viewModel::updateSemester,
        onUpdateNotesText = viewModel::updateNotesText,
        onUpdateActive = viewModel::updateActive,
        onAddAttachedFileUri = viewModel::addAttachedFile,
        onRemoveAttachedFile = viewModel::removeAttachedFile,
        onRenameAttachedFile = viewModel::renameAttachedFile,
        onRefreshAttachmentMetadata = viewModel::refreshAttachmentMetadata,
        onDeleteSlot = viewModel::deleteSlot,
        onAddSlot = viewModel::addSlot,
        onDuplicateSlot = viewModel::duplicateSlot,
        onSaveSubject = viewModel::saveSubject,
        onToggleEditMode = viewModel::toggleEditMode,
        onOpenSlotEditor = viewModel::openSlotEditor,
        onCloseSlotEditor = viewModel::closeSlotEditor,
        onSaveSlotFromEditor = viewModel::saveSlotFromEditor,
        onSaveNotesIfChanged = viewModel::saveNotesIfChanged,
        onSelectLabGroup = viewModel::selectLabGroup,
        onMarkLabTooltipSeen = viewModel::markLabSelectionTooltipSeen,
        onConfirmDeleteOriginal = viewModel::confirmDeleteOriginal,
        onDismissDeleteOriginalPrompt = viewModel::dismissDeleteOriginalPrompt,
        onSaveManualExam = viewModel::saveManualExam,
        onDeleteManualExam = viewModel::deleteManualExam,
        onSetRemoteExamHidden = viewModel::setRemoteExamHidden,
    )
}

@Composable
fun AddEditSubjectContent(
    uiState: AddEditSubjectUiState,
    onBack: () -> Unit,
    onNavigateToSchedule: (DayOfWeek, Long?) -> Unit,
    onUpdateCode: (String) -> Unit,
    onUpdateName: (String) -> Unit,
    onUpdateColor: (Int) -> Unit,
    onUpdateSemester: (Int) -> Unit,
    onUpdateNotesText: (String) -> Unit,
    onUpdateActive: (Boolean) -> Unit,
    onAddAttachedFileUri: (Uri) -> Unit = {},
    onRemoveAttachedFile: (String) -> Unit,
    onRenameAttachedFile: (String, String) -> Unit = { _, _ -> },
    onRefreshAttachmentMetadata: () -> Unit = {},
    onDeleteSlot: (Int) -> Unit,
    onAddSlot: () -> Unit,
    onDuplicateSlot: (Int) -> Unit,
    onSaveSubject: () -> Unit,
    onToggleEditMode: () -> Unit,
    onOpenSlotEditor: (Int?) -> Unit,
    onCloseSlotEditor: () -> Unit,
    onSaveSlotFromEditor: (ClassSlotUiModel) -> Unit,
    onSaveNotesIfChanged: () -> Unit = {},
    onSelectLabGroup: (String?) -> Unit = {},
    onMarkLabTooltipSeen: () -> Unit = {},
    onConfirmDeleteOriginal: () -> Unit = {},
    onDismissDeleteOriginalPrompt: () -> Unit = {},
    onSaveManualExam: (ExamDraft) -> Unit = {},
    onDeleteManualExam: (Long) -> Unit = {},
    onSetRemoteExamHidden: (Long, Boolean) -> Unit = { _, _ -> },
) {
    val context = LocalContext.current
    val scrollState = rememberScrollState()
    var showNotesSheet by remember { mutableStateOf(false) }
    var showManualLabTooltip by remember { mutableStateOf(false) }
    var examSheetTarget by remember { mutableStateOf<ExamSheetTarget?>(null) }

    val labGroups =
        remember(uiState.slots) {
            uiState.slots
                .filter { it.entryType == com.marcoslorcar.clementime.data.EntryType.LAB }
                .mapNotNull { it.labGroupName }
                .distinct()
                .sorted()
        }

    val previewSlots =
        remember(
            uiState.slots,
            uiState.subjectId,
            uiState.code,
            uiState.name,
            uiState.color,
            uiState.isActive,
            uiState.semester,
            uiState.selectedLabGroup,
            uiState.isEditMode,
        ) {
            val subject =
                Subject(
                    id = uiState.subjectId ?: 0L,
                    code = uiState.code,
                    name = uiState.name,
                    color = uiState.color,
                    isActive = uiState.isActive,
                    semester = uiState.semester,
                )

            uiState.slots.mapNotNull { uiModel ->
                val entity = uiModel.toEntity(subject.id)
                if (entity != null) {
                    // If not in edit mode and a lab group is selected, filter
                    if (
                        !uiState.isEditMode &&
                            uiState.selectedLabGroup != null &&
                            entity.entryType == com.marcoslorcar.clementime.data.EntryType.LAB
                    ) {
                        if (entity.labGroupName == uiState.selectedLabGroup) subject to entity else null
                    } else if (
                        !uiState.isEditMode &&
                            labGroups.size == 1 &&
                            entity.entryType == com.marcoslorcar.clementime.data.EntryType.LAB
                    ) {
                        subject to entity
                    } else {
                        subject to entity
                    }
                } else null
            }
        }

    val filePickerLauncher =
        rememberLauncherForActivityResult(contract = ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            uri?.let {
                onAddAttachedFileUri(it)
            }
        }

    Scaffold(
        topBar = {
            ClemenTimeTopBar(
                title =
                    stringResource(
                        if (uiState.isNewSubject) R.string.add_subject_title
                        else if (uiState.isEditMode) R.string.edit_subject_title else R.string.view_subject_title
                    ),
                onNavigateBack = onBack,
                actions = {
                    if (uiState.isEditMode) {
                        TextButton(
                            onClick = onSaveSubject,
                            enabled = uiState.canSave,
                        ) {
                            Text(
                                text = stringResource(R.string.save_button),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color =
                                    if (uiState.canSave) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
                            )
                        }
                    } else {
                        IconButton(onClick = onToggleEditMode) {
                            Icon(Icons.Default.Edit, contentDescription = stringResource(R.string.edit_subject))
                        }
                    }
                },
            )
        },
        floatingActionButton = {
            if (uiState.isEditMode && uiState.slots.isNotEmpty()) {
                ExtendedFloatingActionButton(
                    onClick = onAddSlot,
                    icon = { Icon(Icons.Default.Add, contentDescription = null) },
                    text = { Text(stringResource(R.string.add_slot_button)) },
                )
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier.padding(padding).fillMaxSize().verticalScroll(scrollState).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SubjectBasicDetailsCard(
                code = uiState.code,
                name = uiState.name,
                selectedColor = uiState.color,
                selectedSemester = uiState.semester,
                periodConfig = uiState.periodConfig,
                isActive = uiState.isActive,
                isEditMode = uiState.isEditMode,
                onUpdateCode = onUpdateCode,
                onUpdateName = onUpdateName,
                onUpdateColor = onUpdateColor,
                onUpdateSemester = onUpdateSemester,
                onUpdateActive = onUpdateActive,
                showActiveToggle = !uiState.isNewSubject,
            )

            if (previewSlots.isNotEmpty()) {
                ScheduleMiniPreview(
                    slots = previewSlots,
                    startTime = uiState.dayStartTime,
                    endTime = uiState.dayEndTime,
                    modifier = Modifier.fillMaxWidth().height(150.dp),
                )
            }

            if (!uiState.isNewSubject) {
                SubjectNotesAndFilesSummary(
                    notesText = uiState.notesText,
                    attachedFiles = uiState.attachedFiles,
                    onClick = {
                        onRefreshAttachmentMetadata()
                        showNotesSheet = true
                    },
                )
            }

            if (!uiState.isEditMode && labGroups.isNotEmpty()) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = stringResource(R.string.lab_group_label),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        IconButton(
                            onClick = {
                                showManualLabTooltip = true
                                onMarkLabTooltipSeen()
                            },
                            modifier = Modifier.size(24.dp),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.HelpOutline,
                                contentDescription = stringResource(R.string.content_description_help),
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    OnboardingTooltip(
                        text = stringResource(R.string.tooltip_lab_selection_desc),
                        title = stringResource(R.string.tooltip_lab_selection_title),
                        show =
                            (uiState.onboardingTooltipsEnabled && !uiState.hasSeenLabSelectionTooltip) ||
                                showManualLabTooltip,
                        onDismiss = {
                            onMarkLabTooltipSeen()
                            showManualLabTooltip = false
                        },
                    ) {
                        val labRowState = rememberLazyListState()
                        LazyRow(
                            state = labRowState,
                            modifier = Modifier.fillMaxWidth().fadingEdges(labRowState, horizontal = true),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(labGroups, key = { it }) { group ->
                                val isSelected = uiState.selectedLabGroup == group
                                val isOnlyOption = labGroups.size == 1
                                val active = isSelected || isOnlyOption

                                FilterChip(
                                    selected = active,
                                    onClick = {
                                        if (!isOnlyOption) {
                                            onSelectLabGroup(if (isSelected) null else group)
                                        }
                                    },
                                    label = { Text(group) },
                                    enabled = !isOnlyOption,
                                    leadingIcon = {
                                        Icon(
                                            imageVector = if (active) Icons.Default.Lock else Icons.Default.LockOpen,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    },
                                    modifier = Modifier.alpha(if (isOnlyOption) 0.6f else 1f),
                                )
                            }
                        }
                    }
                }
            }

            Text(
                text = stringResource(R.string.class_slots_header, uiState.slots.size),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 8.dp),
            )

            if (uiState.slots.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (uiState.isEditMode) {
                        TextButton(onClick = onAddSlot) {
                            Icon(Icons.Default.Add, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.add_slot_button))
                        }
                    } else {
                        Text(
                            text = stringResource(R.string.no_slots_assigned),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                uiState.slots.forEachIndexed { index, slot ->
                    val shouldShow =
                        uiState.isEditMode ||
                            uiState.selectedLabGroup == null ||
                            slot.entryType == com.marcoslorcar.clementime.data.EntryType.THEORY ||
                            slot.labGroupName == uiState.selectedLabGroup ||
                            labGroups.size == 1

                    if (shouldShow) {
                        ClassSlotItemCard(
                            slot = slot,
                            isHighlighted = slot.id == uiState.highlightSlotId,
                            // Tapping a card opens its editor in read-only mode too. isEditMode
                            // still gates the duplicate/delete affordances inside the card.
                            onEditClick = { onOpenSlotEditor(index) },
                            onGoToSchedule = { day, id -> onNavigateToSchedule(day, id) },
                            onDuplicate = { onDuplicateSlot(index) },
                            onDelete = { onDeleteSlot(index) },
                            isEditMode = uiState.isEditMode,
                        )
                    }
                }
            }

            val savedSubjectId = uiState.subjectId?.takeIf { !uiState.isNewSubject && it > 0L }
            if (savedSubjectId != null) {
                SubjectExamsSection(
                    exams = uiState.exams,
                    onExamClick = { exam ->
                        examSheetTarget =
                            ExamSheetTarget.Detail(
                                ExamWithSubject(
                                    exam = exam,
                                    subjectName = uiState.name,
                                    subjectColor = uiState.color,
                                )
                            )
                    },
                    onAddExam = { examSheetTarget = ExamSheetTarget.Editor(null) },
                    onRestoreExam = { examId -> onSetRemoteExamHidden(examId, false) },
                    modifier = Modifier.padding(top = 8.dp),
                )
            }

            Spacer(modifier = Modifier.height(80.dp))
        }
    }

    if (uiState.isSlotEditorOpen) {
        val editingSlot =
            uiState.editingSlotIndex?.let { uiState.slots.getOrNull(it) }
                ?: ClassSlotUiModel(
                    subjectId = uiState.subjectId ?: 0L,
                    dayOfWeek = uiState.slots.lastOrNull()?.dayOfWeek ?: DayOfWeek.MONDAY,
                    classroom = uiState.slots.lastOrNull()?.classroom,
                    labGroupName = uiState.slots.lastOrNull()?.labGroupName,
                    entryType =
                        uiState.slots.lastOrNull()?.entryType ?: com.marcoslorcar.clementime.data.EntryType.THEORY,
                    professor = uiState.slots.lastOrNull()?.professor,
                )

        SlotEditBottomSheet(
            initialSlot = editingSlot,
            onDismiss = onCloseSlotEditor,
            onSaveSlot = onSaveSlotFromEditor,
            onDelete =
                if (uiState.isEditMode) {
                    uiState.editingSlotIndex?.let { index ->
                        {
                            onDeleteSlot(index)
                            onCloseSlotEditor()
                        }
                    }
                } else null,
            isReadOnly = !uiState.isEditMode,
            onSwitchToEditMode = onToggleEditMode,
            defaultDurationMinutes = uiState.defaultDurationMinutes,
        )
    }

    if (showNotesSheet) {
        NotesAndFilesBottomSheet(
            notesText = uiState.notesText,
            attachedFiles = uiState.attachedFiles,
            attachmentMetadata = uiState.attachmentMetadata,
            onUpdateNotesText = onUpdateNotesText,
            onRemoveAttachedFile = onRemoveAttachedFile,
            onAddFileClick = { filePickerLauncher.launch(arrayOf("*/*")) },
            onRenameAttachedFile = onRenameAttachedFile,
            onOpenAttachedFile = { file ->
                openFile(
                    context = context,
                    fileItem = file,
                    onAccessibilityChanged = { accessible ->
                        if (!accessible) {
                            onRefreshAttachmentMetadata()
                        }
                    },
                )
            },
            onDismiss = {
                showNotesSheet = false
                if (!uiState.isEditMode) {
                    onSaveNotesIfChanged()
                }
            },
        )
    }

    val savedSubjectOption =
        remember(uiState.subjectId, uiState.isNewSubject, uiState.name, uiState.color) {
            uiState.subjectId
                ?.takeIf { !uiState.isNewSubject && it > 0L }
                ?.let { id ->
                    listOf(ExamSubjectOption(id = id, name = uiState.name, color = uiState.color))
                }
                .orEmpty()
        }

    if (savedSubjectOption.isNotEmpty()) {
        ExamSheetHost(
            target = examSheetTarget,
            subjectOptions = savedSubjectOption,
            isSubjectLocked = true,
            onTargetChange = { examSheetTarget = it },
            onSaveExam = onSaveManualExam,
            onDeleteExam = onDeleteManualExam,
            onHideExam = { examId -> onSetRemoteExamHidden(examId, true) },
        )
    }

    uiState.deleteOriginalPrompt?.let { prompt ->
        AlertDialog(
            onDismissRequest = onDismissDeleteOriginalPrompt,
            title = { Text(stringResource(R.string.delete_original_file_title)) },
            text = { Text(stringResource(R.string.delete_original_file_message, prompt.fileName)) },
            confirmButton = {
                TextButton(onClick = onConfirmDeleteOriginal) {
                    Text(
                        text = stringResource(R.string.delete_original_button),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissDeleteOriginalPrompt) {
                    Text(stringResource(R.string.keep_original_button))
                }
            },
        )
    }
}

@Preview(showBackground = true)
@Composable
fun AddEditSubjectContentPreview() {
    ClemenTimeTheme {
        AddEditSubjectContent(
            uiState =
                AddEditSubjectUiState(
                    name = "Mathematics",
                    code = "MATH101",
                    color = Color.Blue.toArgb(),
                    slots =
                        listOf(
                            ClassSlotUiModel(
                                dayOfWeek = DayOfWeek.MONDAY,
                                startTime = LocalTime.of(8, 0),
                                endTime = LocalTime.of(10, 0),
                            )
                        ),
                ),
            onBack = {},
            onNavigateToSchedule = { _, _ -> },
            onUpdateCode = {},
            onUpdateName = {},
            onUpdateColor = {},
            onUpdateSemester = {},
            onUpdateNotesText = {},
            onUpdateActive = {},
            onRemoveAttachedFile = {},
            onDeleteSlot = {},
            onAddSlot = {},
            onDuplicateSlot = {},
            onSaveSubject = {},
            onToggleEditMode = {},
            onOpenSlotEditor = {},
            onCloseSlotEditor = {},
            onSaveSlotFromEditor = {},
        )
    }
}

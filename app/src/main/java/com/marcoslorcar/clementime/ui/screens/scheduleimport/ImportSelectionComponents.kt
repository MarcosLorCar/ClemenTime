@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class)

package com.marcoslorcar.clementime.ui.screens.scheduleimport

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Deselect
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.marcoslorcar.clementime.R
import com.marcoslorcar.clementime.data.importing.model.JsonSubject
import com.marcoslorcar.clementime.data.importing.model.SelectedSubject
import com.marcoslorcar.clementime.ui.components.ClemenTimeTopBar
import com.marcoslorcar.clementime.ui.components.OnboardingTooltip
import com.marcoslorcar.clementime.ui.screens.scheduleimport.model.ConflictStatus
import com.marcoslorcar.clementime.utils.fadingEdges

@Composable
fun ImportContent(
    uiState: ImportUiState.Selection,
    onToggleSubject: (JsonSubject, String) -> Unit,
    onToggleSection: (Collection<SelectedSubject>) -> Unit,
    onDeselectAll: () -> Unit,
    onUpdateSearchQuery: (String) -> Unit,
    onConfirmImport: () -> Unit,
    onResetState: () -> Unit,
    onMarkConflictTooltipSeen: () -> Unit = {},
    onMarkPreviewTooltipSeen: () -> Unit = {},
) {
    var isSearchVisible by remember { mutableStateOf(false) }
    var showConflictDialog by remember { mutableStateOf(false) }
    var showFacultySwitchConfirm by remember { mutableStateOf(false) }
    var showManualTooltip by remember { mutableStateOf(false) }
    var longPressedSubject by remember { mutableStateOf<SelectedSubject?>(null) }
    val subjectsListState = rememberLazyListState()

    val targetFacultyLabel =
        uiState.selectedFile.facultyName?.takeIf { it.isNotBlank() }
            ?: uiState.selectedFile.universityName?.takeIf { it.isNotBlank() }
            ?: uiState.selectedFile.facultyId?.takeIf { it.isNotBlank() }?.uppercase()
    val targetUniversityLabel =
        uiState.selectedFile.universityName?.takeIf {
            it.isNotBlank() && !it.equals(targetFacultyLabel, ignoreCase = true)
        }

    if (showFacultySwitchConfirm && uiState.linkedFacultyToReplace != null) {
        AlertDialog(
            onDismissRequest = { showFacultySwitchConfirm = false },
            icon = {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                )
            },
            title = { Text(stringResource(R.string.import_switch_faculty_confirm_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.import_switch_faculty_confirm_message,
                        uiState.linkedFacultyToReplace,
                        targetFacultyLabel ?: uiState.selectedFile.title,
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showFacultySwitchConfirm = false
                        onConfirmImport()
                    }
                ) {
                    Text(
                        text = stringResource(R.string.import_switch_faculty_confirm_action),
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showFacultySwitchConfirm = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    if (showConflictDialog && uiState.conflictStatus is ConflictStatus.Conflict) {
        ConflictDetailsDialog(
            detail = uiState.conflictStatus.detail,
            onDismiss = { showConflictDialog = false },
        )
    }

    longPressedSubject?.let { previewSubject ->
        ImportPreviewDialog(
            previewSubject = previewSubject,
            selectedSubjects = uiState.selectedSubjects,
            existingSubjects = uiState.existingSubjects,
            onDismiss = { longPressedSubject = null },
        )
    }

    Scaffold(
        topBar = {
            ClemenTimeTopBar(
                title = stringResource(R.string.import_screen_prompt),
                subtitle = uiState.schema.title?.takeIf { it.isNotBlank() },
                onNavigateBack = onResetState,
                actions = {
                    when (uiState.conflictStatus) {
                        is ConflictStatus.Valid -> {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = stringResource(R.string.content_description_no_conflicts),
                                tint = Color(0xFF4CAF50),
                                modifier = Modifier.padding(8.dp).size(24.dp),
                            )
                        }
                        is ConflictStatus.Conflict -> {
                            OnboardingTooltip(
                                text = stringResource(R.string.tooltip_import_conflict_desc),
                                title = stringResource(R.string.tooltip_import_conflict_title),
                                show = uiState.onboardingEnabled && !uiState.hasSeenConflictTooltip,
                                onDismiss = onMarkConflictTooltipSeen,
                            ) {
                                IconButton(onClick = { showConflictDialog = true }) {
                                    Icon(
                                        imageVector = Icons.Default.Warning,
                                        contentDescription =
                                            stringResource(R.string.content_description_conflicts_detected),
                                        tint = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                        }
                        ConflictStatus.None -> {}
                    }

                    if (uiState.selectedSubjects.isNotEmpty()) {
                        IconButton(onClick = onDeselectAll) {
                            Icon(
                                imageVector = Icons.Default.Deselect,
                                contentDescription = stringResource(R.string.deselect_all),
                            )
                        }
                    }

                    OnboardingTooltip(
                        text = stringResource(R.string.import_preview_tooltip_desc),
                        title = stringResource(R.string.import_preview_tooltip_title),
                        show = (uiState.onboardingEnabled && !uiState.hasSeenPreviewTooltip) || showManualTooltip,
                        onDismiss = {
                            onMarkPreviewTooltipSeen()
                            showManualTooltip = false
                        },
                    ) {
                        IconButton(onClick = { showManualTooltip = true }) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.HelpOutline,
                                contentDescription = stringResource(R.string.content_description_help),
                            )
                        }
                    }

                    IconButton(
                        onClick = {
                            isSearchVisible = !isSearchVisible
                            if (!isSearchVisible) {
                                onUpdateSearchQuery("")
                            }
                        }
                    ) {
                        Icon(
                            imageVector = if (isSearchVisible) Icons.Default.Close else Icons.Default.Search,
                            contentDescription =
                                if (isSearchVisible) stringResource(R.string.content_description_close_search)
                                else stringResource(R.string.content_description_search_subjects),
                        )
                    }
                },
            )
        }
    ) { paddingValues ->
        val availableYears =
            remember(uiState.schema) {
                val years = uiState.schema.years.map { it.name }.sorted()
                if (uiState.schema.subjects.isNotEmpty()) {
                    (listOf("General") + years).distinct()
                } else {
                    years.distinct()
                }
            }

        var selectedYearFilter by remember { mutableStateOf<String?>(null) }

        val allFlattenedSubjects =
            remember(uiState.schema) {
                val fromRoot = uiState.schema.subjects.map { SelectedSubject(it, "General") }
                val fromYears =
                    uiState.schema.years.flatMap { year ->
                        val yearCommon = year.subjects.map { SelectedSubject(it, "${year.name} Common") }
                        val fromGroups =
                            year.groups.flatMap { group ->
                                group.subjects.map { SelectedSubject(it, "${year.name} ${group.name}") }
                            }
                        yearCommon + fromGroups
                    }
                fromRoot + fromYears
            }

        val filteredSubjects =
            remember(allFlattenedSubjects, selectedYearFilter, uiState.searchQuery) {
                val activeYearFilter = selectedYearFilter
                allFlattenedSubjects.filter { selected ->
                    val yearMatch = activeYearFilter == null || selected.courseGroup.startsWith(activeYearFilter)
                    val queryMatch =
                        uiState.searchQuery.isBlank() ||
                            selected.subject.name.contains(uiState.searchQuery, ignoreCase = true) ||
                            selected.subject.code.contains(uiState.searchQuery, ignoreCase = true)
                    yearMatch && queryMatch
                }
            }

        val groupedSubjects =
            remember(filteredSubjects) {
                filteredSubjects.groupBy { it.courseGroup }
            }

        Column(modifier = Modifier.fillMaxSize().padding(paddingValues)) {
            if (targetFacultyLabel != null) {
                ImportFacultyContextBanner(
                    facultyName = targetFacultyLabel,
                    universityName = targetUniversityLabel,
                    linkedFacultyToReplace = uiState.linkedFacultyToReplace,
                )
            }

            AnimatedVisibility(visible = isSearchVisible) {
                OutlinedTextField(
                    value = uiState.searchQuery,
                    onValueChange = onUpdateSearchQuery,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    placeholder = { Text(stringResource(R.string.search_subjects_placeholder)) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        if (uiState.searchQuery.isNotEmpty()) {
                            IconButton(onClick = { onUpdateSearchQuery("") }) {
                                Icon(
                                    Icons.Default.Clear,
                                    contentDescription = stringResource(R.string.content_description_clear_search),
                                )
                            }
                        }
                    },
                    singleLine = true,
                    shape = CircleShape,
                )
            }

            if (availableYears.size > 1) {
                val filterRowState = rememberLazyListState()
                LazyRow(
                    state = filterRowState,
                    modifier = Modifier.fillMaxWidth().fadingEdges(filterRowState, horizontal = true),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(availableYears, key = { it }) { year ->
                        FilterChip(
                            selected = selectedYearFilter == year,
                            onClick = {
                                selectedYearFilter = if (selectedYearFilter == year) null else year
                            },
                            label = { Text(year) },
                        )
                    }
                }
            }

            LazyColumn(
                state = subjectsListState,
                modifier = Modifier.weight(1f).fadingEdges(subjectsListState),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                groupedSubjects.forEach { (fullGroupName, groupSubjects) ->
                    item(key = "header_$fullGroupName") {
                        val selectedCount = groupSubjects.count { uiState.selectedSubjects.contains(it) }
                        val groupState =
                            when (selectedCount) {
                                0 -> ToggleableState.Off
                                groupSubjects.size -> ToggleableState.On
                                else -> ToggleableState.Indeterminate
                            }

                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 6.dp),
                            shape = RoundedCornerShape(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                TriStateCheckbox(
                                    state = groupState,
                                    onClick = {
                                        onToggleSection(groupSubjects)
                                    },
                                )
                                Text(
                                    text = fullGroupName,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text =
                                        stringResource(
                                            R.string.section_selected_count,
                                            selectedCount,
                                            groupSubjects.size,
                                        ),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f),
                                    modifier = Modifier.padding(end = 8.dp),
                                )
                            }
                        }
                    }

                    items(
                        items = groupSubjects,
                        key = { "${fullGroupName}_${it.subject.code}_${it.subject.name}_${it.subject.semester ?: 0}" },
                    ) { selected ->
                        val isSelected = uiState.selectedSubjects.contains(selected)
                        Row(
                            modifier =
                                Modifier.fillMaxWidth()
                                    .combinedClickable(
                                        onClick = { onToggleSubject(selected.subject, fullGroupName) },
                                        onLongClick = { longPressedSubject = selected },
                                    )
                                    .padding(vertical = 4.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = isSelected,
                                onCheckedChange = { onToggleSubject(selected.subject, fullGroupName) },
                            )
                            Column(modifier = Modifier.padding(start = 8.dp)) {
                                Text(text = selected.subject.name, style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    text = selected.subject.code,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.secondary,
                                )
                            }
                        }
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                            modifier = Modifier.padding(start = 48.dp),
                        )
                    }
                }
            }

            Button(
                onClick = {
                    if (uiState.linkedFacultyToReplace != null) {
                        showFacultySwitchConfirm = true
                    } else {
                        onConfirmImport()
                    }
                },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                enabled = uiState.selectedSubjects.isNotEmpty(),
            ) {
                Text(stringResource(R.string.import_selected_button, uiState.selectedSubjects.size))
            }
        }
    }
}

@Composable
private fun ImportFacultyContextBanner(
    facultyName: String,
    universityName: String?,
    linkedFacultyToReplace: String?,
) {
    val isSwitching = linkedFacultyToReplace != null
    val containerColor =
        if (isSwitching) {
            MaterialTheme.colorScheme.tertiaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        }
    val contentColor =
        if (isSwitching) {
            MaterialTheme.colorScheme.onTertiaryContainer
        } else {
            MaterialTheme.colorScheme.onSurface
        }

    Surface(
        color = containerColor,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = if (isSwitching) Icons.Default.Warning else Icons.Default.School,
                contentDescription = null,
                tint = if (isSwitching) contentColor else MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (universityName != null) {
                    Text(
                        text = universityName,
                        style = MaterialTheme.typography.labelSmall,
                        color = contentColor.copy(alpha = 0.78f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = facultyName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = contentColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (linkedFacultyToReplace != null) {
                    Text(
                        text = stringResource(R.string.import_switch_faculty_banner_hint, linkedFacultyToReplace),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentColor.copy(alpha = 0.9f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

package com.marcoslorcar.clementime.ui.screens.subject

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ExpandMore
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.marcoslorcar.clementime.R
import com.marcoslorcar.clementime.data.Exam
import java.time.LocalDate

private const val SUBJECT_EXAM_MUTED_ALPHA = 0.6f

/**
 * Per-subject Exams section shown inside `AddEditSubjectScreen` for existing saved subjects.
 * Lists visible upcoming & past exams chronologically and provides one-tap restore for any
 * hidden official synced exams.
 */
@Composable
internal fun SubjectExamsSection(
    exams: List<Exam>,
    onExamClick: (Exam) -> Unit,
    onAddExam: () -> Unit,
    onRestoreExam: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val today = remember(exams) { LocalDate.now() }
    val visibleExams = remember(exams) { exams.filterNot { it.isHidden } }
    val hiddenSyncedExams = remember(exams) { exams.filter { it.isFromRemote && it.isHidden } }
    var isHiddenExpanded by rememberSaveable { mutableStateOf(false) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = stringResource(R.string.subject_exams_header, visibleExams.size),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            TextButton(onClick = onAddExam) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(stringResource(R.string.exams_add_title))
            }
        }

        if (visibleExams.isEmpty()) {
            Text(
                text = stringResource(R.string.subject_exams_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 8.dp)
            )
        } else {
            visibleExams.forEach { exam ->
                SubjectExamRow(
                    exam = exam,
                    today = today,
                    onClick = { onExamClick(exam) }
                )
            }
        }

        if (hiddenSyncedExams.isNotEmpty()) {
            val rotation by animateFloatAsState(
                targetValue = if (isHiddenExpanded) 180f else 0f,
                label = "hiddenExamsChevron"
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { isHiddenExpanded = !isHiddenExpanded }
                    .padding(vertical = 8.dp, horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.subject_exams_hidden_section, hiddenSyncedExams.size),
                    style = MaterialTheme.typography.labelLarge,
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

            AnimatedVisibility(
                visible = isHiddenExpanded,
                enter = expandVertically(),
                exit = shrinkVertically()
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    hiddenSyncedExams.forEach { exam ->
                        HiddenExamRestoreRow(
                            exam = exam,
                            onRestore = { onRestoreExam(exam.id) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SubjectExamRow(
    exam: Exam,
    today: LocalDate,
    onClick: () -> Unit
) {
    val isPast = exam.date < today
    val roomPreview = remember(exam.rooms) { formatExamRoomPreview(exam.rooms) }
    val subtitle = remember(exam.convocatoria, roomPreview) {
        if (roomPreview.isEmpty()) exam.convocatoria else "${exam.convocatoria} · $roomPreview"
    }

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (isPast) SUBJECT_EXAM_MUTED_ALPHA else 1f)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${examShortDate(exam.date)} · ${formatExamTime(exam.startTime)}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = examRelativeLabel(examDayOffset(exam.date, today)),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun HiddenExamRestoreRow(
    exam: Exam,
    onRestore: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .alpha(SUBJECT_EXAM_MUTED_ALPHA)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${examShortDate(exam.date)} · ${formatExamTime(exam.startTime)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = exam.convocatoria,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            TextButton(onClick = onRestore) {
                Text(stringResource(R.string.exam_action_restore))
            }
        }
    }
}

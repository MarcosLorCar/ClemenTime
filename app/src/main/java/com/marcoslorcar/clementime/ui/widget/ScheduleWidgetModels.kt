package com.marcoslorcar.clementime.ui.widget

import com.marcoslorcar.clementime.data.ClassSlot
import com.marcoslorcar.clementime.data.ScheduleDao
import com.marcoslorcar.clementime.data.SettingsRepository
import com.marcoslorcar.clementime.data.Subject
import com.marcoslorcar.clementime.data.SubjectWithSlots
import com.marcoslorcar.clementime.utils.TimelineCluster
import com.marcoslorcar.clementime.utils.groupSlotsIntoClusters
import java.time.Duration
import java.time.LocalTime
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest

internal data class ScheduleWidgetData(
    val subjectsWithSlots: List<SubjectWithSlots>,
    val themeMode: String,
    val selectedTheme: String,
    val highContrast: Boolean,
)

@OptIn(ExperimentalCoroutinesApi::class)
internal fun observeScheduleWidgetData(
    scheduleDao: ScheduleDao,
    settingsRepository: SettingsRepository,
): Flow<ScheduleWidgetData> {
    val subjectsFlow =
        settingsRepository.currentSemesterFlow.flatMapLatest { semester ->
            scheduleDao.getActiveSubjectsWithSlotsBySemester(semester)
        }
    return combine(
            subjectsFlow,
            settingsRepository.themeFlow,
            settingsRepository.selectedThemeFlow,
            settingsRepository.highContrastFlow,
        ) { subjectsWithSlots, themeMode, selectedTheme, highContrast ->
            ScheduleWidgetData(
                subjectsWithSlots = subjectsWithSlots,
                themeMode = themeMode,
                selectedTheme = selectedTheme,
                highContrast = highContrast,
            )
        }
        .distinctUntilChanged()
}

sealed interface WidgetTimelineSegment {
    val startTime: LocalTime
    val endTime: LocalTime

    data class ClusterSegment(val cluster: TimelineCluster) : WidgetTimelineSegment {
        override val startTime: LocalTime
            get() = cluster.startTime

        override val endTime: LocalTime
            get() = cluster.endTime
    }

    data class EmptySegment(
        override val startTime: LocalTime,
        override val endTime: LocalTime,
    ) : WidgetTimelineSegment
}

/**
 * Builds the widget timeline for one day. The range is exactly the day's classes: the configured day start/end no
 * longer play a part, since nothing is drawn outside them.
 */
fun buildTimelineSegments(daySlots: List<Pair<Subject, ClassSlot>>): List<WidgetTimelineSegment> {
    val segments = mutableListOf<WidgetTimelineSegment>()
    for (cluster in groupSlotsIntoClusters(daySlots)) {
        // Keep each free interval smaller than a launcher viewport. A single tall RemoteViews
        // item can otherwise fill the entire list and exceed Glance's child limit.
        var cursor = segments.lastOrNull()?.endTime ?: cluster.startTime
        while (cursor < cluster.startTime) {
            val minutes = Duration.between(cursor, cluster.startTime).toMinutes()
            val end = if (minutes > HALF_HOUR_MINUTES) cursor.plusMinutes(HALF_HOUR_MINUTES) else cluster.startTime
            segments.add(WidgetTimelineSegment.EmptySegment(cursor, end))
            cursor = end
        }
        segments.add(WidgetTimelineSegment.ClusterSegment(cluster))
    }
    return segments
}

internal const val HALF_HOUR_MINUTES = 30L

// Leave room for TextView font padding in addition to the 2 dp vertical insets.
internal enum class WidgetTextLayout(val titleSizeSp: Int, val titleLines: Int, val timeSizeSp: Int) {
    INLINE(12, 1, 0),
    COMPACT(13, 1, 12),
    NORMAL(16, 1, 14),
    WRAPPED(16, 2, 14),
}

private const val VERTICAL_INSETS_DP = 4f
private const val WRAPPED_HEIGHT_SP = 64f
private const val NORMAL_HEIGHT_SP = 44f
private const val COMPACT_HEIGHT_SP = 35f

internal fun widgetTextLayout(heightDp: Float, fontScale: Float): WidgetTextLayout {
    val usableSp = (heightDp - VERTICAL_INSETS_DP) / fontScale
    return when {
        usableSp >= WRAPPED_HEIGHT_SP -> WidgetTextLayout.WRAPPED
        usableSp >= NORMAL_HEIGHT_SP -> WidgetTextLayout.NORMAL
        usableSp >= COMPACT_HEIGHT_SP -> WidgetTextLayout.COMPACT
        else -> WidgetTextLayout.INLINE
    }
}

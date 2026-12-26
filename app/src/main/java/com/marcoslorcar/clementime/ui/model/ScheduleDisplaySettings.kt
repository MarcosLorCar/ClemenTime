package com.marcoslorcar.clementime.ui.model

import com.marcoslorcar.clementime.data.ActiveSlotTimeBounds
import com.marcoslorcar.clementime.data.ClassSlot
import com.marcoslorcar.clementime.data.SettingsRepository
import java.time.LocalTime
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first

internal data class ScheduleDisplaySettings(
    val scrollableTabs: Boolean,
    val showNowLine: Boolean,
    val nowLineStyle: String,
    val highContrast: Boolean,
)

internal fun SettingsRepository.scheduleDisplaySettings() =
    combine(
        scrollableTabsFlow,
        showNowLineFlow,
        nowLineStyleFlow,
        highContrastFlow,
        ::ScheduleDisplaySettings,
    )

internal data class ScheduleHours(val start: LocalTime, val end: LocalTime) {
    /** Expands this range just enough to include every slot in [slots], never shrinking it. */
    fun accommodating(slots: Iterable<ClassSlot>): ScheduleHours {
        var effectiveStart = start
        var effectiveEnd = end
        for (slot in slots) {
            if (slot.startTime.isBefore(effectiveStart)) effectiveStart = slot.startTime
            if (slot.endTime.isAfter(effectiveEnd)) effectiveEnd = slot.endTime
        }
        return if (effectiveStart == start && effectiveEnd == end) {
            this
        } else {
            ScheduleHours(effectiveStart, effectiveEnd)
        }
    }
}

internal fun SettingsRepository.scheduleHours() =
    combine(
        dayStartHourFlow,
        dayStartMinuteFlow,
        dayEndHourFlow,
        dayEndMinuteFlow,
    ) { startHour, startMinute, endHour, endMinute ->
        ScheduleHours(LocalTime.of(startHour, startMinute), LocalTime.of(endHour, endMinute))
    }

/**
 * Fits persisted schedule start and end hours tightly to `[earliestStart, latestEnd]` from [bounds]. Leaves settings
 * unchanged when there are no active visible slots or when the latest end time is not after the earliest start time.
 */
internal suspend fun SettingsRepository.fitScheduleHoursToBounds(bounds: ActiveSlotTimeBounds?) {
    val earliest = bounds?.earliestStart ?: return
    val latest = bounds.latestEnd ?: return
    if (!latest.isAfter(earliest)) return

    val currentStart = LocalTime.of(dayStartHourFlow.first(), dayStartMinuteFlow.first())
    val currentEnd = LocalTime.of(dayEndHourFlow.first(), dayEndMinuteFlow.first())
    if (earliest != currentStart) {
        setDayStartTime(earliest.hour, earliest.minute)
    }
    if (latest != currentEnd) {
        setDayEndTime(latest.hour, latest.minute)
    }
}

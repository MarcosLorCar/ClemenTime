package com.marcoslorcar.clementime.ui.model

import com.marcoslorcar.clementime.data.ClassSlot
import com.marcoslorcar.clementime.data.EntryType
import com.marcoslorcar.clementime.data.SettingsRepository
import com.marcoslorcar.clementime.data.SubjectWithSlots
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import java.time.LocalTime

internal data class ScheduleDisplaySettings(
    val scrollableTabs: Boolean,
    val showNowLine: Boolean,
    val nowLineStyle: String,
    val highContrast: Boolean
)

internal fun SettingsRepository.scheduleDisplaySettings() = combine(
    scrollableTabsFlow,
    showNowLineFlow,
    nowLineStyleFlow,
    highContrastFlow,
    ::ScheduleDisplaySettings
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

internal fun SettingsRepository.scheduleHours() = combine(
    dayStartHourFlow,
    dayStartMinuteFlow,
    dayEndHourFlow,
    dayEndMinuteFlow
) { startHour, startMinute, endHour, endMinute ->
    ScheduleHours(LocalTime.of(startHour, startMinute), LocalTime.of(endHour, endMinute))
}

/**
 * Fits persisted schedule start and end hours tightly to `[minStart, maxEnd]` across all active
 * visible slots in [subjects]. Leaves settings unchanged when there are no active slots.
 */
internal suspend fun SettingsRepository.fitScheduleHoursToSubjects(subjects: List<SubjectWithSlots>) {
    val activeSlots = subjects
        .filter { it.subject.isActive }
        .flatMap { sws ->
            sws.slots.filter { slot ->
                slot.entryType == EntryType.THEORY ||
                    sws.subject.selectedLabGroup == null ||
                    slot.labGroupName == sws.subject.selectedLabGroup
            }
        }
    val earliest = activeSlots.minOfOrNull { it.startTime } ?: return
    val latest = activeSlots.maxOfOrNull { it.endTime } ?: return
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

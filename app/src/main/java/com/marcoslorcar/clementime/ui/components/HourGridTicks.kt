package com.marcoslorcar.clementime.ui.components

import java.time.Duration
import java.time.LocalTime
import java.time.format.DateTimeFormatter

private const val HOUR_GRID_STEP_MINUTES = 30L
private val HOUR_GRID_TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

internal data class HourGridTick(
    val minutesFromStart: Int,
    val label: String,
)

internal fun buildHourGridTicks(
    startTime: LocalTime,
    endTime: LocalTime,
): List<HourGridTick> {
    val ticks = mutableListOf<HourGridTick>()
    var currentTime = startTime
    while (currentTime <= endTime) {
        val minutesFromStart = Duration.between(startTime, currentTime).toMinutes().toInt()
        ticks.add(
            HourGridTick(
                minutesFromStart = minutesFromStart,
                label = currentTime.format(HOUR_GRID_TIME_FORMATTER),
            )
        )
        val nextTime = currentTime.plusMinutes(HOUR_GRID_STEP_MINUTES)
        if (!nextTime.isAfter(currentTime)) break
        currentTime = nextTime
    }
    return ticks
}

package com.marcoslorcar.clementime.ui.components

import com.marcoslorcar.clementime.utils.DAY_END_TIME
import com.marcoslorcar.clementime.utils.DAY_START_TIME
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HourGridTicksTest {
    @Test
    fun defaultDayRangeProducesTwentySevenHalfHourTicks() {
        val ticks = buildHourGridTicks(DAY_START_TIME, DAY_END_TIME)

        assertEquals(27, ticks.size)
        assertEquals(HourGridTick(0, "08:30"), ticks.first())
        assertEquals(HourGridTick(30, "09:00"), ticks[1])
        assertEquals(HourGridTick(780, "21:30"), ticks.last())
    }

    @Test
    fun customBoundsSupportAlignedNonAlignedEqualAndInvertedRanges() {
        assertEquals(
            listOf(
                HourGridTick(0, "08:15"),
                HourGridTick(30, "08:45"),
                HourGridTick(60, "09:15"),
                HourGridTick(90, "09:45"),
            ),
            buildHourGridTicks(LocalTime.of(8, 15), LocalTime.of(10, 0)),
        )

        assertEquals(
            listOf(HourGridTick(0, "12:00")),
            buildHourGridTicks(LocalTime.of(12, 0), LocalTime.of(12, 0)),
        )

        assertTrue(buildHourGridTicks(LocalTime.of(22, 0), LocalTime.of(8, 0)).isEmpty())
    }

    @Test
    fun midnightWrapGuardStopsBeforeWrappingToNextDay() {
        assertEquals(
            listOf(
                HourGridTick(0, "22:30"),
                HourGridTick(30, "23:00"),
                HourGridTick(60, "23:30"),
            ),
            buildHourGridTicks(LocalTime.of(22, 30), LocalTime.of(23, 59)),
        )

        assertEquals(
            listOf(HourGridTick(0, "23:45")),
            buildHourGridTicks(LocalTime.of(23, 45), LocalTime.MAX),
        )
    }
}

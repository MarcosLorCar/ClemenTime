package com.marcoslorcar.clementime.ui.widget

import java.time.LocalDate
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ScheduleWidgetUtilsTest {

    @Before
    fun setUp() {
        ScheduleWidgetUtils.resetForTesting()
    }

    @After
    fun tearDown() {
        ScheduleWidgetUtils.resetForTesting()
    }

    @Test
    fun defaultDispatcher_isDispatchersIo() {
        assertSame(Dispatchers.IO, ScheduleWidgetUtils.ioDispatcher)
        assertNotEquals(Dispatchers.Main, ScheduleWidgetUtils.ioDispatcher)
    }

    @Test
    fun updateWidget_executesOnInjectedBackgroundDispatcherOffCallingThread() = runTest {
        val workerName = "widget-io-test-worker"
        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, workerName)
        }
        val backgroundDispatcher = executor.asCoroutineDispatcher()
        try {
            ScheduleWidgetUtils.setDispatcherForTesting(backgroundDispatcher)
            val callingThread = Thread.currentThread().name
            val updateThread = AtomicReference<String>()
            val alarmThread = AtomicReference<String>()
            val done = CompletableDeferred<Unit>()

            ScheduleWidgetUtils.enqueueRefreshInternal(
                performUpdate = {
                    updateThread.set(Thread.currentThread().name)
                    1
                },
                scheduleAlarm = {
                    alarmThread.set(Thread.currentThread().name)
                    done.complete(Unit)
                },
            )

            done.await()
            assertTrue(updateThread.get().startsWith(workerName))
            assertTrue(alarmThread.get().startsWith(workerName))
            assertNotEquals(callingThread, updateThread.get())
        } finally {
            backgroundDispatcher.close()
            val terminated = executor.awaitTermination(5, TimeUnit.SECONDS)
            if (!terminated) {
                executor.shutdownNow()
            }
            assertTrue("Expected test worker executor to terminate cleanly", terminated)
        }
    }

    @Test
    fun fiveConcurrentUpdates_coalesceIntoAtMostTwoSequentialRunsWithoutOverlap() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        ScheduleWidgetUtils.setDispatcherForTesting(testDispatcher)

        val firstRunStarted = CompletableDeferred<Unit>()
        val releaseFirstRun = CompletableDeferred<Unit>()
        val activeRuns = AtomicInteger(0)
        val maxConcurrentRuns = AtomicInteger(0)
        val totalRuns = AtomicInteger(0)
        val alarmCalls = AtomicInteger(0)

        fun triggerUpdate() {
            ScheduleWidgetUtils.enqueueRefreshInternal(
                performUpdate = {
                    val runNumber = totalRuns.incrementAndGet()
                    val currentActive = activeRuns.incrementAndGet()
                    maxConcurrentRuns.accumulateAndGet(currentActive, ::maxOf)
                    try {
                        if (runNumber == 1) {
                            firstRunStarted.complete(Unit)
                            releaseFirstRun.await()
                        }
                    } finally {
                        activeRuns.decrementAndGet()
                    }
                    1
                },
                scheduleAlarm = { alarmCalls.incrementAndGet() },
            )
        }

        // First call starts the active refresh run.
        triggerUpdate()
        runCurrent()
        assertTrue(firstRunStarted.isCompleted)
        assertEquals(1, activeRuns.get())

        // Four additional concurrent mutations arrive while the first refresh is in flight.
        repeat(4) { triggerUpdate() }
        runCurrent()
        assertEquals(1, activeRuns.get())
        assertEquals(1, totalRuns.get())

        // Releasing the first run allows exactly one trailing sequential refresh.
        releaseFirstRun.complete(Unit)
        advanceUntilIdle()

        assertEquals(0, activeRuns.get())
        assertEquals(1, maxConcurrentRuns.get())
        assertEquals(2, totalRuns.get())
        assertEquals(2, alarmCalls.get())
    }

    @Test
    fun updateWidget_skipsMidnightAlarmWhenNoWidgetsPinned() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        ScheduleWidgetUtils.setDispatcherForTesting(testDispatcher)

        var alarmCalls = 0
        ScheduleWidgetUtils.enqueueRefreshInternal(
            performUpdate = { 0 },
            scheduleAlarm = { alarmCalls++ },
        )
        advanceUntilIdle()
        assertEquals(0, alarmCalls)

        ScheduleWidgetUtils.enqueueRefreshInternal(
            performUpdate = { 2 },
            scheduleAlarm = { alarmCalls++ },
        )
        advanceUntilIdle()
        assertEquals(1, alarmCalls)
    }

    @Test
    fun updateWidgetFromBroadcast_waitsForTrailingRunCoveringBroadcastBeforeFinishing() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        ScheduleWidgetUtils.setDispatcherForTesting(testDispatcher)

        val run1Gate = CompletableDeferred<Unit>()
        val run2Gate = CompletableDeferred<Unit>()
        val runs = AtomicInteger(0)
        var finishCalls = 0

        // Start an unrelated refresh first.
        ScheduleWidgetUtils.enqueueRefreshInternal(
            performUpdate = {
                runs.incrementAndGet()
                run1Gate.await()
                1
            },
            scheduleAlarm = {},
        )
        runCurrent()
        assertEquals(1, runs.get())

        // Broadcast arrives while run 1 is already in flight.
        ScheduleWidgetUtils.enqueueBroadcastRefreshInternal(
            onFinish = { finishCalls++ },
            performUpdate = {
                runs.incrementAndGet()
                run2Gate.await()
                1
            },
            scheduleAlarm = {},
        )
        runCurrent()

        // Completing run 1 must not finish the broadcast PendingResult yet.
        run1Gate.complete(Unit)
        runCurrent()
        assertEquals(0, finishCalls)
        assertEquals(2, runs.get())

        // Completing run 2 finishes the broadcast PendingResult.
        run2Gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(1, finishCalls)
    }

    @Test
    fun updateWidgetFromBroadcast_finishesPendingResultWhenUpdateAllThrowsException() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        ScheduleWidgetUtils.setDispatcherForTesting(testDispatcher)

        var finishCalls = 0
        var alarmCalls = 0
        var caughtException: Exception? = null

        ScheduleWidgetUtils.enqueueBroadcastRefreshInternal(
            onFinish = { finishCalls++ },
            onFailure = { caughtException = it },
            performUpdate = { error("Glance failure") },
            scheduleAlarm = { alarmCalls++ },
        )
        advanceUntilIdle()

        assertTrue(caughtException is IllegalStateException)
        assertEquals(1, finishCalls)
        assertEquals(0, alarmCalls)
    }

    @Test(expected = CancellationException::class)
    fun updateWidgetFromBroadcast_finishesPendingResultAndRethrowsCancellationException() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        ScheduleWidgetUtils.setDispatcherForTesting(testDispatcher)

        var finishCalls = 0
        var failureCalls = 0

        try {
            ScheduleWidgetUtils.executeBroadcastRefresh(
                onFinish = { finishCalls++ },
                onFailure = { failureCalls++ },
                performUpdate = { throw CancellationException("cancelled") },
                scheduleAlarm = {},
            )
        } finally {
            assertEquals(1, finishCalls)
            assertEquals(0, failureCalls)
        }
    }

    @Test
    fun updateWidgetFromBroadcast_recoversStateAfterCancellation() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        ScheduleWidgetUtils.setDispatcherForTesting(testDispatcher)

        var finishCalls = 0
        val cancelledJob =
            ScheduleWidgetUtils.enqueueBroadcastRefreshInternal(
                onFinish = { finishCalls++ },
                performUpdate = { throw CancellationException("cancelled") },
                scheduleAlarm = {},
            )
        advanceUntilIdle()
        assertTrue(cancelledJob.isCancelled)
        assertEquals(1, finishCalls)

        // Verify the single-flight state machine recovered cleanly after cancellation.
        var subsequentRuns = 0
        ScheduleWidgetUtils.enqueueRefreshInternal(
            performUpdate = {
                subsequentRuns++
                1
            },
            scheduleAlarm = {},
        )
        advanceUntilIdle()
        assertEquals(1, subsequentRuns)
    }

    @Test
    fun updateWidgetIfDateChanged_refreshesOnFirstLaunch_skipsSameDay_refreshesOnNewDay() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        ScheduleWidgetUtils.setDispatcherForTesting(testDispatcher)

        var currentDate = LocalDate.of(2026, 9, 13)
        ScheduleWidgetUtils.todayProvider = { currentDate }

        var refreshCount = 0
        var alarmCount = 0

        // First launch on 2026-09-13 triggers a background refresh.
        val firstTriggered =
            ScheduleWidgetUtils.enqueueRefreshIfDateChangedInternal(
                performUpdate = {
                    refreshCount++
                    1
                },
                scheduleAlarm = { alarmCount++ },
            )
        advanceUntilIdle()
        assertTrue(firstTriggered)
        assertEquals(1, refreshCount)
        assertEquals(1, alarmCount)

        // Subsequent same-day foreground resumes skip the refresh entirely.
        val secondTriggered =
            ScheduleWidgetUtils.enqueueRefreshIfDateChangedInternal(
                performUpdate = {
                    refreshCount++
                    1
                },
                scheduleAlarm = { alarmCount++ },
            )
        val thirdTriggered =
            ScheduleWidgetUtils.enqueueRefreshIfDateChangedInternal(
                performUpdate = {
                    refreshCount++
                    1
                },
                scheduleAlarm = { alarmCount++ },
            )
        advanceUntilIdle()
        assertFalse(secondTriggered)
        assertFalse(thirdTriggered)
        assertEquals(1, refreshCount)
        assertEquals(1, alarmCount)

        // Day rollover triggers a new refresh.
        currentDate = LocalDate.of(2026, 9, 14)
        val nextDayTriggered =
            ScheduleWidgetUtils.enqueueRefreshIfDateChangedInternal(
                performUpdate = {
                    refreshCount++
                    1
                },
                scheduleAlarm = { alarmCount++ },
            )
        advanceUntilIdle()
        assertTrue(nextDayTriggered)
        assertEquals(2, refreshCount)
        assertEquals(2, alarmCount)
    }

    @Test
    fun updateWidgetIfDateChanged_retriesAfterFailedRefresh() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        ScheduleWidgetUtils.setDispatcherForTesting(testDispatcher)

        ScheduleWidgetUtils.todayProvider = { LocalDate.of(2026, 9, 13) }
        var attempts = 0

        val firstTriggered =
            ScheduleWidgetUtils.enqueueRefreshIfDateChangedInternal(
                onFailure = {},
                performUpdate = {
                    attempts++
                    error("Transient error")
                },
                scheduleAlarm = {},
            )
        advanceUntilIdle()
        assertTrue(firstTriggered)
        assertEquals(1, attempts)

        // Because the first refresh failed, a same-day resume should retry.
        val retryTriggered =
            ScheduleWidgetUtils.enqueueRefreshIfDateChangedInternal(
                performUpdate = {
                    attempts++
                    1
                },
                scheduleAlarm = {},
            )
        advanceUntilIdle()
        assertTrue(retryTriggered)
        assertEquals(2, attempts)
    }

    @Test
    fun midnightAlarmMethods_returnSafelyWhenContextIsNull() {
        ScheduleWidgetUtils.scheduleMidnightAlarm(null)
        ScheduleWidgetUtils.cancelMidnightAlarm(null)
    }
}

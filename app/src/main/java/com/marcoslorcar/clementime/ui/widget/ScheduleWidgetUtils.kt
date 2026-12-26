package com.marcoslorcar.clementime.ui.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import java.time.LocalDate
import java.time.ZonedDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

object ScheduleWidgetUtils {
    private const val TAG = "ScheduleWidgetUtils"
    const val MIDNIGHT_ALARM_REQUEST_CODE = 1001

    private class WidgetRefreshScope(val dispatcher: CoroutineDispatcher = Dispatchers.IO) {
        val scope: CoroutineScope = CoroutineScope(SupervisorJob() + dispatcher)
    }

    private class RefreshRequest(
        val performUpdate: suspend () -> Int,
        val scheduleAlarm: () -> Unit,
        val onFailure: (Exception) -> Unit,
        val requestDate: LocalDate,
    )

    private val stateLock = Any()

    @Volatile private var refreshScope = WidgetRefreshScope()

    internal val ioDispatcher: CoroutineDispatcher
        get() = refreshScope.dispatcher

    @Volatile internal var todayProvider: () -> LocalDate = { LocalDate.now() }

    private var isRefreshing = false
    private var hasPendingRefresh = false
    private var pendingRequest: RefreshRequest? = null
    private val activeRunWaiters = mutableListOf<CompletableDeferred<Unit>>()
    private val pendingRunWaiters = mutableListOf<CompletableDeferred<Unit>>()
    private var lastRefreshedDate: LocalDate? = null
    private var inFlightDate: LocalDate? = null

    internal fun setDispatcherForTesting(dispatcher: CoroutineDispatcher) {
        synchronized(stateLock) {
            refreshScope = WidgetRefreshScope(dispatcher)
        }
    }

    internal fun resetForTesting() {
        synchronized(stateLock) {
            refreshScope = WidgetRefreshScope()
            todayProvider = { LocalDate.now() }
            isRefreshing = false
            hasPendingRefresh = false
            pendingRequest = null
            activeRunWaiters.clear()
            pendingRunWaiters.clear()
            lastRefreshedDate = null
            inFlightDate = null
        }
    }

    internal suspend fun runSafely(
        onFailure: (Exception) -> Unit = { Log.w(TAG, "Widget update failed", it) },
        action: suspend () -> Unit,
    ) {
        try {
            action()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onFailure(e)
        }
    }

    fun updateWidget(context: Context?) {
        if (context == null) return
        val appContext = context.applicationContext ?: context
        enqueueRefreshInternal(
            performUpdate = { ScheduleWidget().updateAll(appContext) },
            scheduleAlarm = { scheduleMidnightAlarm(appContext) },
        )
    }

    fun updateWidgetIfDateChanged(context: Context?) {
        if (context == null) return
        val appContext = context.applicationContext ?: context
        enqueueRefreshIfDateChangedInternal(
            performUpdate = { ScheduleWidget().updateAll(appContext) },
            scheduleAlarm = { scheduleMidnightAlarm(appContext) },
        )
    }

    fun updateWidgetFromBroadcast(context: Context, pendingResult: BroadcastReceiver.PendingResult? = null) {
        val appContext = context.applicationContext ?: context
        enqueueBroadcastRefreshInternal(
            onFinish = { finishPendingResult(pendingResult) },
            performUpdate = { ScheduleWidget().updateAll(appContext) },
            scheduleAlarm = { scheduleMidnightAlarm(appContext) },
        )
    }

    internal fun enqueueRefreshIfDateChangedInternal(
        onFailure: (Exception) -> Unit = { Log.w(TAG, "Widget update failed", it) },
        performUpdate: suspend () -> Int,
        scheduleAlarm: () -> Unit,
    ): Boolean {
        val today = todayProvider()
        val request =
            RefreshRequest(
                performUpdate = performUpdate,
                scheduleAlarm = scheduleAlarm,
                onFailure = onFailure,
                requestDate = today,
            )
        val shouldStart =
            synchronized(stateLock) {
                if (lastRefreshedDate == today || (isRefreshing && inFlightDate == today)) {
                    return false
                }
                if (isRefreshing) {
                    hasPendingRefresh = true
                    pendingRequest = request
                    false
                } else {
                    isRefreshing = true
                    inFlightDate = today
                    true
                }
            }
        if (shouldStart) {
            launchSingleFlightLoop(request)
        }
        return true
    }

    internal fun enqueueRefreshInternal(
        onFailure: (Exception) -> Unit = { Log.w(TAG, "Widget update failed", it) },
        performUpdate: suspend () -> Int,
        scheduleAlarm: () -> Unit,
    ) {
        enqueueRefreshWithWaiter(
            waiter = null,
            onFailure = onFailure,
            performUpdate = performUpdate,
            scheduleAlarm = scheduleAlarm,
        )
    }

    internal fun enqueueBroadcastRefreshInternal(
        onFinish: () -> Unit,
        onFailure: (Exception) -> Unit = { Log.w(TAG, "Widget update failed", it) },
        performUpdate: suspend () -> Int,
        scheduleAlarm: () -> Unit,
    ): Job {
        return refreshScope.scope.launch {
            executeBroadcastRefresh(
                onFinish = onFinish,
                onFailure = onFailure,
                performUpdate = performUpdate,
                scheduleAlarm = scheduleAlarm,
            )
        }
    }

    internal suspend fun executeBroadcastRefresh(
        onFinish: () -> Unit,
        onFailure: (Exception) -> Unit = { Log.w(TAG, "Widget update failed", it) },
        performUpdate: suspend () -> Int,
        scheduleAlarm: () -> Unit,
    ) {
        try {
            val waiter = CompletableDeferred<Unit>()
            enqueueRefreshWithWaiter(
                waiter = waiter,
                onFailure = onFailure,
                performUpdate = performUpdate,
                scheduleAlarm = scheduleAlarm,
            )
            waiter.await()
        } finally {
            onFinish()
        }
    }

    private fun enqueueRefreshWithWaiter(
        waiter: CompletableDeferred<Unit>?,
        onFailure: (Exception) -> Unit,
        performUpdate: suspend () -> Int,
        scheduleAlarm: () -> Unit,
    ) {
        val request =
            RefreshRequest(
                performUpdate = performUpdate,
                scheduleAlarm = scheduleAlarm,
                onFailure = onFailure,
                requestDate = todayProvider(),
            )
        val shouldStart =
            synchronized(stateLock) {
                if (isRefreshing) {
                    hasPendingRefresh = true
                    pendingRequest = request
                    if (waiter != null) {
                        pendingRunWaiters.add(waiter)
                    }
                    false
                } else {
                    isRefreshing = true
                    inFlightDate = request.requestDate
                    if (waiter != null) {
                        activeRunWaiters.add(waiter)
                    }
                    true
                }
            }
        if (shouldStart) {
            launchSingleFlightLoop(request)
        }
    }

    private fun launchSingleFlightLoop(initialRequest: RefreshRequest) {
        refreshScope.scope.launch {
            var currentRequest = initialRequest
            var completedNormally = false
            try {
                while (true) {
                    var succeeded = false
                    runSafely(onFailure = currentRequest.onFailure) {
                        val pinnedWidgetCount = currentRequest.performUpdate()
                        if (pinnedWidgetCount > 0) {
                            currentRequest.scheduleAlarm()
                        }
                        succeeded = true
                    }

                    var completedWaiters: List<CompletableDeferred<Unit>> = emptyList()
                    var nextRequest: RefreshRequest? = null
                    synchronized(stateLock) {
                        if (succeeded) {
                            lastRefreshedDate = currentRequest.requestDate
                        }
                        completedWaiters = activeRunWaiters.toList()
                        activeRunWaiters.clear()
                        val queued = pendingRequest
                        if (hasPendingRefresh && queued != null) {
                            hasPendingRefresh = false
                            pendingRequest = null
                            nextRequest = queued
                            activeRunWaiters.addAll(pendingRunWaiters)
                            pendingRunWaiters.clear()
                            inFlightDate = queued.requestDate
                        } else {
                            isRefreshing = false
                            inFlightDate = null
                            completedNormally = true
                        }
                    }

                    completedWaiters.forEach { it.complete(Unit) }
                    currentRequest = nextRequest ?: break
                }
            } finally {
                if (!completedNormally) {
                    val remainingWaiters =
                        synchronized(stateLock) {
                            val all = activeRunWaiters + pendingRunWaiters
                            activeRunWaiters.clear()
                            pendingRunWaiters.clear()
                            hasPendingRefresh = false
                            pendingRequest = null
                            isRefreshing = false
                            inFlightDate = null
                            all
                        }
                    remainingWaiters.forEach { it.cancel() }
                }
            }
        }
    }

    private fun finishPendingResult(pendingResult: BroadcastReceiver.PendingResult?) {
        try {
            pendingResult?.finish()
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Failed to finish broadcast pendingResult", e)
        }
    }

    fun calculateNextMidnightMillis(now: ZonedDateTime = ZonedDateTime.now()): Long {
        val nextMidnight = now.toLocalDate().plusDays(1).atStartOfDay(now.zone)
        // Add 1 second so that LocalDate.now() inside the receiver is guaranteed to be the new day
        return nextMidnight.toInstant().toEpochMilli() + 1000L
    }

    fun scheduleMidnightAlarm(context: Context?) {
        if (context == null) return
        try {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val intent =
                Intent(context, ScheduleWidgetReceiver::class.java).apply {
                    action = ScheduleWidgetReceiver.ACTION_MIDNIGHT_UPDATE
                }
            val pendingIntent =
                PendingIntent.getBroadcast(
                    context,
                    MIDNIGHT_ALARM_REQUEST_CODE,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            val triggerMillis = calculateNextMidnightMillis()
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC, triggerMillis, pendingIntent)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to schedule widget midnight alarm", e)
        }
    }

    fun cancelMidnightAlarm(context: Context?) {
        if (context == null) return
        try {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val intent =
                Intent(context, ScheduleWidgetReceiver::class.java).apply {
                    action = ScheduleWidgetReceiver.ACTION_MIDNIGHT_UPDATE
                }
            val pendingIntent =
                PendingIntent.getBroadcast(
                    context,
                    MIDNIGHT_ALARM_REQUEST_CODE,
                    intent,
                    PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
                )
            if (pendingIntent != null) {
                alarmManager.cancel(pendingIntent)
                pendingIntent.cancel()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to cancel widget midnight alarm", e)
        }
    }
}

package com.marcoslorcar.clementime.worker

import com.marcoslorcar.clementime.data.SyncMode
import com.marcoslorcar.clementime.testing.inMemorySettingsRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FcmTopicManagerTest {

    @Test
    fun topicFor_matchesPythonSanitizationAndReturnsNullOnBlankIds() {
        assertEquals("sched_uclm_esi", FcmTopicManager.topicFor("uclm", "esi"))
        assertEquals("sched_u_c_l_m_e_s_i", FcmTopicManager.topicFor("u.c.l.m", "e.s.i"))
        assertEquals("sched_upm_etsiinf", FcmTopicManager.topicFor("upm", "etsiinf", "sched_UPM ETSiInf"))
        assertEquals("sched_upm_etsiinf", FcmTopicManager.topicFor("upm", "etsiinf", "SCHED_upm.etsiinf"))
        assertNull(FcmTopicManager.topicFor("", "esi"))
        assertNull(FcmTopicManager.topicFor("uclm", "   "))
        assertNull(FcmTopicManager.topicFor("", "", "sched_"))
    }

    @Test
    fun syncRegistration_cancelsPeriodicWorkOnlyAfterAsyncSuccess() = runTest {
        val settings = inMemorySettingsRepository {
            setSyncMode(SyncMode.ONLINE)
            setSelectedFaculty("uclm", "esi")
        }
        var capturedOnSuccess: (() -> Unit)? = null
        var cancelCount = 0
        var ensureCount = 0

        FcmTopicManager.syncRegistrationInternal(
            settingsRepository = settings,
            isGmsAvailable = { true },
            onUnsubscribe = {},
            onSetAutoInitEnabled = {},
            onSubscribe = { _, onSuccess, _ -> capturedOnSuccess = onSuccess },
            onEnsurePeriodicFallback = { ensureCount++ },
            onCancelPeriodicFallback = { cancelCount++ },
            callbackScope = this,
            onLogWarning = { _, _ -> },
        )

        // Before subscribeToTopic completes, periodic fallback must NOT be canceled yet.
        assertEquals(0, cancelCount)
        assertEquals(0, ensureCount)
        assertNull(settings.subscribedFcmTopicFlow.first())

        capturedOnSuccess?.invoke()
        advanceUntilIdle()

        assertEquals(1, cancelCount)
        assertEquals(0, ensureCount)
        assertEquals("sched_uclm_esi", settings.subscribedFcmTopicFlow.first())
    }

    @Test
    fun syncRegistration_schedulesPeriodicFallbackOnAsyncFailureEvenWhenGmsAvailable() = runTest {
        val settings = inMemorySettingsRepository {
            setSyncMode(SyncMode.ONLINE)
            setSelectedFaculty("uclm", "esi")
        }
        var capturedOnFailure: ((Throwable?) -> Unit)? = null
        var cancelCount = 0
        var ensureCount = 0

        FcmTopicManager.syncRegistrationInternal(
            settingsRepository = settings,
            isGmsAvailable = { true },
            onUnsubscribe = {},
            onSetAutoInitEnabled = {},
            onSubscribe = { _, _, onFailure -> capturedOnFailure = onFailure },
            onEnsurePeriodicFallback = { ensureCount++ },
            onCancelPeriodicFallback = { cancelCount++ },
            callbackScope = this,
            onLogWarning = { _, _ -> },
        )

        capturedOnFailure?.invoke(IllegalStateException("Transient FIS error"))
        advanceUntilIdle()

        assertEquals(0, cancelCount)
        assertEquals(1, ensureCount)
        assertNull(settings.subscribedFcmTopicFlow.first())
    }

    @Test
    fun syncRegistration_schedulesPeriodicFallbackWhenSubscribeThrowsSynchronously() = runTest {
        val settings = inMemorySettingsRepository {
            setSyncMode(SyncMode.ONLINE)
            setSelectedFaculty("uclm", "esi")
        }
        var cancelCount = 0
        var ensureCount = 0

        FcmTopicManager.syncRegistrationInternal(
            settingsRepository = settings,
            isGmsAvailable = { true },
            onUnsubscribe = {},
            onSetAutoInitEnabled = {},
            onSubscribe = { _, _, _ -> throw IllegalStateException("FirebaseApp not initialized") },
            onEnsurePeriodicFallback = { ensureCount++ },
            onCancelPeriodicFallback = { cancelCount++ },
            callbackScope = this,
            onLogWarning = { _, _ -> },
        )

        assertEquals(0, cancelCount)
        assertEquals(1, ensureCount)
    }

    @Test
    fun syncRegistration_offlineModeUnsubscribesDisablesAutoInitAndCancelsPeriodic() = runTest {
        val settings = inMemorySettingsRepository {
            setSyncMode(SyncMode.OFFLINE)
            setSelectedFaculty("uclm", "esi")
            setSubscribedFcmTopic("sched_uclm_esi")
        }
        val unsubscribed = mutableListOf<String>()
        var autoInitValue: Boolean? = null
        var cancelCount = 0
        var subscribeCalled = false

        FcmTopicManager.syncRegistrationInternal(
            settingsRepository = settings,
            isGmsAvailable = { true },
            onUnsubscribe = { unsubscribed.add(it) },
            onSetAutoInitEnabled = { autoInitValue = it },
            onSubscribe = { _, _, _ -> subscribeCalled = true },
            onEnsurePeriodicFallback = {},
            onCancelPeriodicFallback = { cancelCount++ },
            callbackScope = this,
            onLogWarning = { _, _ -> },
        )

        assertEquals(listOf("sched_uclm_esi"), unsubscribed)
        assertEquals(false, autoInitValue)
        assertFalse(subscribeCalled)
        assertEquals(1, cancelCount)
        assertNull(settings.subscribedFcmTopicFlow.first())
    }

    @Test
    fun syncRegistration_withoutGmsSchedulesPeriodicFallbackWithoutFirebase() = runTest {
        val settings = inMemorySettingsRepository {
            setSyncMode(SyncMode.ONLINE)
            setSelectedFaculty("uclm", "esi")
        }
        var ensureCount = 0
        var subscribeCalled = false

        FcmTopicManager.syncRegistrationInternal(
            settingsRepository = settings,
            isGmsAvailable = { false },
            onUnsubscribe = {},
            onSetAutoInitEnabled = {},
            onSubscribe = { _, _, _ -> subscribeCalled = true },
            onEnsurePeriodicFallback = { ensureCount++ },
            onCancelPeriodicFallback = {},
            callbackScope = this,
            onLogWarning = { _, _ -> },
        )

        assertFalse(subscribeCalled)
        assertEquals(1, ensureCount)
        assertTrue(settings.subscribedFcmTopicFlow.first().isNullOrBlank())
    }

    @Test
    fun syncRegistration_dispatchesCancelPeriodicFallbackThroughCallbackScope() = runTest {
        val settings = inMemorySettingsRepository {
            setSyncMode(SyncMode.ONLINE)
            setSelectedFaculty("uclm", "esi")
        }
        var capturedOnSuccess: (() -> Unit)? = null
        var cancelCount = 0

        FcmTopicManager.syncRegistrationInternal(
            settingsRepository = settings,
            isGmsAvailable = { true },
            onUnsubscribe = {},
            onSetAutoInitEnabled = {},
            onSubscribe = { _, onSuccess, _ -> capturedOnSuccess = onSuccess },
            onEnsurePeriodicFallback = {},
            onCancelPeriodicFallback = { cancelCount++ },
            callbackScope = this,
            onLogWarning = { _, _ -> },
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )

        capturedOnSuccess?.invoke()
        // Must not run synchronously on the callback caller thread; wait for callbackScope dispatch.
        assertEquals(0, cancelCount)
        assertNull(settings.subscribedFcmTopicFlow.first())

        advanceUntilIdle()

        assertEquals(1, cancelCount)
        assertEquals("sched_uclm_esi", settings.subscribedFcmTopicFlow.first())
    }

    @Test
    fun syncRegistration_dispatchesEnsurePeriodicFallbackThroughCallbackScope() = runTest {
        val settings = inMemorySettingsRepository {
            setSyncMode(SyncMode.ONLINE)
            setSelectedFaculty("uclm", "esi")
        }
        var capturedOnFailure: ((Throwable?) -> Unit)? = null
        var ensureCount = 0

        FcmTopicManager.syncRegistrationInternal(
            settingsRepository = settings,
            isGmsAvailable = { true },
            onUnsubscribe = {},
            onSetAutoInitEnabled = {},
            onSubscribe = { _, _, onFailure -> capturedOnFailure = onFailure },
            onEnsurePeriodicFallback = { ensureCount++ },
            onCancelPeriodicFallback = {},
            callbackScope = this,
            onLogWarning = { _, _ -> },
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )

        capturedOnFailure?.invoke(IllegalStateException("Transient FIS error"))
        // Must not run synchronously on the callback caller thread; wait for callbackScope dispatch.
        assertEquals(0, ensureCount)

        advanceUntilIdle()

        assertEquals(1, ensureCount)
    }

    @Test
    fun syncRegistration_persistsSubscribedTopicWhenCancelPeriodicFallbackThrows() = runTest {
        val settings = inMemorySettingsRepository {
            setSyncMode(SyncMode.ONLINE)
            setSelectedFaculty("uclm", "esi")
        }
        var capturedOnSuccess: (() -> Unit)? = null
        val loggedWarnings = mutableListOf<Pair<String, Throwable?>>()

        FcmTopicManager.syncRegistrationInternal(
            settingsRepository = settings,
            isGmsAvailable = { true },
            onUnsubscribe = {},
            onSetAutoInitEnabled = {},
            onSubscribe = { _, onSuccess, _ -> capturedOnSuccess = onSuccess },
            onEnsurePeriodicFallback = {},
            onCancelPeriodicFallback = { throw IllegalStateException("WorkManager unavailable") },
            callbackScope = this,
            onLogWarning = { msg, err -> loggedWarnings.add(msg to err) },
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )

        capturedOnSuccess?.invoke()
        advanceUntilIdle()

        assertEquals(1, loggedWarnings.size)
        assertTrue(loggedWarnings.single().second is IllegalStateException)
        assertEquals("sched_uclm_esi", settings.subscribedFcmTopicFlow.first())
    }

    @Test
    fun syncRegistration_logsWarningWhenEnsurePeriodicFallbackThrowsInCallbackScope() = runTest {
        val settings = inMemorySettingsRepository {
            setSyncMode(SyncMode.ONLINE)
            setSelectedFaculty("uclm", "esi")
        }
        var capturedOnFailure: ((Throwable?) -> Unit)? = null
        val loggedWarnings = mutableListOf<Pair<String, Throwable?>>()

        FcmTopicManager.syncRegistrationInternal(
            settingsRepository = settings,
            isGmsAvailable = { true },
            onUnsubscribe = {},
            onSetAutoInitEnabled = {},
            onSubscribe = { _, _, onFailure -> capturedOnFailure = onFailure },
            onEnsurePeriodicFallback = { throw IllegalStateException("WorkManager unavailable") },
            onCancelPeriodicFallback = {},
            callbackScope = this,
            onLogWarning = { msg, err -> loggedWarnings.add(msg to err) },
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )

        capturedOnFailure?.invoke(null)
        advanceUntilIdle()

        assertEquals(1, loggedWarnings.size)
        assertTrue(loggedWarnings.single().second is IllegalStateException)
    }
}

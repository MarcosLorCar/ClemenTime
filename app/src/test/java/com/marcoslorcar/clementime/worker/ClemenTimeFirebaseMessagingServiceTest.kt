package com.marcoslorcar.clementime.worker

import com.marcoslorcar.clementime.data.SettingsRepository
import com.marcoslorcar.clementime.data.Subject
import com.marcoslorcar.clementime.data.SubjectWithSlots
import com.marcoslorcar.clementime.data.SyncMode
import com.marcoslorcar.clementime.testing.FakeScheduleDao
import com.marcoslorcar.clementime.testing.InMemoryPreferences
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClemenTimeFirebaseMessagingServiceTest {

    @Test
    fun shouldEnqueueSync_usesActiveSemestersQueryWithoutLoadingFullSubjects() = runTest {
        val dao =
            FakeScheduleDao(
                listOf(
                    SubjectWithSlots(
                        Subject(1L, "S1", "Active Sem 1", 0, isActive = true, semester = 1),
                        emptyList(),
                    ),
                    SubjectWithSlots(
                        Subject(2L, "S2", "Inactive Sem 2", 0, isActive = false, semester = 2),
                        emptyList(),
                    ),
                )
            )
        val settings =
            SettingsRepository(InMemoryPreferences()).apply {
                setLastKnownScheduleHash(1, "hash-1-old")
                setLastKnownScheduleHash(2, "hash-2-old")
            }

        val shouldSync =
            ClemenTimeFirebaseMessagingService.shouldEnqueueSync(
                data = mapOf("hash_1c" to "hash-1-new", "hash_2c" to "hash-2-old"),
                scheduleDao = dao,
                settingsRepository = settings,
            )

        assertTrue(shouldSync)
        assertEquals(0, dao.getAllSubjectsWithSlotsCalls)
        assertEquals(1, dao.getActiveSemestersCalls)
    }

    @Test
    fun shouldEnqueueSync_ignoresChangesForInactiveSemesters() = runTest {
        val dao =
            FakeScheduleDao(
                listOf(
                    SubjectWithSlots(
                        Subject(1L, "S1", "Active Sem 1", 0, isActive = true, semester = 1),
                        emptyList(),
                    ),
                    SubjectWithSlots(
                        Subject(2L, "S2", "Inactive Sem 2", 0, isActive = false, semester = 2),
                        emptyList(),
                    ),
                )
            )
        val settings =
            SettingsRepository(InMemoryPreferences()).apply {
                setLastKnownScheduleHash(1, "hash-1-same")
                setLastKnownScheduleHash(2, "hash-2-old")
            }

        val shouldSync =
            ClemenTimeFirebaseMessagingService.shouldEnqueueSync(
                data = mapOf("hash_1c" to "hash-1-same", "hash_2c" to "hash-2-new"),
                scheduleDao = dao,
                settingsRepository = settings,
            )

        assertFalse(shouldSync)
        assertEquals(0, dao.getAllSubjectsWithSlotsCalls)
        assertEquals(1, dao.getActiveSemestersCalls)
    }

    @Test
    fun shouldEnqueueSync_returnsFalseWhenOfflineWithoutQueryingDao() = runTest {
        val dao =
            FakeScheduleDao(
                listOf(
                    SubjectWithSlots(
                        Subject(1L, "S1", "Active Sem 1", 0, isActive = true, semester = 1),
                        emptyList(),
                    )
                )
            )
        val settings =
            SettingsRepository(InMemoryPreferences()).apply {
                setSyncMode(SyncMode.OFFLINE)
            }

        val shouldSync =
            ClemenTimeFirebaseMessagingService.shouldEnqueueSync(
                data = mapOf("hash_1c" to "new-hash"),
                scheduleDao = dao,
                settingsRepository = settings,
            )

        assertFalse(shouldSync)
        assertEquals(0, dao.getAllSubjectsWithSlotsCalls)
        assertEquals(0, dao.getActiveSemestersCalls)
    }

    @Test
    fun shouldEnqueueSync_shortCircuitsOnChangedExamHashWithoutQueryingDao() = runTest {
        val dao = FakeScheduleDao()
        val settings =
            SettingsRepository(InMemoryPreferences()).apply {
                setLastKnownExamsHash("exams-old")
            }

        val shouldSync =
            ClemenTimeFirebaseMessagingService.shouldEnqueueSync(
                data = mapOf("hash_exams" to "exams-new"),
                scheduleDao = dao,
                settingsRepository = settings,
            )

        assertTrue(shouldSync)
        assertEquals(0, dao.getAllSubjectsWithSlotsCalls)
        assertEquals(0, dao.getActiveSemestersCalls)
    }
}

package com.marcoslorcar.clementime.data

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.DayOfWeek
import java.time.LocalTime
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class ScheduleDaoBatchBenchmarkTest {

    private fun buildEntries(
        subjectCount: Int = 25,
        slotsPerSubject: Int = 5
    ): List<Pair<Subject, List<ClassSlot>>> = (1..subjectCount).map { subjectIndex ->
        val subject = Subject(
            id = 0L,
            code = "SUBJ%02d".format(subjectIndex),
            name = "Subject %02d".format(subjectIndex),
            color = Subject.PRESET_COLORS[subjectIndex % Subject.PRESET_COLORS.size],
            courseGroup = "1A",
            isActive = true,
            semester = 1
        )
        val slots = (0 until slotsPerSubject).map { slotIndex ->
            val startHour = 8 + (slotIndex * 2)
            ClassSlot(
                id = 0L,
                subjectId = 0L,
                dayOfWeek = DayOfWeek.of((slotIndex % 5) + 1),
                startTime = LocalTime.of(startHour, 0),
                endTime = LocalTime.of(startHour + 1, 30),
                classroom = "A${subjectIndex}.${slotIndex}",
                labGroupName = if (slotIndex == slotsPerSubject - 1) "L1" else null,
                entryType = if (slotIndex == slotsPerSubject - 1) EntryType.LAB else EntryType.THEORY,
                professor = "Prof $subjectIndex"
            )
        }
        subject to slots
    }

    private fun normalizeRows(rows: List<SubjectWithSlots>): List<Pair<Subject, List<ClassSlot>>> =
        rows.sortedBy { it.subject.code }.map { sws ->
            sws.subject.copy(id = 0L) to sws.slots
                .map { it.copy(id = 0L, subjectId = 0L) }
                .sortedWith(compareBy(ClassSlot::dayOfWeek, ClassSlot::startTime, ClassSlot::entryType))
        }

    @Test
    fun batchedUpsert_emitsOnce_matchesPerSubjectRows_andIsFasterThanPerSubject() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val perSubjectDbName = "schedule_dao_per_subject_bench.db"
        val batchedDbName = "schedule_dao_batched_bench.db"
        context.deleteDatabase(perSubjectDbName)
        context.deleteDatabase(batchedDbName)

        val perSubjectDb = Room.databaseBuilder(context, AppDatabase::class.java, perSubjectDbName).build()
        val batchedDb = Room.databaseBuilder(context, AppDatabase::class.java, batchedDbName).build()

        try {
            val entries = buildEntries(subjectCount = 25, slotsPerSubject = 5)

            // Before: per-subject transactions
            val perSubjectDao = perSubjectDb.scheduleDao()
            val perSubjectInitial = CompletableDeferred<Unit>()
            val perSubjectComplete = CompletableDeferred<List<SubjectWithSlots>>()
            val perSubjectEmissions = AtomicInteger(0)
            val perSubjectCollector = launch(Dispatchers.IO) {
                perSubjectDao.getAllSubjectsWithSlots().collect { rows ->
                    if (!perSubjectInitial.isCompleted) {
                        perSubjectInitial.complete(Unit)
                    } else {
                        perSubjectEmissions.incrementAndGet()
                        if (rows.size == entries.size && !perSubjectComplete.isCompleted) {
                            perSubjectComplete.complete(rows)
                        }
                    }
                }
            }
            withTimeout(5_000) { perSubjectInitial.await() }
            val perSubjectStartNs = System.nanoTime()
            entries.forEach { (subject, slots) ->
                perSubjectDao.upsertSubjectWithSlots(subject, slots)
            }
            val perSubjectDurationNs = System.nanoTime() - perSubjectStartNs
            val perSubjectRows = withTimeout(5_000) { perSubjectComplete.await() }
            perSubjectCollector.cancel()

            // After: single batched @Transaction
            val batchedDao = batchedDb.scheduleDao()
            val batchedInitial = CompletableDeferred<Unit>()
            val batchedComplete = CompletableDeferred<List<SubjectWithSlots>>()
            val batchedEmissions = AtomicInteger(0)
            val batchedCollector = launch(Dispatchers.IO) {
                batchedDao.getAllSubjectsWithSlots().collect { rows ->
                    if (!batchedInitial.isCompleted) {
                        batchedInitial.complete(Unit)
                    } else {
                        batchedEmissions.incrementAndGet()
                        if (rows.size == entries.size && !batchedComplete.isCompleted) {
                            batchedComplete.complete(rows)
                        }
                    }
                }
            }
            withTimeout(5_000) { batchedInitial.await() }
            val batchedStartNs = System.nanoTime()
            batchedDao.upsertSubjectsWithSlots(entries)
            val batchedDurationNs = System.nanoTime() - batchedStartNs
            val batchedRows = withTimeout(5_000) { batchedComplete.await() }
            batchedCollector.cancel()

            assertEquals("Batched upsert should trigger exactly 1 Flow emission", 1, batchedEmissions.get())
            assertTrue(
                "Per-subject upserts (${perSubjectEmissions.get()} emissions) should emit more than batched (${batchedEmissions.get()})",
                perSubjectEmissions.get() > batchedEmissions.get()
            )
            assertTrue(
                "Batched write (${batchedDurationNs / 1_000_000.0} ms) should be faster than per-subject (${perSubjectDurationNs / 1_000_000.0} ms)",
                batchedDurationNs < perSubjectDurationNs
            )
            assertEquals(25, batchedRows.size)
            assertEquals(125, batchedRows.sumOf { it.slots.size })
            assertEquals(normalizeRows(perSubjectRows), normalizeRows(batchedRows))
        } finally {
            perSubjectDb.close()
            batchedDb.close()
            context.deleteDatabase(perSubjectDbName)
            context.deleteDatabase(batchedDbName)
        }
    }

    @Test
    fun applySubjectSlotUpdates_updatesAndDeactivatesAtomicallyWithSingleEmission() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val dao = db.scheduleDao()
            dao.upsertSubjectsWithSlots(buildEntries(subjectCount = 5, slotsPerSubject = 2))

            val initialLoaded = CompletableDeferred<List<SubjectWithSlots>>()
            val batchUpdated = CompletableDeferred<List<SubjectWithSlots>>()
            val postUpdateEmissions = AtomicInteger(0)

            val collector = launch(Dispatchers.IO) {
                dao.getAllSubjectsWithSlots().collect { rows ->
                    if (!initialLoaded.isCompleted) {
                        if (rows.size == 5) {
                            initialLoaded.complete(rows)
                        }
                    } else {
                        postUpdateEmissions.incrementAndGet()
                        if (!batchUpdated.isCompleted) {
                            batchUpdated.complete(rows)
                        }
                    }
                }
            }

            val existing = withTimeout(5_000) { initialLoaded.await() }.sortedBy { it.subject.code }
            val toDeactivate = existing.take(2).map { it.subject.id }
            val toUpsert = existing.drop(2).map { sws ->
                sws.subject to listOf(
                    ClassSlot(
                        subjectId = sws.subject.id,
                        dayOfWeek = DayOfWeek.FRIDAY,
                        startTime = LocalTime.of(16, 0),
                        endTime = LocalTime.of(17, 30),
                        classroom = "UPDATED",
                        entryType = EntryType.THEORY
                    )
                )
            }

            dao.applySubjectSlotUpdates(upserts = toUpsert, deactivatedSubjectIds = toDeactivate)

            val updatedRows = withTimeout(5_000) { batchUpdated.await() }.associateBy { it.subject.id }
            collector.cancel()

            assertEquals("Batch diff update should trigger exactly 1 Flow emission", 1, postUpdateEmissions.get())
            toDeactivate.forEach { id ->
                val row = updatedRows.getValue(id)
                assertEquals(false, row.subject.isActive)
                assertEquals(2, row.slots.size)
            }
            toUpsert.forEach { (subject, _) ->
                val row = updatedRows.getValue(subject.id)
                assertEquals(true, row.subject.isActive)
                assertEquals(1, row.slots.size)
                assertEquals("UPDATED", row.slots.single().classroom)
            }
        } finally {
            db.close()
        }
    }
}

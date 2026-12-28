package com.marcoslorcar.clementime.utils

import com.marcoslorcar.clementime.data.ClassSlot
import com.marcoslorcar.clementime.data.EntryType
import com.marcoslorcar.clementime.data.Subject
import com.marcoslorcar.clementime.data.SubjectWithSlots
import java.time.DayOfWeek
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ConflictSolverTest {

    @Test
    fun `test findSolutions finds zero overlap solution`() {
        val subject1 = Subject(id = 1, code = "S1", name = "Subject 1", color = 0, isActive = true)
        val subject2 = Subject(id = 2, code = "S2", name = "Subject 2", color = 0, isActive = true)

        val s1Theory =
            ClassSlot(
                id = 1,
                subjectId = 1,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(9, 0),
                endTime = LocalTime.of(10, 0),
                entryType = EntryType.THEORY,
            )

        // Lab variants for S2: L1 overlaps with S1 Theory, L2 does not.
        val s2Lab1 =
            ClassSlot(
                id = 2,
                subjectId = 2,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(9, 30),
                endTime = LocalTime.of(10, 30),
                entryType = EntryType.LAB,
                labGroupName = "L1",
            )
        val s2Lab2 =
            ClassSlot(
                id = 3,
                subjectId = 2,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(11, 0),
                endTime = LocalTime.of(12, 0),
                entryType = EntryType.LAB,
                labGroupName = "L2",
            )

        val data =
            listOf(
                SubjectWithSlots(subject1, listOf(s1Theory)),
                SubjectWithSlots(subject2, listOf(s2Lab1, s2Lab2)),
            )

        val solutions = ConflictSolver.findSolutions(data)

        assertEquals(2, solutions.size)
        // Best solution should be L2 (0 overlaps)
        assertEquals(listOf("L2"), solutions[0].labSelections[2L])
        assertEquals(0, solutions[0].overlapsCount)
        // Worst solution should be L1 (1 overlap)
        assertEquals(listOf("L1"), solutions[1].labSelections[2L])
        assertEquals(1, solutions[1].overlapsCount)
    }

    @Test
    fun `test deduplicates idempotent lab options`() {
        val subject1 = Subject(id = 1, code = "S1", name = "Subject 1", color = 0, isActive = true)
        val subject2 = Subject(id = 2, code = "S2", name = "Subject 2", color = 0, isActive = true)

        val s1Theory =
            ClassSlot(
                id = 1,
                subjectId = 1,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(9, 0),
                endTime = LocalTime.of(10, 0),
                entryType = EntryType.THEORY,
            )

        // Lab variants for S2: L1 and L2 have the same schedule. L3 is different.
        val s2Lab1 =
            ClassSlot(
                id = 2,
                subjectId = 2,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(9, 30),
                endTime = LocalTime.of(10, 30),
                entryType = EntryType.LAB,
                labGroupName = "L1",
            )
        val s2Lab2 =
            ClassSlot(
                id = 3,
                subjectId = 2,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(9, 30),
                endTime = LocalTime.of(10, 30),
                entryType = EntryType.LAB,
                labGroupName = "L2",
            )
        val s2Lab3 =
            ClassSlot(
                id = 4,
                subjectId = 2,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(11, 0),
                endTime = LocalTime.of(12, 0),
                entryType = EntryType.LAB,
                labGroupName = "L3",
            )

        val data =
            listOf(
                SubjectWithSlots(subject1, listOf(s1Theory)),
                SubjectWithSlots(subject2, listOf(s2Lab1, s2Lab2, s2Lab3)),
            )

        val solutions = ConflictSolver.findSolutions(data)

        // Only 2 solutions: {L1, L2} and {L3}, instead of 3.
        assertEquals(2, solutions.size)

        // Solution 1 should contain both L1 and L2
        val combinedNames = solutions.find { it.labSelections[2L]?.contains("L1") == true }?.labSelections?.get(2L)
        assertEquals(listOf("L1", "L2"), combinedNames)
    }

    @Test
    fun `test labVariantCount collapses lab groups with identical schedules`() {
        val subject = Subject(id = 1, code = "S1", name = "Subject 1", color = 0, isActive = true)

        val theory =
            ClassSlot(
                id = 1,
                subjectId = 1,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(9, 0),
                endTime = LocalTime.of(10, 0),
                entryType = EntryType.THEORY,
            )
        // L1 and L2 share a schedule, L3 differs.
        val lab1 =
            ClassSlot(
                id = 2,
                subjectId = 1,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(11, 0),
                endTime = LocalTime.of(12, 0),
                entryType = EntryType.LAB,
                labGroupName = "L1",
            )
        val lab2 =
            ClassSlot(
                id = 3,
                subjectId = 1,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(11, 0),
                endTime = LocalTime.of(12, 0),
                entryType = EntryType.LAB,
                labGroupName = "L2",
            )
        val lab3 =
            ClassSlot(
                id = 4,
                subjectId = 1,
                dayOfWeek = DayOfWeek.TUESDAY,
                startTime = LocalTime.of(11, 0),
                endTime = LocalTime.of(12, 0),
                entryType = EntryType.LAB,
                labGroupName = "L3",
            )

        assertEquals(0, ConflictSolver.labVariantCount(SubjectWithSlots(subject, listOf(theory))))
        assertEquals(1, ConflictSolver.labVariantCount(SubjectWithSlots(subject, listOf(theory, lab1))))
        // Two named groups, one real choice.
        assertEquals(1, ConflictSolver.labVariantCount(SubjectWithSlots(subject, listOf(theory, lab1, lab2))))
        assertEquals(2, ConflictSolver.labVariantCount(SubjectWithSlots(subject, listOf(theory, lab1, lab2, lab3))))
    }

    @Test
    fun `test ignored slots are not counted as overlaps`() {
        val subject1 = Subject(id = 1, code = "S1", name = "Subject 1", color = 0, isActive = true)
        val subject2 = Subject(id = 2, code = "S2", name = "Subject 2", color = 0, isActive = true)

        // S1 Theory overlaps with S2 Theory, but S2 Theory is ignored.
        val s1Theory =
            ClassSlot(
                id = 1,
                subjectId = 1,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(9, 0),
                endTime = LocalTime.of(10, 0),
                entryType = EntryType.THEORY,
            )
        val s2Theory =
            ClassSlot(
                id = 2,
                subjectId = 2,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(9, 0),
                endTime = LocalTime.of(10, 0),
                entryType = EntryType.THEORY,
                isIgnored = true,
            )

        val data =
            listOf(
                SubjectWithSlots(subject1, listOf(s1Theory)),
                SubjectWithSlots(subject2, listOf(s2Theory)),
            )

        val solutions = ConflictSolver.findSolutions(data)
        assertEquals(0, solutions[0].overlapsCount)
    }

    @Test
    fun `test dummy subjects do not count as overlaps and are not selected`() {
        val subject1 = Subject(id = 1, code = "S1", name = "Subject 1", color = 0, isActive = true)
        val subject2 = Subject(id = 2, code = "S2", name = "Subject 2", color = 0, isActive = true, isDummy = true)

        val s1Theory =
            ClassSlot(
                id = 1,
                subjectId = 1,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(9, 0),
                endTime = LocalTime.of(10, 0),
                entryType = EntryType.THEORY,
            )

        // Lab variants for S2 (which is dummy): L1 overlaps with S1 Theory, L2 does not.
        val s2Lab1 =
            ClassSlot(
                id = 2,
                subjectId = 2,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(9, 30),
                endTime = LocalTime.of(10, 30),
                entryType = EntryType.LAB,
                labGroupName = "L1",
            )
        val s2Lab2 =
            ClassSlot(
                id = 3,
                subjectId = 2,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(11, 0),
                endTime = LocalTime.of(12, 0),
                entryType = EntryType.LAB,
                labGroupName = "L2",
            )

        val data =
            listOf(
                SubjectWithSlots(subject1, listOf(s1Theory)),
                SubjectWithSlots(subject2, listOf(s2Lab1, s2Lab2)),
            )

        val solutions = ConflictSolver.findSolutions(data)

        // Since S2 is dummy, we shouldn't make lab selections/choices for it.
        // There should be only 1 solution (no options generated for S2).
        assertEquals(1, solutions.size)
        // S2 should not be in labSelections
        assertEquals(false, solutions[0].labSelections.containsKey(2L))
        // Overlaps should be 0 because S2 is dummy and shouldn't count towards overlaps
        assertEquals(0, solutions[0].overlapsCount)
    }

    @Test
    fun `test multi-subject ranking preserves domain predicates and exact scores`() {
        val s1 = Subject(id = 1, code = "S1", name = "Sub 1", color = 0, isActive = true, semester = 1)
        val s2 =
            Subject(
                id = 2,
                code = "S2",
                name = "Sub 2",
                color = 0,
                isActive = true,
                selectedLabGroup = "P1",
                semester = 1,
            )
        val s3 = Subject(id = 3, code = "S3", name = "Sub 3", color = 0, isActive = true, semester = 1)
        val s4 = Subject(id = 4, code = "S4", name = "Sub 4", color = 0, isActive = true, semester = 2)
        val dummy =
            Subject(
                id = 5,
                code = "D1",
                name = "Dummy",
                color = 0,
                isActive = true,
                semester = 1,
                isDummy = true,
            )

        // S1 & S2 have a fixed theory-vs-theory overlap on Monday 09:00-10:00 (semester 1)
        val s1Theory =
            ClassSlot(
                id = 10,
                subjectId = 1,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(9, 0),
                endTime = LocalTime.of(10, 0),
                entryType = EntryType.THEORY,
            )
        val s2Theory =
            ClassSlot(
                id = 20,
                subjectId = 2,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(9, 30),
                endTime = LocalTime.of(10, 30),
                entryType = EntryType.THEORY,
            )
        val s2PinnedLab =
            ClassSlot(
                id = 21,
                subjectId = 2,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(10, 30),
                endTime = LocalTime.of(11, 30),
                entryType = EntryType.LAB,
                labGroupName = "P1",
            )
        val s2ExcludedLab =
            ClassSlot(
                id = 22,
                subjectId = 2,
                dayOfWeek = DayOfWeek.TUESDAY,
                startTime = LocalTime.of(9, 0),
                endTime = LocalTime.of(10, 0),
                entryType = EntryType.LAB,
                labGroupName = "P2",
            )
        // S3 has 3 lab variants:
        // - L1: Monday 11:30-12:30 (0 extra overlaps, 0 gap, 4 free days -> compactness 100.0)
        // - L2: Monday 12:30-13:30 (0 extra overlaps, 60m gap, 4 free days -> compactness 50.0)
        // - L3: Tuesday 09:00-10:00 (0 extra overlaps, 0 gap, 3 free days -> ranked after 4 free days)
        val s3Lab1 =
            ClassSlot(
                id = 31,
                subjectId = 3,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(11, 30),
                endTime = LocalTime.of(12, 30),
                entryType = EntryType.LAB,
                labGroupName = "L1",
            )
        val s3Lab2 =
            ClassSlot(
                id = 32,
                subjectId = 3,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(12, 30),
                endTime = LocalTime.of(13, 30),
                entryType = EntryType.LAB,
                labGroupName = "L2",
            )
        val s3Lab3 =
            ClassSlot(
                id = 33,
                subjectId = 3,
                dayOfWeek = DayOfWeek.TUESDAY,
                startTime = LocalTime.of(9, 0),
                endTime = LocalTime.of(10, 0),
                entryType = EntryType.LAB,
                labGroupName = "L3",
            )
        // S4 is semester 2 at same time as S1 theory -> must not overlap
        val s4Theory =
            ClassSlot(
                id = 40,
                subjectId = 4,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(9, 0),
                endTime = LocalTime.of(10, 0),
                entryType = EntryType.THEORY,
            )
        // Dummy fixed slot on Friday -> included in totalSlots, excluded from overlaps/active days
        val dummySlot =
            ClassSlot(
                id = 50,
                subjectId = 5,
                dayOfWeek = DayOfWeek.FRIDAY,
                startTime = LocalTime.of(9, 0),
                endTime = LocalTime.of(10, 0),
                entryType = EntryType.THEORY,
            )

        val data =
            listOf(
                SubjectWithSlots(s1, listOf(s1Theory)),
                SubjectWithSlots(s2, listOf(s2Theory, s2PinnedLab, s2ExcludedLab)),
                SubjectWithSlots(s3, listOf(s3Lab1, s3Lab2, s3Lab3)),
                SubjectWithSlots(s4, listOf(s4Theory)),
                SubjectWithSlots(dummy, listOf(dummySlot)),
            )

        val solutions = ConflictSolver.findSolutions(data)
        assertEquals(3, solutions.size)

        val best = solutions[0]
        assertEquals(listOf("P1"), best.labSelections[2L])
        assertEquals(listOf("L1"), best.labSelections[3L])
        assertEquals(0, best.overlapsCount)
        assertEquals(1, best.theoryOverlapsCount)
        assertEquals(setOf(10L, 20L), best.overlappingSlotIds)
        assertEquals(4, best.freeDaysCount)
        assertEquals(100.0, best.compactnessScore, 1e-6)
        assertEquals(true, best.totalSlots.any { it.second.id == 50L })
        assertEquals(false, best.totalSlots.any { it.second.id == 22L })

        val second = solutions[1]
        assertEquals(listOf("L2"), second.labSelections[3L])
        assertEquals(4, second.freeDaysCount)
        assertEquals(50.0, second.compactnessScore, 1e-6)

        val third = solutions[2]
        assertEquals(listOf("L3"), third.labSelections[3L])
        assertEquals(3, third.freeDaysCount)
        assertEquals(100.0, third.compactnessScore, 1e-6)
    }

    @Test
    fun `test finds unique zero-overlap schedule past 1000 combinations`() {
        // 4 choice subjects x 7 variants each = 2,401 total combinations (> 1,000).
        // Fixed theory slot occupies Monday 09:00-10:00, conflicting with variants L0..L5 of every subject.
        // Only variant L6 (unique day/time per subject) is conflict-free, placed at Cartesian index 2,400.
        val fixedSubject = Subject(id = 100, code = "FIX", name = "Fixed", color = 0, isActive = true)
        val blocker =
            ClassSlot(
                id = 1000,
                subjectId = 100,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(9, 0),
                endTime = LocalTime.of(10, 0),
                entryType = EntryType.THEORY,
            )

        val choiceSubjects =
            (1..4).map { subIdx ->
                val subject =
                    Subject(
                        id = subIdx.toLong(),
                        code = "SUB$subIdx",
                        name = "Subject $subIdx",
                        color = 0,
                        isActive = true,
                    )
                val slots =
                    (0..6).map { variantIdx ->
                        if (variantIdx < 6) {
                            // Distinct schedules that all overlap blocker (Monday 09:00-10:00)
                            ClassSlot(
                                id = subIdx * 100L + variantIdx,
                                subjectId = subject.id,
                                dayOfWeek = DayOfWeek.MONDAY,
                                startTime = LocalTime.of(9, variantIdx * 5),
                                endTime = LocalTime.of(10, variantIdx * 5),
                                entryType = EntryType.LAB,
                                labGroupName = "L$variantIdx",
                            )
                        } else {
                            // Unique conflict-free slot on a separate hour
                            ClassSlot(
                                id = subIdx * 100L + variantIdx,
                                subjectId = subject.id,
                                dayOfWeek = DayOfWeek.of(subIdx + 1),
                                startTime = LocalTime.of(14, 0),
                                endTime = LocalTime.of(15, 0),
                                entryType = EntryType.LAB,
                                labGroupName = "L6",
                            )
                        }
                    }
                SubjectWithSlots(subject, slots)
            }

        val data = listOf(SubjectWithSlots(fixedSubject, listOf(blocker))) + choiceSubjects
        val solutions = ConflictSolver.findSolutions(data)

        assertEquals(1000, solutions.size)
        val best = solutions.first()
        assertEquals(0, best.overlapsCount)
        assertEquals(emptySet<Long>(), best.overlappingSlotIds)
        for (subIdx in 1L..4L) {
            assertEquals(listOf("L6"), best.labSelections[subIdx])
        }
    }

    @Test
    fun `test pathological all-conflict schedule terminates with bounded results`() {
        // 8 subjects x 5 variants = 390,625 combinations, all overlapping each other on Monday morning.
        val data =
            (1..8).map { subIdx ->
                val subject =
                    Subject(
                        id = subIdx.toLong(),
                        code = "CONF$subIdx",
                        name = "Conflict $subIdx",
                        color = 0,
                        isActive = true,
                    )
                val slots =
                    (0..4).map { v ->
                        ClassSlot(
                            id = subIdx * 100L + v,
                            subjectId = subject.id,
                            dayOfWeek = DayOfWeek.MONDAY,
                            startTime = LocalTime.of(9, v * 5),
                            endTime = LocalTime.of(10, 30 + v * 5),
                            entryType = EntryType.LAB,
                            labGroupName = "G$v",
                        )
                    }
                SubjectWithSlots(subject, slots)
            }

        val solutions = ConflictSolver.findSolutions(data)

        assertEquals(1000, solutions.size)
        assertEquals(8, solutions.first().labSelections.size)
        assertEquals(28, solutions.first().overlapsCount)
    }

    @Test
    fun `test prunes tied lower-bound subtrees to reach strictly better branch`() {
        // S1 has 2 variants (explored first: L0 conflicts with all 3 variants of S2; L1 is conflict-free).
        // S3..S7 have 10 disjoint non-overlapping variants each (100,000 leaves per S2 variant).
        // Once 1,000 tied (2-slot, 1-pair) leaves fill the heap under S1.L0, tied subtrees must be pruned
        // so the node budget is not exhausted before reaching S1.L1's zero-overlap solutions.
        val s1 = Subject(id = 1L, code = "S1", name = "Sub 1", color = 0, isActive = true)
        val s1Slots =
            listOf(
                ClassSlot(
                    id = 101L,
                    subjectId = 1L,
                    dayOfWeek = DayOfWeek.MONDAY,
                    startTime = LocalTime.of(9, 0),
                    endTime = LocalTime.of(10, 0),
                    entryType = EntryType.LAB,
                    labGroupName = "L0",
                ),
                ClassSlot(
                    id = 102L,
                    subjectId = 1L,
                    dayOfWeek = DayOfWeek.MONDAY,
                    startTime = LocalTime.of(10, 0),
                    endTime = LocalTime.of(11, 0),
                    entryType = EntryType.LAB,
                    labGroupName = "L1",
                ),
            )

        val s2 = Subject(id = 2L, code = "S2", name = "Sub 2", color = 0, isActive = true)
        val s2Slots =
            (0 until 3).map { idx ->
                ClassSlot(
                    id = 200L + idx,
                    subjectId = 2L,
                    dayOfWeek = DayOfWeek.MONDAY,
                    startTime = LocalTime.of(9, idx * 5),
                    endTime = LocalTime.of(9, 45 + idx * 5),
                    entryType = EntryType.LAB,
                    labGroupName = "M$idx",
                )
            }

        val fillerSubjects =
            (3..7).map { subIdx ->
                val subject =
                    Subject(
                        id = subIdx.toLong(),
                        code = "F$subIdx",
                        name = "Filler $subIdx",
                        color = 0,
                        isActive = true,
                    )
                val day = DayOfWeek.of(subIdx - 1) // TUESDAY..SATURDAY
                val slots =
                    (0 until 10).map { v ->
                        ClassSlot(
                            id = subIdx * 100L + v,
                            subjectId = subject.id,
                            dayOfWeek = day,
                            startTime = LocalTime.of(8 + v, 0),
                            endTime = LocalTime.of(8 + v, 45),
                            entryType = EntryType.LAB,
                            labGroupName = "G$v",
                        )
                    }
                SubjectWithSlots(subject, slots)
            }

        val data =
            listOf(
                SubjectWithSlots(s1, s1Slots),
                SubjectWithSlots(s2, s2Slots),
            ) + fillerSubjects

        val solutions = ConflictSolver.findSolutions(data)

        assertEquals(1000, solutions.size)
        assertEquals(0, solutions.first().overlapsCount)
        assertEquals(emptySet<Long>(), solutions.first().overlappingSlotIds)
        assertEquals(listOf("L1"), solutions.first().labSelections[1L])
    }

    @Test
    fun `test stableKey is deterministic and independent of map insertion order`() {
        val mapOrderA =
            linkedMapOf(
                3L to listOf("L3A", "L3B"),
                1L to listOf("L1"),
                2L to listOf("L2"),
            )
        val mapOrderB =
            linkedMapOf(
                2L to listOf("L2"),
                1L to listOf("L1"),
                3L to listOf("L3A", "L3B"),
            )

        val keyA = ScheduleSolution.buildStableKey(mapOrderA, totalSlotsSize = 5)
        val keyB = ScheduleSolution.buildStableKey(mapOrderB, totalSlotsSize = 5)

        assertEquals("solution_1:L1, 2:L2, 3:L3A,L3B_5", keyA)
        assertEquals(keyA, keyB)

        val solutionA =
            ScheduleSolution(
                labSelections = mapOrderA,
                overlapsCount = 0,
                theoryOverlapsCount = 0,
                overlappingSlotIds = emptySet(),
                freeDaysCount = 2,
                compactnessScore = 100.0,
                totalSlots = emptyList(),
            )
        val solutionB =
            ScheduleSolution(
                labSelections = mapOrderB,
                overlapsCount = 0,
                theoryOverlapsCount = 0,
                overlappingSlotIds = emptySet(),
                freeDaysCount = 2,
                compactnessScore = 100.0,
                totalSlots = emptyList(),
            )

        assertEquals("solution_1:L1, 2:L2, 3:L3A,L3B_0", solutionA.stableKey)
        assertEquals(solutionA.stableKey, solutionB.stableKey)
    }

    @Test
    fun `test stableKey is valid for lab-free schedules`() {
        val subject = Subject(id = 1L, code = "TH1", name = "Theory Only", color = 0, isActive = true)
        val theorySlot =
            ClassSlot(
                id = 10L,
                subjectId = 1L,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(9, 0),
                endTime = LocalTime.of(10, 0),
                entryType = EntryType.THEORY,
            )

        val solutions = ConflictSolver.findSolutions(listOf(SubjectWithSlots(subject, listOf(theorySlot))))

        assertEquals(1, solutions.size)
        assertEquals(emptyMap<Long, List<String>>(), solutions.first().labSelections)
        assertEquals("solution__1", solutions.first().stableKey)
    }

    @Test
    fun `test stableKey is preserved when copying with isCurrent`() {
        val subject = Subject(id = 1L, code = "S1", name = "Subject 1", color = 0, isActive = true)
        val lab1 =
            ClassSlot(
                id = 10L,
                subjectId = 1L,
                dayOfWeek = DayOfWeek.MONDAY,
                startTime = LocalTime.of(9, 0),
                endTime = LocalTime.of(10, 0),
                entryType = EntryType.LAB,
                labGroupName = "L1",
            )
        val lab2 =
            ClassSlot(
                id = 11L,
                subjectId = 1L,
                dayOfWeek = DayOfWeek.TUESDAY,
                startTime = LocalTime.of(9, 0),
                endTime = LocalTime.of(10, 0),
                entryType = EntryType.LAB,
                labGroupName = "L2",
            )

        val original = ConflictSolver.findSolutions(listOf(SubjectWithSlots(subject, listOf(lab1, lab2)))).first()
        val copied = original.copy(isCurrent = true)

        assertEquals(original.stableKey, copied.stableKey)
        assertSame(original.stableKey, copied.stableKey)
    }

    @Test
    fun `test stableKey is unique across 1000 generated solutions`() {
        val data = buildThousandSolutionSubjects()
        val solutions = ConflictSolver.findSolutions(data)

        assertEquals(1000, solutions.size)
        val uniqueKeys = solutions.map { it.stableKey }.toSet()
        assertEquals(solutions.size, uniqueKeys.size)
    }

    @Test
    fun `test precomputed stableKey and hoisted map lookup outperform per-item sort and linear scans`() {
        val data = buildThousandSolutionSubjects()
        val solutions =
            ConflictSolver.findSolutions(data).mapIndexed { index, solution ->
                solution.copy(isCurrent = index == 0)
            }
        assertEquals(1000, solutions.size)

        fun runLegacyPass(): Int {
            var checksum = 0
            for (solution in solutions) {
                val key =
                    "solution_${solution.labSelections.entries.sortedBy { it.key }.joinToString { "${it.key}:${it.value.joinToString(",")}" }}_${solution.totalSlots.size}"
                val isFirstNonCurrent = solutions.firstOrNull { !it.isCurrent } == solution
                checksum += key.length + if (isFirstNonCurrent) 1 else 0
                for ((subjectId, _) in solution.labSelections) {
                    val subject = data.find { it.subject.id == subjectId }?.subject
                    checksum += subject?.code?.length ?: 3
                }
            }
            return checksum
        }

        fun runOptimizedPass(): Int {
            var checksum = 0
            val firstRecommendedSolution = solutions.firstOrNull { !it.isCurrent }
            val subjectsById = data.associate { it.subject.id to it.subject }
            for (solution in solutions) {
                val key = solution.stableKey
                val isFirstNonCurrent = firstRecommendedSolution?.stableKey == solution.stableKey
                checksum += key.length + if (isFirstNonCurrent) 1 else 0
                for ((subjectId, _) in solution.labSelections) {
                    val subject = subjectsById[subjectId]
                    checksum += subject?.code?.length ?: 3
                }
            }
            return checksum
        }

        // Verify identical logical results first
        assertEquals(runLegacyPass(), runOptimizedPass())

        // Warm up JIT
        repeat(5) {
            runLegacyPass()
            runOptimizedPass()
        }

        val iterations = 25
        val legacyStart = System.nanoTime()
        var legacyTotal = 0
        repeat(iterations) { legacyTotal += runLegacyPass() }
        val legacyNanos = System.nanoTime() - legacyStart

        val optimizedStart = System.nanoTime()
        var optimizedTotal = 0
        repeat(iterations) { optimizedTotal += runOptimizedPass() }
        val optimizedNanos = System.nanoTime() - optimizedStart

        assertEquals(legacyTotal, optimizedTotal)
        assertTrue(
            "Expected optimized pass (${optimizedNanos / 1_000_000.0} ms) to be faster than legacy pass (${legacyNanos / 1_000_000.0} ms)",
            optimizedNanos < legacyNanos,
        )
    }

    private fun buildThousandSolutionSubjects(): List<SubjectWithSlots> {
        return (1..8).map { subIdx ->
            val subject =
                Subject(
                    id = subIdx.toLong(),
                    code = "SUB$subIdx",
                    name = "Subject $subIdx",
                    color = 0,
                    isActive = true,
                )
            val slots =
                (0..4).map { v ->
                    ClassSlot(
                        id = subIdx * 100L + v,
                        subjectId = subject.id,
                        dayOfWeek = DayOfWeek.MONDAY,
                        startTime = LocalTime.of(9, v * 5),
                        endTime = LocalTime.of(10, 30 + v * 5),
                        entryType = EntryType.LAB,
                        labGroupName = "G$v",
                    )
                }
            SubjectWithSlots(subject, slots)
        }
    }
}

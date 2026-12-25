package com.marcoslorcar.clementime.utils

import com.marcoslorcar.clementime.data.ClassSlot
import com.marcoslorcar.clementime.data.EntryType
import com.marcoslorcar.clementime.data.Subject
import com.marcoslorcar.clementime.data.SubjectWithSlots
import java.time.Duration
import java.time.LocalTime

data class ScheduleSolution(
    val labSelections: Map<Long, List<String>>, // subjectId -> List of equivalent lab group names
    val overlapsCount: Int,
    val theoryOverlapsCount: Int,
    val overlappingSlotIds: Set<Long>,
    val freeDaysCount: Int,
    val compactnessScore: Double, // Higher is better (lower gaps)
    val totalSlots: List<Pair<Subject, ClassSlot>>,
    val isCurrent: Boolean = false,
)

object ConflictSolver {

    /**
     * Number of *distinct lab schedules* a subject offers, i.e. how many genuinely different choices exist for it. Lab
     * groups that share the exact same (day, start, end) signature collapse into one, matching how [findSolutions]
     * builds its candidates.
     *
     * Read-only helper for display filtering — [findSolutions] intentionally keeps using its own name-based counts,
     * since those also decide how a subject's slots are partitioned.
     */
    fun labVariantCount(subjectWithSlots: SubjectWithSlots): Int {
        val labGroups =
            subjectWithSlots.slots
                .filter { it.entryType == EntryType.LAB }
                .mapNotNull { slot -> slot.labGroupName?.takeIf(String::isNotBlank)?.let { it to slot } }
                .groupBy({ it.first }, { it.second })

        return labGroups.values
            .map { slots -> slots.map { it.dayOfWeek to (it.startTime to it.endTime) }.sortedBy { it.first } }
            .distinct()
            .size
    }

    /**
     * Generates and ranks possible schedule solutions by selecting one lab variant per subject. Fully supports
     * curricula with 0 labs (pure lecture mode), 1 lab per subject, or mixed faculties.
     */
    fun findSolutions(subjects: List<SubjectWithSlots>): List<ScheduleSolution> {
        if (subjects.isEmpty()) return emptyList()

        // 1. Separate subjects into those with choices (unpinned with >1 lab group) and fixed ones.
        val subjectsWithChoices = subjects.filter { s ->
            !s.subject.isDummy &&
                s.subject.selectedLabGroup == null &&
                run {
                    val labGroupCount =
                        s.slots
                            .filter { it.entryType == EntryType.LAB }
                            .mapNotNull { it.labGroupName?.takeIf(String::isNotBlank) }
                            .distinct()
                            .size
                    labGroupCount > 1
                }
        }

        val fixedSlots = subjects.flatMap { s ->
            val pinnedGroup = s.subject.selectedLabGroup
            if (pinnedGroup != null) {
                // If a lab group is pinned/locked, include Theory slots AND only slots of the pinned Lab group
                s.slots
                    .filter {
                        it.entryType == EntryType.THEORY || it.labGroupName == pinnedGroup
                    }
                    .map { s.subject to it }
            } else {
                val labGroupCount =
                    s.slots
                        .filter { it.entryType == EntryType.LAB }
                        .mapNotNull { it.labGroupName?.takeIf(String::isNotBlank) }
                        .distinct()
                        .size

                if (labGroupCount <= 1) {
                    // All slots for this subject are "fixed" (Theory or the only Lab group)
                    s.slots.map { s.subject to it }
                } else {
                    // Only Theory slots are fixed; lab groups will be evaluated as choices
                    s.slots.filter { it.entryType == EntryType.THEORY }.map { s.subject to it }
                }
            }
        }

        val pinnedLabSelections =
            subjects
                .mapNotNull { s ->
                    val group = s.subject.selectedLabGroup
                    if (group != null) {
                        s.subject.id to listOf(group)
                    } else null
                }
                .toMap()

        // 2. Generate Cartesian product of UNIQUE lab schedules for unpinned subjects
        val choices = subjectsWithChoices.map { s ->
            val labGroups =
                s.slots
                    .filter { it.entryType == EntryType.LAB }
                    .mapNotNull { slot -> slot.labGroupName?.takeIf(String::isNotBlank)?.let { it to slot } }
                    .groupBy({ it.first }, { it.second })

            // Group lab group entries by their schedule signature
            val scheduleToEntries =
                labGroups.entries.groupBy { entry ->
                    entry.value.map { it.dayOfWeek to (it.startTime to it.endTime) }.sortedBy { it.first }
                }

            scheduleToEntries.values.map { equivalentEntries ->
                val groupNames = equivalentEntries.map { it.key }
                val slots = equivalentEntries.first().value
                s.subject.id to (groupNames to slots)
            }
        }

        val allCombinations = cartesianProduct(choices)
        val subjectsById = subjects.associateBy({ it.subject.id }, { it.subject })

        // 3. Evaluate each combination
        val solutions = allCombinations.map { combination ->
            val combinationLabSelections = combination.associate { it.first to it.second.first }
            val labSelections = pinnedLabSelections + combinationLabSelections

            val chosenLabSlots = combination.flatMap { comb ->
                val subject = subjectsById[comb.first] ?: return@flatMap emptyList()
                comb.second.second.map { slot -> subject to slot }
            }

            val totalSlots = fixedSlots + chosenLabSlots
            evaluateSolution(labSelections, totalSlots)
        }

        // 4. Rank solutions: ALWAYS total overlaps (prioritizing fixing labs) ascending first
        return solutions.sortedWith(
            compareBy<ScheduleSolution> { it.overlappingSlotIds.size }
                .thenBy { it.overlapsCount }
                .thenByDescending { it.freeDaysCount }
                .thenByDescending { it.compactnessScore }
        )
    }

    private fun evaluateSolution(
        labSelections: Map<Long, List<String>>,
        slots: List<Pair<Subject, ClassSlot>>,
    ): ScheduleSolution {
        var overlapsCount = 0
        var theoryOverlapsCount = 0
        val overlappingSlotIds = mutableSetOf<Long>()
        val evaluationSlots = slots.filter { !it.first.isDummy }
        val slotsByDay = evaluationSlots.groupBy { it.second.dayOfWeek }

        var totalGapMinutes = 0
        var activeDays = 0

        slotsByDay.forEach { (_, daySlots) ->
            activeDays++
            val sortedSlots = daySlots.sortedBy { it.second.startTime }

            // Check overlaps
            for (i in sortedSlots.indices) {
                for (j in i + 1 until sortedSlots.size) {
                    val pair1 = sortedSlots[i]
                    val pair2 = sortedSlots[j]
                    val s1 = pair1.second
                    val s2 = pair2.second

                    if (
                        !s1.isIgnored &&
                            !s2.isIgnored &&
                            pair1.first.semester == pair2.first.semester &&
                            s1.startTime < s2.endTime &&
                            s2.startTime < s1.endTime
                    ) {
                        val isTheoryTheory = s1.entryType == EntryType.THEORY && s2.entryType == EntryType.THEORY
                        if (isTheoryTheory) {
                            theoryOverlapsCount++
                        } else {
                            overlapsCount++
                        }
                        overlappingSlotIds.add(s1.id)
                        overlappingSlotIds.add(s2.id)
                    }
                }
            }

            // Calculate gaps (compactness)
            // We only care about gaps between non-overlapping classes for "good" compactness
            // A gap is space between end of one class and start of next.
            var lastEnd: LocalTime? = null
            sortedSlots.forEach { (_, slot) ->
                if (lastEnd != null && slot.startTime > lastEnd) {
                    totalGapMinutes += Duration.between(lastEnd, slot.startTime).toMinutes().toInt()
                }
                if (lastEnd == null || slot.endTime > lastEnd) {
                    lastEnd = slot.endTime
                }
            }
        }

        // Score compactness: 1 / (1 + totalGapMinutes) or similar.
        // Or just use negative gap minutes for sorting.
        val compactnessScore = if (totalGapMinutes == 0) 100.0 else 100.0 / (1.0 + totalGapMinutes / 60.0)

        return ScheduleSolution(
            labSelections = labSelections,
            overlapsCount = overlapsCount,
            theoryOverlapsCount = theoryOverlapsCount,
            overlappingSlotIds = overlappingSlotIds,
            freeDaysCount = 5 - activeDays, // Assuming 5-day week
            compactnessScore = compactnessScore,
            totalSlots = slots,
        )
    }

    private fun <T> cartesianProduct(lists: List<List<T>>): List<List<T>> {
        if (lists.isEmpty()) return listOf(emptyList())
        var result = lists[0].map { listOf(it) }
        for (i in 1 until lists.size) {
            val nextList = lists[i]
            val newResult = mutableListOf<List<T>>()
            for (acc in result) {
                for (item in nextList) {
                    newResult.add(acc + item)
                    // Cap at 1000 combinations to prevent memory/performance issues
                    if (newResult.size >= 1000) break
                }
                if (newResult.size >= 1000) break
            }
            result = newResult
            if (result.size >= 1000) break
        }
        return result
    }
}

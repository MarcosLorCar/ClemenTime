package com.marcoslorcar.clementime.utils

import com.marcoslorcar.clementime.data.ClassSlot
import com.marcoslorcar.clementime.data.EntryType
import com.marcoslorcar.clementime.data.Subject
import com.marcoslorcar.clementime.data.SubjectWithSlots
import java.time.Duration
import java.time.LocalTime
import java.util.PriorityQueue

data class ScheduleSolution(
    val labSelections: Map<Long, List<String>>, // subjectId -> List of equivalent lab group names
    val overlapsCount: Int,
    val theoryOverlapsCount: Int,
    val overlappingSlotIds: Set<Long>,
    val freeDaysCount: Int,
    val compactnessScore: Double, // Higher is better (lower gaps)
    val totalSlots: List<Pair<Subject, ClassSlot>>,
    val isCurrent: Boolean = false,
    val stableKey: String = buildStableKey(labSelections, totalSlots.size),
) {
    companion object {
        fun buildStableKey(labSelections: Map<Long, List<String>>, totalSlotsSize: Int): String {
            val serializedSelections =
                labSelections.entries
                    .sortedBy { it.key }
                    .joinToString { (subjectId, groups) -> "$subjectId:${groups.joinToString(",")}" }
            return "solution_${serializedSelections}_$totalSlotsSize"
        }
    }
}

object ConflictSolver {

    const val DEFAULT_MAX_SOLUTIONS = 1000
    private const val MAX_VISITED_NODES = 100_000
    private const val WORK_WEEK_DAYS = 5
    private const val MAX_COMPACTNESS_SCORE = 100.0
    private const val MINUTES_PER_HOUR = 60.0
    private const val DAY_COUNT = 7
    private const val BITS_PER_WORD = 64
    private const val BIT_INDEX_SHIFT = 6
    private const val BIT_OFFSET_MASK = 63

    private val solutionComparator: Comparator<ScheduleSolution> =
        compareBy<ScheduleSolution> { it.overlappingSlotIds.size }
            .thenBy { it.overlapsCount }
            .thenByDescending { it.freeDaysCount }
            .thenByDescending { it.compactnessScore }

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
    fun findSolutions(
        subjects: List<SubjectWithSlots>,
        maxSolutions: Int = DEFAULT_MAX_SOLUTIONS,
        isCancelled: () -> Boolean = { false },
    ): List<ScheduleSolution> {
        require(maxSolutions >= 1) { "maxSolutions must be at least 1, was $maxSolutions" }
        if (subjects.isEmpty() || isCancelled()) return emptyList()

        val partitioned = partitionSubjects(subjects)
        val solver = BranchAndBoundSolver(partitioned)
        return solver.solve(maxSolutions, MAX_VISITED_NODES, isCancelled)
    }

    private fun partitionSubjects(subjects: List<SubjectWithSlots>): PartitionedInput {
        val fixedSlots = mutableListOf<Pair<Subject, ClassSlot>>()
        val pinnedLabSelections = LinkedHashMap<Long, List<String>>()
        val choices = mutableListOf<RawSubjectChoice>()

        for (subjectWithSlots in subjects) {
            val subject = subjectWithSlots.subject
            val slots = subjectWithSlots.slots
            val pinnedGroup = subject.selectedLabGroup
            if (pinnedGroup != null) {
                pinnedLabSelections[subject.id] = listOf(pinnedGroup)
                addPinnedSlots(subject, slots, pinnedGroup, fixedSlots)
            } else {
                partitionUnpinnedSubject(subject, slots, fixedSlots, choices)
            }
        }

        return PartitionedInput(fixedSlots, pinnedLabSelections, choices)
    }

    private fun addPinnedSlots(
        subject: Subject,
        slots: List<ClassSlot>,
        pinnedGroup: String,
        fixedSlots: MutableList<Pair<Subject, ClassSlot>>,
    ) {
        for (slot in slots) {
            if (slot.entryType == EntryType.THEORY || slot.labGroupName == pinnedGroup) {
                fixedSlots.add(subject to slot)
            }
        }
    }

    private fun partitionUnpinnedSubject(
        subject: Subject,
        slots: List<ClassSlot>,
        fixedSlots: MutableList<Pair<Subject, ClassSlot>>,
        choices: MutableList<RawSubjectChoice>,
    ) {
        val labGroups = groupNamedLabSlots(slots)
        if (labGroups.size <= 1) {
            for (slot in slots) {
                fixedSlots.add(subject to slot)
            }
            return
        }
        for (slot in slots) {
            if (slot.entryType == EntryType.THEORY) {
                fixedSlots.add(subject to slot)
            }
        }
        if (!subject.isDummy) {
            val variants = buildUniqueVariants(subject, labGroups)
            choices.add(RawSubjectChoice(subject, choices.size, variants))
        }
    }

    private fun groupNamedLabSlots(slots: List<ClassSlot>): Map<String, List<ClassSlot>> {
        val grouped = LinkedHashMap<String, MutableList<ClassSlot>>()
        for (slot in slots) {
            if (slot.entryType == EntryType.LAB) {
                val name = slot.labGroupName?.takeIf(String::isNotBlank)
                if (name != null) {
                    grouped.getOrPut(name) { mutableListOf() }.add(slot)
                }
            }
        }
        return grouped
    }

    private fun buildUniqueVariants(
        subject: Subject,
        labGroups: Map<String, List<ClassSlot>>,
    ): List<RawLabVariant> {
        val bySignature =
            labGroups.entries.groupBy { entry ->
                entry.value.map { it.dayOfWeek to (it.startTime to it.endTime) }.sortedBy { it.first }
            }
        return bySignature.values.map { equivalentEntries ->
            val groupNames = equivalentEntries.map { it.key }
            val representativeSlots = equivalentEntries.first().value
            val pairedSlots = representativeSlots.map { subject to it }
            RawLabVariant(groupNames, pairedSlots)
        }
    }

    private fun slotsOverlapOnSameDay(
        subject1: Subject,
        slot1: ClassSlot,
        subject2: Subject,
        slot2: ClassSlot,
    ): Boolean {
        if (slot1.isIgnored || slot2.isIgnored) return false
        if (subject1.semester != subject2.semester) return false
        return slot1.startTime < slot2.endTime && slot2.startTime < slot1.endTime
    }

    private fun setBit(bits: LongArray, bitIndex: Int) {
        bits[bitIndex ushr BIT_INDEX_SHIFT] =
            bits[bitIndex ushr BIT_INDEX_SHIFT] or (1L shl (bitIndex and BIT_OFFSET_MASK))
    }

    private fun orInto(dest: LongArray, src: LongArray) {
        for (i in dest.indices) {
            dest[i] = dest[i] or src[i]
        }
    }

    private fun popcount(bits: LongArray): Int {
        var total = 0
        for (word in bits) {
            total += java.lang.Long.bitCount(word)
        }
        return total
    }

    private class RawLabVariant(
        val groupNames: List<String>,
        val pairedSlots: List<Pair<Subject, ClassSlot>>,
    )

    private class RawSubjectChoice(
        val subject: Subject,
        val originalIndex: Int,
        val variants: List<RawLabVariant>,
    )

    private class PartitionedInput(
        val fixedSlots: List<Pair<Subject, ClassSlot>>,
        val pinnedLabSelections: Map<Long, List<String>>,
        val rawChoices: List<RawSubjectChoice>,
    )

    private class IndexedVariant(
        val groupNames: List<String>,
        val pairedSlots: List<Pair<Subject, ClassSlot>>,
        val slotsByDay: Array<List<Pair<Subject, ClassSlot>>>,
        val fixedOverlapsCount: Int,
        val fixedOverlapBits: LongArray?,
        val fixedOverlapSlotCount: Int,
    )

    private class IndexedChoice(
        val subject: Subject,
        val originalIndex: Int,
        val variants: List<IndexedVariant>,
        val conflictFreeCount: Int,
    )

    private class OverlapDelta(
        val count: Int,
        val bits: LongArray?,
    )

    private class CandidateLeaf(
        val variantIndices: IntArray,
        val overlappingSlotCount: Int,
        val overlapsCount: Int,
    )

    private class BranchAndBoundSolver(private val input: PartitionedInput) {
        private val fixedNonDummyByDay: Array<List<Pair<Subject, ClassSlot>>>
        private val slotBitIndex: Map<Long, Int>
        private val wordCount: Int
        private val baseOverlapBits: LongArray
        private val baseOverlapSlotCount: Int
        private val baseOverlapsCount: Int
        private val orderedChoices: List<IndexedChoice>
        private val pairOverlaps: Array<Array<Array<Array<OverlapDelta?>>>>
        private val remainingMinFixedOverlaps: IntArray
        private val originalOrderToSearchDepth: IntArray

        init {
            fixedNonDummyByDay = groupAndSortByDay(input.fixedSlots.filter { !it.first.isDummy })
            slotBitIndex = assignBitIndices(fixedNonDummyByDay, input.rawChoices)
            wordCount = (slotBitIndex.size + BITS_PER_WORD - 1) ushr BIT_INDEX_SHIFT

            val baseBits = LongArray(wordCount)
            baseOverlapsCount = computeFixedBaseline(fixedNonDummyByDay, baseBits)
            baseOverlapBits = baseBits
            baseOverlapSlotCount = popcount(baseBits)

            orderedChoices = buildOrderedChoices(input.rawChoices)
            pairOverlaps = precomputePairwiseOverlaps(orderedChoices)
            remainingMinFixedOverlaps = computeRemainingMinOverlaps(orderedChoices)

            originalOrderToSearchDepth = IntArray(orderedChoices.size)
            for (depth in orderedChoices.indices) {
                originalOrderToSearchDepth[orderedChoices[depth].originalIndex] = depth
            }
        }

        fun solve(
            maxSolutions: Int,
            maxVisitedNodes: Int,
            isCancelled: () -> Boolean,
        ): List<ScheduleSolution> {
            if (isCancelled()) return emptyList()
            if (orderedChoices.isEmpty()) {
                return listOf(materializeSolution(IntArray(0)))
            }

            val topLeaves = runSearch(maxSolutions, maxVisitedNodes, isCancelled)
            if (isCancelled()) return emptyList()
            val solutions = ArrayList<ScheduleSolution>(topLeaves.size)
            for (leaf in topLeaves) {
                if (isCancelled()) return emptyList()
                solutions.add(materializeSolution(leaf.variantIndices))
            }
            solutions.sortWith(solutionComparator)
            return solutions
        }

        private fun groupAndSortByDay(slots: List<Pair<Subject, ClassSlot>>): Array<List<Pair<Subject, ClassSlot>>> {
            val buckets = Array(DAY_COUNT) { mutableListOf<Pair<Subject, ClassSlot>>() }
            for (pair in slots) {
                buckets[pair.second.dayOfWeek.ordinal].add(pair)
            }
            return Array(DAY_COUNT) { day ->
                val list = buckets[day]
                if (list.size > 1) {
                    list.sortBy { it.second.startTime }
                }
                list
            }
        }

        private fun assignBitIndices(
            fixedByDay: Array<List<Pair<Subject, ClassSlot>>>,
            choices: List<RawSubjectChoice>,
        ): Map<Long, Int> {
            val map = HashMap<Long, Int>()
            for (daySlots in fixedByDay) {
                for ((_, slot) in daySlots) {
                    if (!slot.isIgnored) {
                        map.putIfAbsent(slot.id, map.size)
                    }
                }
            }
            for (choice in choices) {
                for (variant in choice.variants) {
                    for ((_, slot) in variant.pairedSlots) {
                        if (!slot.isIgnored) {
                            map.putIfAbsent(slot.id, map.size)
                        }
                    }
                }
            }
            return map
        }

        private fun computeFixedBaseline(
            fixedByDay: Array<List<Pair<Subject, ClassSlot>>>,
            outBits: LongArray,
        ): Int {
            var nonTheoryOverlaps = 0
            for (daySlots in fixedByDay) {
                nonTheoryOverlaps += accumulateFixedDayBaseline(daySlots, outBits)
            }
            return nonTheoryOverlaps
        }

        private fun accumulateFixedDayBaseline(
            daySlots: List<Pair<Subject, ClassSlot>>,
            outBits: LongArray,
        ): Int {
            var nonTheoryOverlaps = 0
            for (i in daySlots.indices) {
                val (subj1, s1) = daySlots[i]
                if (s1.isIgnored) continue
                for (j in i + 1 until daySlots.size) {
                    val (subj2, s2) = daySlots[j]
                    if (s2.startTime >= s1.endTime) break
                    if (slotsOverlapOnSameDay(subj1, s1, subj2, s2)) {
                        val isTheoryTheory = s1.entryType == EntryType.THEORY && s2.entryType == EntryType.THEORY
                        if (!isTheoryTheory) {
                            nonTheoryOverlaps++
                        }
                        recordSlotBits(outBits, s1.id, s2.id)
                    }
                }
            }
            return nonTheoryOverlaps
        }

        private fun buildOrderedChoices(rawChoices: List<RawSubjectChoice>): List<IndexedChoice> {
            val indexed = rawChoices.map { rawChoice ->
                val variants =
                    rawChoice.variants
                        .map { rawVariant ->
                            buildIndexedVariant(rawVariant)
                        }
                        .sortedWith(
                            compareBy<IndexedVariant> { it.fixedOverlapSlotCount }.thenBy { it.fixedOverlapsCount }
                        )
                val conflictFree = variants.count { it.fixedOverlapsCount == 0 }
                IndexedChoice(
                    subject = rawChoice.subject,
                    originalIndex = rawChoice.originalIndex,
                    variants = variants,
                    conflictFreeCount = conflictFree,
                )
            }
            return indexed.sortedWith(compareBy<IndexedChoice> { it.conflictFreeCount }.thenBy { it.variants.size })
        }

        private fun buildIndexedVariant(rawVariant: RawLabVariant): IndexedVariant {
            val byDay = groupAndSortByDay(rawVariant.pairedSlots)
            val accumulator = OverlapAccumulator()

            for (day in 0 until DAY_COUNT) {
                val variantDaySlots = byDay[day]
                if (variantDaySlots.isNotEmpty()) {
                    accumulateIntraVariantOverlaps(variantDaySlots, accumulator)
                    val fixedDaySlots = fixedNonDummyByDay[day]
                    if (fixedDaySlots.isNotEmpty()) {
                        accumulateVariantFixedOverlaps(variantDaySlots, fixedDaySlots, accumulator)
                    }
                }
            }

            val bits = accumulator.bits
            val slotCount = if (bits == null) 0 else popcount(bits)
            return IndexedVariant(
                groupNames = rawVariant.groupNames,
                pairedSlots = rawVariant.pairedSlots,
                slotsByDay = byDay,
                fixedOverlapsCount = accumulator.count,
                fixedOverlapBits = bits,
                fixedOverlapSlotCount = slotCount,
            )
        }

        private fun accumulateIntraVariantOverlaps(
            variantDaySlots: List<Pair<Subject, ClassSlot>>,
            accumulator: OverlapAccumulator,
        ) {
            for (i in variantDaySlots.indices) {
                val (subj1, s1) = variantDaySlots[i]
                if (s1.isIgnored) continue
                for (j in i + 1 until variantDaySlots.size) {
                    val (subj2, s2) = variantDaySlots[j]
                    if (s2.startTime >= s1.endTime) break
                    if (slotsOverlapOnSameDay(subj1, s1, subj2, s2)) {
                        accumulator.record(s1.id, s2.id)
                    }
                }
            }
        }

        private fun accumulateVariantFixedOverlaps(
            variantDaySlots: List<Pair<Subject, ClassSlot>>,
            fixedDaySlots: List<Pair<Subject, ClassSlot>>,
            accumulator: OverlapAccumulator,
        ) {
            for ((vSubj, vSlot) in variantDaySlots) {
                if (vSlot.isIgnored) continue
                for ((fSubj, fSlot) in fixedDaySlots) {
                    if (fSlot.startTime >= vSlot.endTime) break
                    if (slotsOverlapOnSameDay(vSubj, vSlot, fSubj, fSlot)) {
                        accumulator.record(vSlot.id, fSlot.id)
                    }
                }
            }
        }

        private inner class OverlapAccumulator {
            var count: Int = 0
            var bits: LongArray? = null

            fun record(id1: Long, id2: Long) {
                count++
                val targetBits = bits ?: LongArray(wordCount).also { bits = it }
                recordSlotBits(targetBits, id1, id2)
            }
        }

        private fun precomputePairwiseOverlaps(
            choices: List<IndexedChoice>
        ): Array<Array<Array<Array<OverlapDelta?>>>> {
            val n = choices.size
            return Array(n) { s1 ->
                val v1Count = choices[s1].variants.size
                Array(v1Count) { v1 ->
                    val variant1 = choices[s1].variants[v1]
                    Array(n) { s2 ->
                        if (s2 <= s1) {
                            emptyArray()
                        } else {
                            val v2Count = choices[s2].variants.size
                            Array(v2Count) { v2 ->
                                computeVariantPairOverlap(variant1, choices[s2].variants[v2])
                            }
                        }
                    }
                }
            }
        }

        private fun computeVariantPairOverlap(
            variant1: IndexedVariant,
            variant2: IndexedVariant,
        ): OverlapDelta? {
            var count = 0
            var bits: LongArray? = null
            for (day in 0 until DAY_COUNT) {
                val slots1 = variant1.slotsByDay[day]
                val slots2 = variant2.slotsByDay[day]
                if (slots1.isEmpty() || slots2.isEmpty()) continue
                for ((subj1, s1) in slots1) {
                    if (s1.isIgnored) continue
                    for ((subj2, s2) in slots2) {
                        if (s2.startTime >= s1.endTime) break
                        if (slotsOverlapOnSameDay(subj1, s1, subj2, s2)) {
                            count++
                            val targetBits = bits ?: LongArray(wordCount).also { bits = it }
                            recordSlotBits(targetBits, s1.id, s2.id)
                        }
                    }
                }
            }
            return if (count == 0) null else OverlapDelta(count, bits)
        }

        private fun computeRemainingMinOverlaps(choices: List<IndexedChoice>): IntArray {
            val n = choices.size
            val suffix = IntArray(n + 1)
            for (i in n - 1 downTo 0) {
                val minFixed = choices[i].variants.minOfOrNull { it.fixedOverlapsCount } ?: 0
                suffix[i] = suffix[i + 1] + minFixed
            }
            return suffix
        }

        private fun recordSlotBits(bits: LongArray, id1: Long, id2: Long) {
            slotBitIndex[id1]?.let { setBit(bits, it) }
            slotBitIndex[id2]?.let { setBit(bits, it) }
        }

        private fun runSearch(
            maxSolutions: Int,
            maxVisitedNodes: Int,
            isCancelled: () -> Boolean,
        ): List<CandidateLeaf> {
            val session = SearchSession(maxSolutions, maxVisitedNodes, isCancelled)
            session.dfs(0, baseOverlapBits.copyOf(), baseOverlapsCount)
            return if (session.wasCancelled) emptyList() else session.results()
        }

        private inner class SearchSession(
            private val maxSolutions: Int,
            private val maxVisitedNodes: Int,
            private val isCancelled: () -> Boolean,
        ) {
            private val depthCount = orderedChoices.size
            private val heap =
                PriorityQueue<CandidateLeaf>(
                    maxSolutions + 1,
                    compareByDescending<CandidateLeaf> { it.overlappingSlotCount }
                        .thenByDescending { it.overlapsCount },
                )
            private val chosenVariants = IntArray(depthCount)
            private val bitsScratch =
                Array(depthCount) { d ->
                    Array(orderedChoices[d].variants.size) { LongArray(wordCount) }
                }
            private val slotScoreScratch = Array(depthCount) { d -> IntArray(orderedChoices[d].variants.size) }
            private val pairScoreScratch = Array(depthCount) { d -> IntArray(orderedChoices[d].variants.size) }
            private val orderScratch = Array(depthCount) { d -> IntArray(orderedChoices[d].variants.size) }
            private var visitedNodes = 0
            private var stopEarly = false
            var wasCancelled: Boolean = false
                private set

            fun results(): List<CandidateLeaf> = heap.toList()

            private fun shouldStop(): Boolean {
                if (stopEarly || visitedNodes >= maxVisitedNodes) return true
                if (isCancelled()) {
                    stopEarly = true
                    wasCancelled = true
                    return true
                }
                return false
            }

            fun dfs(depth: Int, currentBits: LongArray, currentOverlaps: Int) {
                if (shouldStop()) return
                visitedNodes++

                if (depth == depthCount) {
                    recordLeaf(currentBits, currentOverlaps)
                    return
                }

                val vCount = evaluateVariantsAtDepth(depth, currentBits, currentOverlaps)
                val order = orderScratch[depth]
                val depthBits = bitsScratch[depth]
                val depthSlotScores = slotScoreScratch[depth]
                val depthPairScores = pairScoreScratch[depth]
                val remainingMin = remainingMinFixedOverlaps[depth + 1]

                for (i in 0 until vCount) {
                    if (shouldStop()) return
                    val v = order[i]
                    val lbSlots = depthSlotScores[v]
                    val lbPairs = depthPairScores[v] + remainingMin
                    if (heap.size >= maxSolutions && !isStrictlyBetterThanWorst(lbSlots, lbPairs)) {
                        continue
                    }
                    chosenVariants[depth] = v
                    dfs(depth + 1, depthBits[v], depthPairScores[v])
                }
            }

            private fun recordLeaf(currentBits: LongArray, currentOverlaps: Int) {
                val slotCount = popcount(currentBits)
                if (heap.size < maxSolutions) {
                    heap.add(CandidateLeaf(chosenVariants.copyOf(), slotCount, currentOverlaps))
                } else if (isStrictlyBetterThanWorst(slotCount, currentOverlaps)) {
                    heap.poll()
                    heap.add(CandidateLeaf(chosenVariants.copyOf(), slotCount, currentOverlaps))
                }
                if (heap.size == maxSolutions && worstMatchesBaseline()) {
                    stopEarly = true
                }
            }

            private fun evaluateVariantsAtDepth(
                depth: Int,
                currentBits: LongArray,
                currentOverlaps: Int,
            ): Int {
                val variants = orderedChoices[depth].variants
                val vCount = variants.size
                val depthBits = bitsScratch[depth]
                val depthSlotScores = slotScoreScratch[depth]
                val depthPairScores = pairScoreScratch[depth]
                val order = orderScratch[depth]

                for (v in 0 until vCount) {
                    val variant = variants[v]
                    val nextBits = depthBits[v]
                    currentBits.copyInto(nextBits)
                    variant.fixedOverlapBits?.let { orInto(nextBits, it) }

                    var nextOverlaps = currentOverlaps + variant.fixedOverlapsCount
                    for (prevDepth in 0 until depth) {
                        val delta = pairOverlaps[prevDepth][chosenVariants[prevDepth]][depth][v]
                        if (delta != null) {
                            nextOverlaps += delta.count
                            delta.bits?.let { orInto(nextBits, it) }
                        }
                    }

                    depthSlotScores[v] = popcount(nextBits)
                    depthPairScores[v] = nextOverlaps
                    order[v] = v
                }

                if (vCount > 1) {
                    sortVariantOrder(order, vCount, depthSlotScores, depthPairScores)
                }
                return vCount
            }

            private fun isStrictlyBetterThanWorst(slotCount: Int, pairCount: Int): Boolean {
                val worst = heap.peek() ?: return true
                return slotCount < worst.overlappingSlotCount ||
                    (slotCount == worst.overlappingSlotCount && pairCount < worst.overlapsCount)
            }

            private fun worstMatchesBaseline(): Boolean {
                val worst = heap.peek() ?: return false
                return worst.overlappingSlotCount == baseOverlapSlotCount && worst.overlapsCount == baseOverlapsCount
            }
        }

        private fun sortVariantOrder(
            order: IntArray,
            count: Int,
            slotScores: IntArray,
            pairScores: IntArray,
        ) {
            for (i in 1 until count) {
                val key = order[i]
                val keySlots = slotScores[key]
                val keyPairs = pairScores[key]
                var j = i - 1
                while (j >= 0) {
                    val candidate = order[j]
                    val candSlots = slotScores[candidate]
                    val candPairs = pairScores[candidate]
                    val isBetter = keySlots < candSlots || (keySlots == candSlots && keyPairs < candPairs)
                    if (!isBetter) break
                    order[j + 1] = candidate
                    j--
                }
                order[j + 1] = key
            }
        }

        private fun materializeSolution(variantIndices: IntArray): ScheduleSolution {
            val labSelections = LinkedHashMap<Long, List<String>>(input.pinnedLabSelections.size + orderedChoices.size)
            labSelections.putAll(input.pinnedLabSelections)

            var chosenSlotsTotal = 0
            for (originalIdx in originalOrderToSearchDepth.indices) {
                val depth = originalOrderToSearchDepth[originalIdx]
                val choice = orderedChoices[depth]
                val variant = choice.variants[variantIndices[depth]]
                labSelections[choice.subject.id] = variant.groupNames
                chosenSlotsTotal += variant.pairedSlots.size
            }

            val totalSlots = ArrayList<Pair<Subject, ClassSlot>>(input.fixedSlots.size + chosenSlotsTotal)
            totalSlots.addAll(input.fixedSlots)
            for (originalIdx in originalOrderToSearchDepth.indices) {
                val depth = originalOrderToSearchDepth[originalIdx]
                val variant = orderedChoices[depth].variants[variantIndices[depth]]
                totalSlots.addAll(variant.pairedSlots)
            }

            return evaluateFromPresortedDays(labSelections, totalSlots, variantIndices)
        }

        private fun evaluateFromPresortedDays(
            labSelections: Map<Long, List<String>>,
            totalSlots: List<Pair<Subject, ClassSlot>>,
            variantIndices: IntArray,
        ): ScheduleSolution {
            val stats = DayEvaluationStats()
            val mergedDaySlots = ArrayList<Pair<Subject, ClassSlot>>()

            for (day in 0 until DAY_COUNT) {
                val daySlots = buildSortedDaySlots(day, variantIndices, mergedDaySlots)
                if (daySlots.isEmpty()) continue
                stats.activeDays++
                accumulateDayOverlaps(daySlots, stats)
                stats.totalGapMinutes += computeDayGapMinutes(daySlots)
            }

            val compactnessScore =
                if (stats.totalGapMinutes == 0) {
                    MAX_COMPACTNESS_SCORE
                } else {
                    MAX_COMPACTNESS_SCORE / (1.0 + stats.totalGapMinutes / MINUTES_PER_HOUR)
                }

            return ScheduleSolution(
                labSelections = labSelections,
                overlapsCount = stats.overlapsCount,
                theoryOverlapsCount = stats.theoryOverlapsCount,
                overlappingSlotIds = stats.overlappingSlotIds,
                freeDaysCount = WORK_WEEK_DAYS - stats.activeDays,
                compactnessScore = compactnessScore,
                totalSlots = totalSlots,
            )
        }

        private fun accumulateDayOverlaps(
            daySlots: List<Pair<Subject, ClassSlot>>,
            stats: DayEvaluationStats,
        ) {
            for (i in daySlots.indices) {
                val (subj1, s1) = daySlots[i]
                if (s1.isIgnored) continue
                for (j in i + 1 until daySlots.size) {
                    val (subj2, s2) = daySlots[j]
                    if (s2.startTime >= s1.endTime) break
                    if (slotsOverlapOnSameDay(subj1, s1, subj2, s2)) {
                        val isTheoryTheory = s1.entryType == EntryType.THEORY && s2.entryType == EntryType.THEORY
                        if (isTheoryTheory) {
                            stats.theoryOverlapsCount++
                        } else {
                            stats.overlapsCount++
                        }
                        stats.overlappingSlotIds.add(s1.id)
                        stats.overlappingSlotIds.add(s2.id)
                    }
                }
            }
        }

        private class DayEvaluationStats {
            var overlapsCount: Int = 0
            var theoryOverlapsCount: Int = 0
            val overlappingSlotIds: MutableSet<Long> = mutableSetOf()
            var totalGapMinutes: Int = 0
            var activeDays: Int = 0
        }

        private fun buildSortedDaySlots(
            day: Int,
            variantIndices: IntArray,
            scratch: ArrayList<Pair<Subject, ClassSlot>>,
        ): List<Pair<Subject, ClassSlot>> {
            val fixedForDay = fixedNonDummyByDay[day]
            var hasChosenForDay = false
            for (depth in orderedChoices.indices) {
                if (orderedChoices[depth].variants[variantIndices[depth]].slotsByDay[day].isNotEmpty()) {
                    hasChosenForDay = true
                    break
                }
            }
            if (!hasChosenForDay) return fixedForDay

            scratch.clear()
            scratch.addAll(fixedForDay)
            for (depth in orderedChoices.indices) {
                val chosenDaySlots = orderedChoices[depth].variants[variantIndices[depth]].slotsByDay[day]
                for (pair in chosenDaySlots) {
                    insertSortedByStartTime(scratch, pair)
                }
            }
            return scratch
        }

        private fun insertSortedByStartTime(
            list: ArrayList<Pair<Subject, ClassSlot>>,
            item: Pair<Subject, ClassSlot>,
        ) {
            val startTime = item.second.startTime
            var index = list.size
            list.add(item)
            while (index > 0 && list[index - 1].second.startTime > startTime) {
                list[index] = list[index - 1]
                index--
            }
            list[index] = item
        }

        private fun computeDayGapMinutes(daySlots: List<Pair<Subject, ClassSlot>>): Int {
            var gapMinutes = 0
            var lastEnd: LocalTime? = null
            for ((_, slot) in daySlots) {
                val prevEnd = lastEnd
                if (prevEnd != null && slot.startTime > prevEnd) {
                    gapMinutes += Duration.between(prevEnd, slot.startTime).toMinutes().toInt()
                }
                if (prevEnd == null || slot.endTime > prevEnd) {
                    lastEnd = slot.endTime
                }
            }
            return gapMinutes
        }
    }
}

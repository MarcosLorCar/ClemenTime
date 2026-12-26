package com.marcoslorcar.clementime.utils

import com.marcoslorcar.clementime.data.ClassSlot
import com.marcoslorcar.clementime.data.EntryType
import com.marcoslorcar.clementime.data.Subject
import com.marcoslorcar.clementime.data.SubjectWithSlots
import com.marcoslorcar.clementime.data.TermCodeParser
import com.marcoslorcar.clementime.data.importing.model.JsonFlatSlot
import com.marcoslorcar.clementime.data.importing.parser.isLab
import com.marcoslorcar.clementime.data.importing.parser.normalizeGroup
import com.marcoslorcar.clementime.data.importing.parser.parseDayOfWeek
import com.marcoslorcar.clementime.data.importing.parser.parseRemoteTime
import java.security.MessageDigest
import java.time.DayOfWeek
import java.time.LocalTime
import java.util.Locale

enum class DiffType {
    MODIFIED,
    ADDED,
    REMOVED,
}

data class DiffSlotSnapshot(
    val dayOfWeek: DayOfWeek,
    val startTime: LocalTime,
    val endTime: LocalTime,
    val entryType: EntryType = EntryType.THEORY,
    val classroom: String? = null,
    val professor: String? = null,
    val labGroupName: String? = null,
)

data class SlotDiff(
    val subjectCode: String,
    val subjectName: String,
    val changeType: DiffType,
    val subjectKey: String = "",
    val oldSlot: DiffSlotSnapshot? = null,
    val newSlot: DiffSlotSnapshot? = null,
    val subjectColor: Int? = null,
    val isSubjectMissingUpstream: Boolean = false,
)

data class RemoteScheduleEvaluation(
    val diffs: List<SlotDiff>,
    val currentSubjectHashes: Map<String, String>,
)

object ScheduleDiffChecker {

    private val COMBINING_DIACRITICAL_MARKS = Regex("\\p{InCombiningDiacriticalMarks}+")

    private class IndexedRemoteSlot(
        val originalIndex: Int,
        val slot: JsonFlatSlot,
    ) {
        private var cachedNormalizedGroup: String? = null

        fun normalizedGroup(): String =
            cachedNormalizedGroup ?: normalizeGroup(slot.grupo).also { cachedNormalizedGroup = it }
    }

    private class RemoteSlotIndex(
        val byCode: Map<String, List<IndexedRemoteSlot>>,
        val byAsignatura: Map<String, List<IndexedRemoteSlot>>,
    ) {
        fun candidatesFor(codeNorm: String, nameNorm: String): List<IndexedRemoteSlot> {
            val codeMatches = if (codeNorm.isNotBlank()) byCode[codeNorm] else null
            val asignaturaByCodeMatches = if (codeNorm.isNotBlank()) byAsignatura[codeNorm] else null
            val asignaturaByNameMatches =
                if (nameNorm.isNotBlank() && nameNorm != codeNorm) {
                    byAsignatura[nameNorm]
                } else {
                    null
                }

            val nonEmptyCount =
                (if (codeMatches != null) 1 else 0) +
                    (if (asignaturaByCodeMatches != null) 1 else 0) +
                    (if (asignaturaByNameMatches != null) 1 else 0)

            if (nonEmptyCount <= 1) {
                return codeMatches ?: asignaturaByCodeMatches ?: asignaturaByNameMatches.orEmpty()
            }

            val totalSize =
                (codeMatches?.size ?: 0) + (asignaturaByCodeMatches?.size ?: 0) + (asignaturaByNameMatches?.size ?: 0)
            val seenIndices = HashSet<Int>(totalSize)
            val merged = ArrayList<IndexedRemoteSlot>(totalSize)

            fun addBucket(bucket: List<IndexedRemoteSlot>?) {
                if (bucket == null) return
                for (entry in bucket) {
                    if (seenIndices.add(entry.originalIndex)) {
                        merged.add(entry)
                    }
                }
            }

            addBucket(codeMatches)
            addBucket(asignaturaByCodeMatches)
            addBucket(asignaturaByNameMatches)
            merged.sortBy { it.originalIndex }
            return merged
        }
    }

    private data class ParsedRemoteSlot(
        val dayOfWeek: DayOfWeek,
        val startTime: LocalTime,
        val endTime: LocalTime,
        val classroom: String,
        val professor: String,
        val isLab: Boolean,
        val labGroupName: String,
    )

    fun subjectKey(subjectCode: String, subjectName: String, courseGroup: String?): String {
        val idPart = normalizeText(subjectCode.ifBlank { subjectName })
        val groupPart = normalizeGroup(courseGroup)
        return "${idPart}__${groupPart}"
    }

    fun computeRemoteSubjectHashes(
        existingSubjects: List<SubjectWithSlots>,
        remoteSlots: List<JsonFlatSlot>,
        currentSemester: Int,
    ): Map<String, String> {
        val remoteIndex = buildRemoteSlotIndex(remoteSlots, currentSemester)
        val activeSubjects = existingSubjects.filter { it.subject.isActive }
        val hashes = LinkedHashMap<String, String>(activeSubjects.size)

        for (subjectWithSlots in activeSubjects) {
            val subject = subjectWithSlots.subject
            val key = subjectKey(subject.code, subject.name, subject.courseGroup)
            val parsedRemoteSlots = matchAndParseRemoteSlots(subject, remoteIndex)
            hashes[key] = hashParsedSlots(parsedRemoteSlots)
        }
        return hashes
    }

    fun findDiffs(
        existingSubjects: List<SubjectWithSlots>,
        remoteSlots: List<JsonFlatSlot>,
        currentSemester: Int,
        previousRemoteSubjectHashes: Map<String, String> = emptyMap(),
    ): List<SlotDiff> =
        evaluateRemoteSchedule(
                existingSubjects = existingSubjects,
                remoteSlots = remoteSlots,
                currentSemester = currentSemester,
                previousRemoteSubjectHashes = previousRemoteSubjectHashes,
            )
            .diffs

    fun evaluateRemoteSchedule(
        existingSubjects: List<SubjectWithSlots>,
        remoteSlots: List<JsonFlatSlot>,
        currentSemester: Int,
        previousRemoteSubjectHashes: Map<String, String> = emptyMap(),
    ): RemoteScheduleEvaluation {
        val remoteIndex = buildRemoteSlotIndex(remoteSlots, currentSemester)
        val activeSubjects = existingSubjects.filter { it.subject.isActive }
        val diffs = mutableListOf<SlotDiff>()
        val currentRemoteHashes = LinkedHashMap<String, String>(activeSubjects.size)

        for (subjectWithSlots in activeSubjects) {
            val subject = subjectWithSlots.subject
            val existingSlots = subjectWithSlots.slots
            val key = subjectKey(subject.code, subject.name, subject.courseGroup)
            val parsedRemoteSlots = matchAndParseRemoteSlots(subject, remoteIndex)
            val currentRemoteHash = hashParsedSlots(parsedRemoteSlots)
            currentRemoteHashes[key] = currentRemoteHash

            // If this subject's upstream remote slots have not changed since the last known
            // remote snapshot, any discrepancy in Room is a deliberate manual edit by the user.
            val previousRemoteHash = previousRemoteSubjectHashes[key]
            if (!previousRemoteHash.isNullOrBlank() && previousRemoteHash == currentRemoteHash) {
                continue
            }

            diffs.addAll(
                diffSubjectSlots(
                    subject = subject,
                    key = key,
                    existingSlots = existingSlots,
                    parsedRemoteSlots = parsedRemoteSlots,
                )
            )
        }

        return RemoteScheduleEvaluation(
            diffs = diffs,
            currentSubjectHashes = currentRemoteHashes,
        )
    }

    private fun diffSubjectSlots(
        subject: Subject,
        key: String,
        existingSlots: List<ClassSlot>,
        parsedRemoteSlots: List<ParsedRemoteSlot>,
    ): List<SlotDiff> {
        val diffs = mutableListOf<SlotDiff>()
        val isSubjectMissingUpstream = parsedRemoteSlots.isEmpty() && existingSlots.isNotEmpty()
        val subjectCode = subject.code.ifBlank { subject.name }

        val localMatched = BooleanArray(existingSlots.size)
        val remoteMatched = BooleanArray(parsedRemoteSlots.size)

        // 1. Exact matches (no diff)
        for (localIndex in existingSlots.indices) {
            val local = existingSlots[localIndex]
            for (remoteIndex in parsedRemoteSlots.indices) {
                if (!remoteMatched[remoteIndex] && isExactMatch(local, parsedRemoteSlots[remoteIndex])) {
                    localMatched[localIndex] = true
                    remoteMatched[remoteIndex] = true
                    break
                }
            }
        }

        // 2. Modified matches (same day & lab type, or same time & lab type)
        for (localIndex in existingSlots.indices) {
            if (localMatched[localIndex]) continue
            val local = existingSlots[localIndex]
            val remoteIndex = findModifiedMatchIndex(local, parsedRemoteSlots, remoteMatched)
            if (remoteIndex >= 0) {
                localMatched[localIndex] = true
                remoteMatched[remoteIndex] = true
                val remoteMatch = parsedRemoteSlots[remoteIndex]

                diffs.add(
                    SlotDiff(
                        subjectCode = subjectCode,
                        subjectName = subject.name,
                        changeType = DiffType.MODIFIED,
                        subjectKey = key,
                        oldSlot = local.toDiffSnapshot(),
                        newSlot = remoteMatch.toDiffSnapshot(),
                        subjectColor = subject.color,
                    )
                )
            }
        }

        // 3. Removed slots
        for (localIndex in existingSlots.indices) {
            if (localMatched[localIndex]) continue
            val local = existingSlots[localIndex]
            diffs.add(
                SlotDiff(
                    subjectCode = subjectCode,
                    subjectName = subject.name,
                    changeType = DiffType.REMOVED,
                    subjectKey = key,
                    oldSlot = local.toDiffSnapshot(),
                    newSlot = null,
                    subjectColor = subject.color,
                    isSubjectMissingUpstream = isSubjectMissingUpstream,
                )
            )
        }

        // 4. Added slots
        for (remoteIndex in parsedRemoteSlots.indices) {
            if (remoteMatched[remoteIndex]) continue
            val remote = parsedRemoteSlots[remoteIndex]
            diffs.add(
                SlotDiff(
                    subjectCode = subjectCode,
                    subjectName = subject.name,
                    changeType = DiffType.ADDED,
                    subjectKey = key,
                    oldSlot = null,
                    newSlot = remote.toDiffSnapshot(),
                    subjectColor = subject.color,
                )
            )
        }

        return diffs
    }

    private fun isExactMatch(local: ClassSlot, remote: ParsedRemoteSlot): Boolean =
        local.dayOfWeek == remote.dayOfWeek &&
            local.startTime == remote.startTime &&
            local.endTime == remote.endTime &&
            local.classroom.orEmpty().trim() == remote.classroom &&
            local.professor.orEmpty().trim() == remote.professor &&
            (local.entryType == EntryType.LAB) == remote.isLab

    private fun findModifiedMatchIndex(
        local: ClassSlot,
        parsedRemoteSlots: List<ParsedRemoteSlot>,
        remoteMatched: BooleanArray,
    ): Int {
        val localIsLab = local.entryType == EntryType.LAB
        var sameTimeMatch = -1
        var firstFallback = -1
        for (index in parsedRemoteSlots.indices) {
            val remote = parsedRemoteSlots[index]
            if (remoteMatched[index] || remote.isLab != localIsLab) continue
            if (remote.dayOfWeek == local.dayOfWeek) return index
            if (sameTimeMatch < 0 && remote.startTime == local.startTime && remote.endTime == local.endTime) {
                sameTimeMatch = index
            }
            if (firstFallback < 0) {
                firstFallback = index
            }
        }
        return if (sameTimeMatch >= 0) sameTimeMatch else firstFallback
    }

    private fun ClassSlot.toDiffSnapshot(): DiffSlotSnapshot =
        DiffSlotSnapshot(
            dayOfWeek = dayOfWeek,
            startTime = startTime,
            endTime = endTime,
            entryType = entryType,
            classroom = classroom?.trim()?.ifEmpty { null },
            professor = professor?.trim()?.ifEmpty { null },
            labGroupName = labGroupName?.trim()?.ifEmpty { null },
        )

    private fun ParsedRemoteSlot.toDiffSnapshot(): DiffSlotSnapshot =
        DiffSlotSnapshot(
            dayOfWeek = dayOfWeek,
            startTime = startTime,
            endTime = endTime,
            entryType = if (isLab) EntryType.LAB else EntryType.THEORY,
            classroom = classroom.ifBlank { null },
            professor = professor.ifBlank { null },
            labGroupName = labGroupName.ifBlank { null },
        )

    private fun buildRemoteSlotIndex(
        remoteSlots: List<JsonFlatSlot>,
        currentSemester: Int,
    ): RemoteSlotIndex {
        val byCode = HashMap<String, MutableList<IndexedRemoteSlot>>()
        val byAsignatura = HashMap<String, MutableList<IndexedRemoteSlot>>()
        var semesterIndex = 0

        for (slot in remoteSlots) {
            if (!TermCodeParser.matchesSemester(slot.cuatrimestre, currentSemester)) continue
            val entry = IndexedRemoteSlot(originalIndex = semesterIndex++, slot = slot)
            val codeNorm = normalizeText(slot.codigo)
            val asignaturaNorm = normalizeText(slot.asignatura)
            if (codeNorm.isNotBlank()) {
                byCode.getOrPut(codeNorm) { mutableListOf() }.add(entry)
            }
            if (asignaturaNorm.isNotBlank()) {
                byAsignatura.getOrPut(asignaturaNorm) { mutableListOf() }.add(entry)
            }
        }

        return RemoteSlotIndex(byCode = byCode, byAsignatura = byAsignatura)
    }

    private fun matchAndParseRemoteSlots(
        subject: Subject,
        remoteIndex: RemoteSlotIndex,
    ): List<ParsedRemoteSlot> {
        val codeNorm = normalizeText(subject.code)
        val nameNorm = normalizeText(subject.name)
        val candidates = remoteIndex.candidatesFor(codeNorm, nameNorm)
        if (candidates.isEmpty()) return emptyList()

        val subjectCourseGroupBlank = subject.courseGroup.isNullOrBlank()
        val subjectGroupNorm = if (subjectCourseGroupBlank) "" else normalizeGroup(subject.courseGroup)
        val selectedLabGroup = subject.selectedLabGroup?.takeIf { it.isNotBlank() }
        val parsed = ArrayList<ParsedRemoteSlot>(candidates.size)

        for (entry in candidates) {
            val rSlot = entry.slot
            val groupMatch =
                subjectCourseGroupBlank ||
                    rSlot.grupo.isBlank() ||
                    matchesNormalizedGroup(subjectGroupNorm, entry.normalizedGroup())
            if (!groupMatch) continue

            val parsedSlot =
                ParsedRemoteSlot(
                    dayOfWeek = parseDayOfWeek(rSlot.dia),
                    startTime = parseRemoteTime(rSlot.horaInicio),
                    endTime = parseRemoteTime(rSlot.horaFin),
                    classroom = rSlot.aula.trim(),
                    professor = rSlot.profesor.trim(),
                    isLab = rSlot.isLab(),
                    labGroupName = rSlot.grupoPracticas.trim(),
                )
            if (parsedSlot.matchesLabGroup(selectedLabGroup)) {
                parsed.add(parsedSlot)
            }
        }

        return parsed
    }

    private fun ParsedRemoteSlot.matchesLabGroup(selectedGroup: String?): Boolean {
        if (!isLab || selectedGroup == null || labGroupName.isBlank()) return true
        return labGroupName.equals(selectedGroup, ignoreCase = true)
    }

    private fun matchesNormalizedGroup(subjectGroupNorm: String, remoteGroupNorm: String): Boolean =
        subjectGroupNorm == remoteGroupNorm ||
            (subjectGroupNorm.isNotBlank() && remoteGroupNorm.contains(subjectGroupNorm)) ||
            (remoteGroupNorm.isNotBlank() && subjectGroupNorm.contains(remoteGroupNorm))

    private fun hashParsedSlots(slots: List<ParsedRemoteSlot>): String {
        val canonical =
            slots
                .sortedWith(
                    compareBy(
                        ParsedRemoteSlot::dayOfWeek,
                        ParsedRemoteSlot::startTime,
                        ParsedRemoteSlot::endTime,
                        ParsedRemoteSlot::isLab,
                        ParsedRemoteSlot::labGroupName,
                        ParsedRemoteSlot::classroom,
                        ParsedRemoteSlot::professor,
                    )
                )
                .joinToString("\n") { slot ->
                    "${slot.dayOfWeek.value}|${slot.startTime}|${slot.endTime}|${slot.classroom}|${slot.professor}|${slot.isLab}|${slot.labGroupName}"
                }
        val digest = MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(Locale.ROOT, it) }
    }

    private fun normalizeText(text: String?): String {
        if (text.isNullOrBlank()) return ""
        val nfkd = java.text.Normalizer.normalize(text.trim(), java.text.Normalizer.Form.NFD)
        return COMBINING_DIACRITICAL_MARKS.replace(nfkd, "").uppercase()
    }
}

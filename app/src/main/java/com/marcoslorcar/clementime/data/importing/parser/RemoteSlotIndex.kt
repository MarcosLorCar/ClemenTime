package com.marcoslorcar.clementime.data.importing.parser

import com.marcoslorcar.clementime.data.TermCodeParser
import com.marcoslorcar.clementime.data.importing.model.JsonFlatSlot

internal class IndexedRemoteSlot(
    val originalIndex: Int,
    val slot: JsonFlatSlot,
) {
    private var cachedNormalizedGroup: String? = null

    fun normalizedGroup(): String =
        cachedNormalizedGroup ?: normalizeGroup(slot.grupo).also { cachedNormalizedGroup = it }
}

internal class RemoteSlotIndex
private constructor(
    private val byCode: Map<String, List<IndexedRemoteSlot>>,
    private val byAsignatura: Map<String, List<IndexedRemoteSlot>>,
    val hasSemesterSlots: Boolean,
    private val isValidKey: (String) -> Boolean,
) {
    fun candidatesFor(codeKey: String, nameKey: String): List<IndexedRemoteSlot> {
        val codeValid = isValidKey(codeKey)
        val codeMatches = if (codeValid) byCode[codeKey] else null
        val asignaturaByCodeMatches = if (codeValid) byAsignatura[codeKey] else null
        val asignaturaByNameMatches =
            if (isValidKey(nameKey) && nameKey != codeKey) {
                byAsignatura[nameKey]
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

    companion object {
        fun from(
            slots: List<JsonFlatSlot>,
            semester: Int,
            normalizeKey: (String?) -> String,
            isValidKey: (String) -> Boolean = String::isNotEmpty,
        ): RemoteSlotIndex {
            val byCode = HashMap<String, MutableList<IndexedRemoteSlot>>()
            val byAsignatura = HashMap<String, MutableList<IndexedRemoteSlot>>()
            var semesterIndex = 0

            for (slot in slots) {
                if (!TermCodeParser.matchesSemester(slot.cuatrimestre, semester)) continue
                val entry = IndexedRemoteSlot(originalIndex = semesterIndex++, slot = slot)
                val codeKey = normalizeKey(slot.codigo)
                val asignaturaKey = normalizeKey(slot.asignatura)
                if (isValidKey(codeKey)) {
                    byCode.getOrPut(codeKey) { mutableListOf() }.add(entry)
                }
                if (isValidKey(asignaturaKey)) {
                    byAsignatura.getOrPut(asignaturaKey) { mutableListOf() }.add(entry)
                }
            }

            return RemoteSlotIndex(
                byCode = byCode,
                byAsignatura = byAsignatura,
                hasSemesterSlots = semesterIndex > 0,
                isValidKey = isValidKey,
            )
        }
    }
}

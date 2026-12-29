package com.marcoslorcar.clementime.data.importing.parser

import com.marcoslorcar.clementime.data.importing.model.JsonFlatSlot
import java.text.Normalizer
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteSlotIndexTest {

    private val combiningDiacriticalMarks = Regex("\\p{InCombiningDiacriticalMarks}+")

    private fun importNormalize(value: String?): String = value?.trim()?.lowercase(Locale.ROOT).orEmpty()

    private fun diffNormalize(value: String?): String {
        if (value.isNullOrBlank()) return ""
        val nfd = Normalizer.normalize(value.trim(), Normalizer.Form.NFD)
        return combiningDiacriticalMarks.replace(nfd, "").uppercase()
    }

    private fun slot(
        cuatrimestre: String = "1C",
        codigo: String? = "SO",
        asignatura: String = "Sistemas Operativos",
        grupo: String = "1A",
        aula: String = "A1",
    ): JsonFlatSlot =
        JsonFlatSlot(
            grupo = grupo,
            cuatrimestre = cuatrimestre,
            dia = "Lunes",
            horaInicio = "09:00",
            horaFin = "10:30",
            codigo = codigo,
            asignatura = asignatura,
            tipo = "Teoría",
            aula = aula,
        )

    @Test
    fun from_filtersBySemesterAndSetsHasSemesterSlots() {
        val slots =
            listOf(
                slot(cuatrimestre = "2C", codigo = "SO", asignatura = "Sistemas Operativos", aula = "A2"),
                slot(cuatrimestre = "1C", codigo = "SO", asignatura = "Sistemas Operativos", aula = "A1"),
                slot(cuatrimestre = "ANUAL", codigo = "TFG", asignatura = "Trabajo Fin de Grado", aula = "A3"),
            )

        val semester1 = RemoteSlotIndex.from(slots, semester = 1, normalizeKey = ::importNormalize)
        val semester2 = RemoteSlotIndex.from(slots, semester = 2, normalizeKey = ::importNormalize)
        val semester3 = RemoteSlotIndex.from(slots, semester = 3, normalizeKey = ::importNormalize)

        assertTrue(semester1.hasSemesterSlots)
        assertEquals(listOf("A1"), semester1.candidatesFor("so", "sistemas operativos").map { it.slot.aula })
        assertEquals(listOf("A3"), semester1.candidatesFor("tfg", "trabajo fin de grado").map { it.slot.aula })

        assertTrue(semester2.hasSemesterSlots)
        assertEquals(listOf("A2"), semester2.candidatesFor("so", "sistemas operativos").map { it.slot.aula })

        assertFalse(semester3.hasSemesterSlots)
        assertTrue(semester3.candidatesFor("so", "sistemas operativos").isEmpty())
    }

    @Test
    fun hasSemesterSlots_isTrueEvenWhenMatchingSemesterSlotsHaveBlankKeys() {
        val slots = listOf(slot(cuatrimestre = "1C", codigo = null, asignatura = "   ", aula = "A1"))

        val index =
            RemoteSlotIndex.from(
                slots = slots,
                semester = 1,
                normalizeKey = ::importNormalize,
                isValidKey = String::isNotEmpty,
            )

        assertTrue(index.hasSemesterSlots)
        assertTrue(index.candidatesFor("", "").isEmpty())
    }

    @Test
    fun candidatesFor_deduplicatesAcrossAllThreeBucketsInAscendingOriginalOrder() {
        val slots =
            listOf(
                slot(codigo = null, asignatura = "Sistemas Operativos", aula = "A1"),
                slot(codigo = "so", asignatura = "Sistemas Operativos", aula = "A2"),
                slot(codigo = "SO", asignatura = "SO", aula = "A3"),
                slot(codigo = "OTHER", asignatura = "SO", aula = "A4"),
                slot(codigo = "SO", asignatura = "Other Name", aula = "A5"),
                slot(codigo = "SO", asignatura = "Sistemas Operativos", aula = "A6"),
            )

        val index =
            RemoteSlotIndex.from(
                slots = slots,
                semester = 1,
                normalizeKey = ::importNormalize,
                isValidKey = String::isNotEmpty,
            )

        val candidates = index.candidatesFor(codeKey = "so", nameKey = "sistemas operativos")

        assertEquals(listOf("A1", "A2", "A3", "A4", "A5", "A6"), candidates.map { it.slot.aula })
        assertEquals(listOf(0, 1, 2, 3, 4, 5), candidates.map { it.originalIndex })
    }

    @Test
    fun candidatesFor_preservesDistinctDuplicateSlotsAndSingleBucketFastPath() {
        val first = slot(codigo = "CALC", asignatura = "Cálculo", aula = "A1")
        val duplicate = first.copy()
        val index =
            RemoteSlotIndex.from(
                slots = listOf(first, duplicate),
                semester = 1,
                normalizeKey = ::importNormalize,
                isValidKey = String::isNotEmpty,
            )

        val byCodeOnly = index.candidatesFor(codeKey = "calc", nameKey = "")
        assertEquals(2, byCodeOnly.size)
        assertEquals(listOf(0, 1), byCodeOnly.map { it.originalIndex })

        val sameCodeAndName = index.candidatesFor(codeKey = "calc", nameKey = "calc")
        assertEquals(2, sameCodeAndName.size)
        assertEquals(listOf(0, 1), sameCodeAndName.map { it.originalIndex })
    }

    @Test
    fun from_preservesImportRepositoryLowercaseNormalizationStrategy() {
        val slots = listOf(slot(codigo = "  ÁlG-1  ", asignatura = "  Álgebra Lineal ", aula = "A1"))
        val index =
            RemoteSlotIndex.from(
                slots = slots,
                semester = 1,
                normalizeKey = ::importNormalize,
                isValidKey = String::isNotEmpty,
            )

        assertEquals(
            listOf("A1"),
            index.candidatesFor(codeKey = importNormalize("álg-1"), nameKey = "").map { it.slot.aula },
        )
        assertTrue(index.candidatesFor(codeKey = "alg-1", nameKey = "algebra lineal").isEmpty())
    }

    @Test
    fun from_preservesScheduleDiffCheckerDiacriticStrippedNormalizationStrategy() {
        val slots =
            listOf(
                slot(codigo = "", asignatura = "  Cálculo I ", aula = "A1"),
                slot(codigo = "  álg ", asignatura = "Álgebra", aula = "A2"),
            )
        val index =
            RemoteSlotIndex.from(
                slots = slots,
                semester = 1,
                normalizeKey = ::diffNormalize,
                isValidKey = String::isNotBlank,
            )

        assertEquals(
            listOf("A1"),
            index.candidatesFor(codeKey = diffNormalize("CALC1"), nameKey = diffNormalize("Calculo I")).map {
                it.slot.aula
            },
        )
        assertEquals(
            listOf("A2"),
            index.candidatesFor(codeKey = diffNormalize("ALG"), nameKey = diffNormalize("Algebra")).map {
                it.slot.aula
            },
        )
        assertTrue(index.candidatesFor(codeKey = "   ", nameKey = "   ").isEmpty())
    }

    @Test
    fun indexedRemoteSlot_lazilyNormalizesAndCachesGroup() {
        val entry = IndexedRemoteSlot(originalIndex = 0, slot = slot(grupo = "Grado 1º-A Bilingüe"))

        val first = entry.normalizedGroup()
        val second = entry.normalizedGroup()

        assertEquals("1A", first)
        assertSame(first, second)
    }
}

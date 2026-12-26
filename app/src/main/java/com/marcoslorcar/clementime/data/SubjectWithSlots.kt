package com.marcoslorcar.clementime.data

import androidx.room.Embedded
import androidx.room.Relation

data class SubjectWithSlots(
    @Embedded val subject: Subject,
    @Relation(
        parentColumn = "id",
        entityColumn = "subjectId",
    )
    val slots: List<ClassSlot>,
) {
    /**
     * Returns slots visible for this subject's currently selected lab group: all theory slots, all slots when no lab
     * group is selected, or lab slots matching [Subject.selectedLabGroup].
     */
    fun visibleSlots(): List<ClassSlot> = slots.filter { slot ->
        slot.entryType == EntryType.THEORY ||
            subject.selectedLabGroup == null ||
            slot.labGroupName == subject.selectedLabGroup
    }
}

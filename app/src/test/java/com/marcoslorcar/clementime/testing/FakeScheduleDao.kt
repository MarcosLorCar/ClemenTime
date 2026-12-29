package com.marcoslorcar.clementime.testing

import com.marcoslorcar.clementime.data.ActiveSlotTimeBounds
import com.marcoslorcar.clementime.data.AttachedFileItem
import com.marcoslorcar.clementime.data.ClassSlot
import com.marcoslorcar.clementime.data.Exam
import com.marcoslorcar.clementime.data.ExamSyncSubject
import com.marcoslorcar.clementime.data.ExamWithSubject
import com.marcoslorcar.clementime.data.ScheduleDao
import com.marcoslorcar.clementime.data.SemesterSubjectCount
import com.marcoslorcar.clementime.data.Subject
import com.marcoslorcar.clementime.data.SubjectWithSlots
import com.marcoslorcar.clementime.data.importing.model.RemoteExamItem
import com.marcoslorcar.clementime.data.importing.repository.ExamSyncReconciler
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

class FakeScheduleDao(
    initialSubjects: List<SubjectWithSlots> = emptyList(),
    initialExams: List<Exam> = emptyList(),
) : ScheduleDao {

    val subjects = mutableListOf<Subject>()
    val slots = mutableListOf<ClassSlot>()
    val subjectsFlow = MutableStateFlow(initialSubjects)
    private val examsFlow = MutableStateFlow(initialExams)
    private val examOrder = compareBy(Exam::date, Exam::startTime, Exam::id)
    private var nextExamId = (initialExams.maxOfOrNull { it.id } ?: 0) + 1

    val upsertedSubjects = mutableListOf<Pair<Subject, List<ClassSlot>>>()
    val deletedSubjectIds = mutableListOf<Long>()
    val updatedActiveStatus = mutableMapOf<Long, Boolean>()
    val updatedIgnoredStatus = mutableMapOf<Long, Boolean>()
    val bulkUpdatedActiveStatus = mutableMapOf<List<Long>, Boolean>()
    var deleteAllSubjectsCalled = false
    var deleteSubjectsByIdsCalledWith: List<Long>? = null
    var updateSelectedLabGroupsCalledWith: Map<Long, String?>? = null
    var updateSubjectActiveStatusCallCount = 0
    var updateSelectedLabGroupCallCount = 0
    var updateSubjectNotesCallCount = 0
    var updateSubjectAttachedFilesCallCount = 0
    var getSubjectWithSlotsByIdCallCount = 0
    var deleteSlotsForSubjectCallCount = 0
    var insertSlotsCallCount = 0
    var upsertSubjectWithSlotsCallCount = 0
    var upsertSubjectsWithSlotsCallCount = 0
    var applySubjectSlotUpdatesCallCount = 0
    var getAllActiveSubjectsWithSlotsCallCount = 0
    var getActiveSubjectsWithSlotsBySemesterCallCount = 0
    var getAllSubjectsWithSlotsBySemesterCallCount = 0
    var getAllSubjectsWithSlotsCalls = 0
    var getAllSubjectsCalls = 0
    var getSubjectsForExamSyncCalls = 0
    var observeSubjectSemestersCalls = 0
    var observeSubjectCountsBySemesterCalls = 0
    var getActiveSemestersCalls = 0
    var hasAnySubjectsCalls = 0
    var getActiveVisibleSlotTimeBoundsCalls = 0
    val activeSubjectsBySemesterCalls = mutableListOf<Int>()
    val allSubjectsBySemesterCalls = mutableListOf<Int>()

    init {
        initialSubjects.forEach { (subject, subjectSlots) ->
            subjects.add(subject)
            slots.addAll(subjectSlots)
        }
    }

    override fun getAllSubjectsWithSlots(): Flow<List<SubjectWithSlots>> {
        getAllSubjectsWithSlotsCalls++
        return subjectsFlow
    }

    override suspend fun getAllSubjects(): List<Subject> {
        getAllSubjectsCalls++
        return subjects.sortedBy { it.name }
    }

    override fun observeVisibleExamsBySemester(semester: Int): Flow<List<ExamWithSubject>> =
        combine(subjectsFlow, examsFlow) { subjectRows, examRows ->
            val active =
                subjectRows.map { it.subject }.filter { it.isActive && it.semester == semester }.associateBy { it.id }
            examRows
                .filterNot { it.isHidden }
                .sortedWith(examOrder)
                .mapNotNull { exam ->
                    active[exam.subjectId]?.let { ExamWithSubject(exam, it.name, it.color) }
                }
        }

    override fun observeExamsForSubject(subjectId: Long): Flow<List<Exam>> = examsFlow.map { exams ->
        exams.filter { it.subjectId == subjectId }.sortedWith(examOrder)
    }

    override suspend fun getSubjectsForExamSync(): List<ExamSyncSubject> {
        getSubjectsForExamSyncCalls++
        return subjects.map { subject ->
            ExamSyncSubject(
                id = subject.id,
                code = subject.code,
                name = subject.name,
                semester = subject.semester,
                isActive = subject.isActive,
            )
        }
    }

    override suspend fun getRemoteExams(): List<Exam> = examsFlow.value.filter { it.isFromRemote }

    override suspend fun insertExamRows(exams: List<Exam>): List<Long> {
        var generatedId = nextExamId
        val inserted = exams.map { exam ->
            val id = exam.id.takeIf { it != 0L } ?: generatedId
            generatedId = maxOf(generatedId, id + 1)
            exam.copy(id = id)
        }
        saveExamRows(examsFlow.value + inserted)
        nextExamId = generatedId
        return inserted.map { it.id }
    }

    override suspend fun updateExamRows(exams: List<Exam>) {
        val byId = exams.associateBy { it.id }
        saveExamRows(examsFlow.value.map { byId[it.id] ?: it })
    }

    override suspend fun updateManualExam(
        examId: Long,
        subjectId: Long,
        convocatoria: String,
        date: LocalDate,
        startTime: LocalTime,
        rooms: String,
        notes: String,
    ) {
        val updated =
            examsFlow.value.map { exam ->
                if (exam.id != examId || exam.isFromRemote) exam
                else
                    exam.copy(
                        subjectId = subjectId,
                        convocatoria = convocatoria,
                        date = date,
                        startTime = startTime,
                        rooms = rooms,
                        notes = notes,
                    )
            }
        saveExamRows(updated)
    }

    override suspend fun deleteManualExamById(examId: Long) {
        examsFlow.value = examsFlow.value.filterNot { it.id == examId && !it.isFromRemote }
    }

    override suspend fun setRemoteExamHidden(examId: Long, isHidden: Boolean) {
        examsFlow.value =
            examsFlow.value.map { exam ->
                if (exam.id == examId && exam.isFromRemote) exam.copy(isHidden = isHidden) else exam
            }
    }

    override suspend fun deleteRemoteExamById(examId: Long) {
        examsFlow.value = examsFlow.value.filterNot { it.id == examId && it.isFromRemote }
    }

    override suspend fun reconcileRemoteExams(remoteExams: List<RemoteExamItem>, today: LocalDate): List<String> {
        val reconciliation =
            ExamSyncReconciler.reconcile(getSubjectsForExamSync(), getRemoteExams(), remoteExams, today)
        val updates = reconciliation.updates.associateBy { it.id }
        val retained = examsFlow.value.filterNot { it.id in reconciliation.deletedExamIds }.map { updates[it.id] ?: it }
        val inserted = reconciliation.inserts.mapIndexed { index, exam -> exam.copy(id = nextExamId + index) }
        saveExamRows(retained + inserted)
        nextExamId += inserted.size
        return reconciliation.changedSubjectNames
    }

    private fun saveExamRows(rows: List<Exam>) {
        val subjectIds = subjects.map { it.id }.toSet()
        val keys = rows.mapNotNull { exam -> exam.remoteKey?.let { exam.subjectId to it } }
        require(rows.all { it.subjectId in subjectIds }) { "Exam subject must exist" }
        require(rows.map { it.id }.toSet().size == rows.size) { "Exam IDs must be unique" }
        require(keys.toSet().size == keys.size) { "Remote exam keys must be unique per subject" }
        examsFlow.value = rows
    }

    override fun getAllSubjectsWithSlotsBySemester(semester: Int): Flow<List<SubjectWithSlots>> {
        getAllSubjectsWithSlotsBySemesterCallCount++
        allSubjectsBySemesterCalls.add(semester)
        return subjectsFlow.map { list -> list.filter { it.subject.semester == semester } }
    }

    override fun getActiveSubjectsWithSlotsBySemester(semester: Int): Flow<List<SubjectWithSlots>> {
        getActiveSubjectsWithSlotsBySemesterCallCount++
        activeSubjectsBySemesterCalls.add(semester)
        return subjectsFlow.map { list -> list.filter { it.subject.semester == semester && it.subject.isActive } }
    }

    override fun observeSubjectSemesters(): Flow<List<Int>> {
        observeSubjectSemestersCalls++
        return subjectsFlow.map { list -> list.map { it.subject.semester }.distinct() }
    }

    override fun observeSubjectCountsBySemester(): Flow<List<SemesterSubjectCount>> {
        observeSubjectCountsBySemesterCalls++
        return subjectsFlow
            .map { list ->
                list
                    .groupingBy { it.subject.semester }
                    .eachCount()
                    .entries
                    .sortedBy { it.key }
                    .map { (semester, count) -> SemesterSubjectCount(semester = semester, count = count) }
            }
            .distinctUntilChanged()
    }

    override suspend fun getActiveSemesters(): List<Int> {
        getActiveSemestersCalls++
        return subjectsFlow.value.filter { it.subject.isActive }.map { it.subject.semester }.distinct()
    }

    override suspend fun hasAnySubjects(): Boolean {
        hasAnySubjectsCalls++
        return subjectsFlow.value.isNotEmpty()
    }

    override suspend fun getActiveVisibleSlotTimeBounds(): ActiveSlotTimeBounds? {
        getActiveVisibleSlotTimeBoundsCalls++
        val visibleSlots = subjectsFlow.value.filter { it.subject.isActive }.flatMap { it.visibleSlots() }
        return ActiveSlotTimeBounds(
            earliestStart = visibleSlots.minOfOrNull { it.startTime },
            latestEnd = visibleSlots.maxOfOrNull { it.endTime },
        )
    }

    override suspend fun getAllActiveSubjectsWithSlots(): List<SubjectWithSlots> {
        getAllActiveSubjectsWithSlotsCallCount++
        return subjectsFlow.value.filter { it.subject.isActive }.sortedBy { it.subject.name }
    }

    override fun getSubjectWithSlotsById(subjectId: Long): Flow<SubjectWithSlots?> {
        getSubjectWithSlotsByIdCallCount++
        val found = subjects.find { it.id == subjectId }
        val foundSlots = slots.filter { it.subjectId == subjectId }
        return flowOf(found?.let { SubjectWithSlots(it, foundSlots) })
    }

    override suspend fun updateSubjectActiveStatus(subjectId: Long, isActive: Boolean) {
        updateSubjectActiveStatusCallCount++
        updatedActiveStatus[subjectId] = isActive
        val index = subjects.indexOfFirst { it.id == subjectId }
        if (index >= 0) {
            subjects[index] = subjects[index].copy(isActive = isActive)
        }
        subjectsFlow.value =
            subjectsFlow.value.map { sws ->
                if (sws.subject.id == subjectId) {
                    sws.copy(subject = sws.subject.copy(isActive = isActive))
                } else {
                    sws
                }
            }
    }

    override suspend fun updateSelectedLabGroup(subjectId: Long, labGroup: String?) {
        updateSelectedLabGroupCallCount++
        val index = subjects.indexOfFirst { it.id == subjectId }
        if (index >= 0) {
            subjects[index] = subjects[index].copy(selectedLabGroup = labGroup)
        }
        subjectsFlow.value =
            subjectsFlow.value.map { sws ->
                if (sws.subject.id == subjectId) {
                    sws.copy(subject = sws.subject.copy(selectedLabGroup = labGroup))
                } else {
                    sws
                }
            }
    }

    override suspend fun updateSubjectNotes(subjectId: Long, notes: String) {
        updateSubjectNotesCallCount++
        val index = subjects.indexOfFirst { it.id == subjectId }
        if (index >= 0) {
            subjects[index] = subjects[index].copy(notes = notes)
        }
        subjectsFlow.value =
            subjectsFlow.value.map { sws ->
                if (sws.subject.id == subjectId) {
                    sws.copy(subject = sws.subject.copy(notes = notes))
                } else {
                    sws
                }
            }
    }

    override suspend fun updateSubjectAttachedFiles(subjectId: Long, attachedFiles: List<AttachedFileItem>) {
        updateSubjectAttachedFilesCallCount++
        val index = subjects.indexOfFirst { it.id == subjectId }
        if (index >= 0) {
            subjects[index] = subjects[index].copy(attachedFiles = attachedFiles)
        }
        subjectsFlow.value =
            subjectsFlow.value.map { sws ->
                if (sws.subject.id == subjectId) {
                    sws.copy(subject = sws.subject.copy(attachedFiles = attachedFiles))
                } else {
                    sws
                }
            }
    }

    override suspend fun updateSelectedLabGroups(selections: Map<Long, String?>) {
        updateSelectedLabGroupsCalledWith = selections
        selections.forEach { (id, group) -> updateSelectedLabGroup(id, group) }
    }

    override suspend fun insertSubject(subject: Subject): Long {
        val id = if (subject.id == 0L) (subjects.maxOfOrNull { it.id } ?: 0) + 1 else subject.id
        val newSubject = subject.copy(id = id)
        val existingIdx = subjects.indexOfFirst { it.id == id }
        if (existingIdx >= 0) {
            subjects[existingIdx] = newSubject
            slots.removeAll { it.subjectId == id }
            examsFlow.value = examsFlow.value.filterNot { it.subjectId == id }
        } else {
            subjects.add(newSubject)
        }
        publishSubject(newSubject)
        return id
    }

    override suspend fun updateSubject(subject: Subject) {
        val index = subjects.indexOfFirst { it.id == subject.id }
        if (index >= 0) {
            subjects[index] = subject
            publishSubject(subject)
        }
    }

    override suspend fun deleteSubjectById(subjectId: Long) {
        deletedSubjectIds.add(subjectId)
        subjects.removeAll { it.id == subjectId }
        slots.removeAll { it.subjectId == subjectId }
        examsFlow.value = examsFlow.value.filterNot { it.subjectId == subjectId }
        subjectsFlow.value = subjectsFlow.value.filterNot { it.subject.id == subjectId }
    }

    override suspend fun insertSlots(slots: List<ClassSlot>) {
        insertSlotsCallCount++
        this.slots.addAll(slots)
    }

    override suspend fun updateSlot(slot: ClassSlot) {
        val index = slots.indexOfFirst { it.id == slot.id }
        if (index >= 0) {
            slots[index] = slot
            syncSlotsInFlow()
        }
    }

    override suspend fun updateSlotIgnoredStatus(slotId: Long, isIgnored: Boolean) {
        updatedIgnoredStatus[slotId] = isIgnored
        val index = slots.indexOfFirst { it.id == slotId }
        if (index >= 0) {
            slots[index] = slots[index].copy(isIgnored = isIgnored)
            syncSlotsInFlow()
        }
    }

    override suspend fun deleteSlotById(slotId: Long) {
        if (slots.removeIf { it.id == slotId }) {
            syncSlotsInFlow()
        }
    }

    override suspend fun deleteSlotsForSubject(subjectId: Long) {
        deleteSlotsForSubjectCallCount++
        if (slots.removeAll { it.subjectId == subjectId }) {
            syncSlotsInFlow()
        }
    }

    private fun syncSlotsInFlow() {
        subjectsFlow.value =
            subjectsFlow.value.map { sws ->
                sws.copy(slots = slots.filter { it.subjectId == sws.subject.id })
            }
    }

    override suspend fun deleteAllSubjects() {
        deleteAllSubjectsCalled = true
        subjects.clear()
        slots.clear()
        examsFlow.value = emptyList()
        subjectsFlow.value = emptyList()
    }

    override suspend fun deleteSubjectsByIds(subjectIds: List<Long>) {
        deleteSubjectsByIdsCalledWith = subjectIds
        subjects.removeAll { it.id in subjectIds }
        slots.removeAll { it.subjectId in subjectIds }
        examsFlow.value = examsFlow.value.filterNot { it.subjectId in subjectIds }
        subjectsFlow.value = subjectsFlow.value.filterNot { it.subject.id in subjectIds }
    }

    override suspend fun updateSubjectsActiveStatus(subjectIds: List<Long>, isActive: Boolean) {
        bulkUpdatedActiveStatus[subjectIds] = isActive
        for (i in subjects.indices) {
            val subject = subjects[i]
            if (subject.id in subjectIds) {
                subjects[i] = subject.copy(isActive = isActive)
            }
        }
        subjectsFlow.value =
            subjectsFlow.value.map { row ->
                if (row.subject.id in subjectIds) row.copy(subject = row.subject.copy(isActive = isActive)) else row
            }
    }

    override suspend fun upsertSubjectWithSlots(subject: Subject, slots: List<ClassSlot>) {
        upsertSubjectWithSlotsCallCount++
        applyUpsertWithoutPublishing(subject, slots)
        publishAllSubjects()
    }

    override suspend fun upsertSubjectsWithSlots(entries: List<Pair<Subject, List<ClassSlot>>>) {
        upsertSubjectsWithSlotsCallCount++
        if (entries.isEmpty()) return
        entries.forEach { (subject, subjectSlots) ->
            applyUpsertWithoutPublishing(subject, subjectSlots)
        }
        publishAllSubjects()
    }

    override suspend fun applySubjectSlotUpdates(
        upserts: List<Pair<Subject, List<ClassSlot>>>,
        deactivatedSubjectIds: List<Long>,
    ) {
        applySubjectSlotUpdatesCallCount++
        if (deactivatedSubjectIds.isEmpty() && upserts.isEmpty()) return
        if (deactivatedSubjectIds.isNotEmpty()) {
            bulkUpdatedActiveStatus[deactivatedSubjectIds] = false
            deactivatedSubjectIds.forEach { subjectId ->
                updatedActiveStatus[subjectId] = false
            }
            for (i in subjects.indices) {
                val subject = subjects[i]
                if (subject.id in deactivatedSubjectIds) {
                    subjects[i] = subject.copy(isActive = false)
                }
            }
        }
        upserts.forEach { (subject, subjectSlots) ->
            applyUpsertWithoutPublishing(subject, subjectSlots)
        }
        publishAllSubjects()
    }

    private fun applyUpsertWithoutPublishing(subject: Subject, subjectSlots: List<ClassSlot>) {
        upsertedSubjects.add(subject to subjectSlots)
        val actualSubjectId =
            if (subject.id == 0L) {
                val id = (subjects.maxOfOrNull { it.id } ?: 0L) + 1L
                subjects.add(subject.copy(id = id))
                id
            } else {
                val index = subjects.indexOfFirst { it.id == subject.id }
                if (index >= 0) {
                    subjects[index] = subject
                }
                subject.id
            }
        slots.removeAll { it.subjectId == actualSubjectId }
        val updatedSlots = subjectSlots.map { slot ->
            slot.copy(
                id = if (subject.id == 0L) 0L else slot.id,
                subjectId = actualSubjectId,
            )
        }
        slots.addAll(updatedSlots)
    }

    private fun publishAllSubjects() {
        subjectsFlow.value =
            subjects
                .map { subject -> SubjectWithSlots(subject, slots.filter { it.subjectId == subject.id }) }
                .sortedBy { it.subject.name }
    }

    private fun publishSubject(subject: Subject) {
        val row = SubjectWithSlots(subject, slots.filter { it.subjectId == subject.id })
        subjectsFlow.value =
            (subjectsFlow.value.filterNot { it.subject.id == subject.id } + row).sortedBy { it.subject.name }
    }
}

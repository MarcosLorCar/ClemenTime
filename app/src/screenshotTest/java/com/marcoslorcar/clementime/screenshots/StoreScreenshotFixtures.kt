package com.marcoslorcar.clementime.screenshots

import com.marcoslorcar.clementime.data.AttachedFileItem
import com.marcoslorcar.clementime.data.ClassSlot
import com.marcoslorcar.clementime.data.EntryType
import com.marcoslorcar.clementime.data.Exam
import com.marcoslorcar.clementime.data.ExamWithSubject
import com.marcoslorcar.clementime.data.PeriodConfig
import com.marcoslorcar.clementime.data.Subject
import com.marcoslorcar.clementime.data.SubjectWithSlots
import com.marcoslorcar.clementime.data.SyncMode
import com.marcoslorcar.clementime.data.importing.model.ImportFile
import com.marcoslorcar.clementime.data.importing.model.ImportSourceType
import com.marcoslorcar.clementime.ui.model.toUiModel
import com.marcoslorcar.clementime.ui.screens.schedule.ScheduleTab
import com.marcoslorcar.clementime.ui.screens.schedule.ScheduleUiState
import com.marcoslorcar.clementime.ui.screens.settings.MoreUiState
import com.marcoslorcar.clementime.ui.screens.subject.AddEditSubjectUiState
import com.marcoslorcar.clementime.ui.screens.subject.ExamViewMode
import com.marcoslorcar.clementime.ui.screens.subject.SubjectsUiState
import com.marcoslorcar.clementime.ui.screens.subject.examConvocatorias
import com.marcoslorcar.clementime.ui.screens.subject.filterExamsByConvocatoria
import com.marcoslorcar.clementime.ui.screens.subject.resolveConvocatoriaFilter
import com.marcoslorcar.clementime.utils.ConflictSolver
import com.marcoslorcar.clementime.utils.DiffSlotSnapshot
import com.marcoslorcar.clementime.utils.DiffType
import com.marcoslorcar.clementime.utils.ScheduleSolution
import com.marcoslorcar.clementime.utils.SlotDiff
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

internal data class StoreFixtureSet(
    val subjects: List<SubjectWithSlots>,
    val optimizerSubjects: List<SubjectWithSlots>,
    val optimizerSolutions: List<ScheduleSolution>,
    val exams: List<ExamWithSubject>,
    val catalogFiles: List<ImportFile>,
    val slotDiffs: List<SlotDiff>,
    val featuredSubjectState: AddEditSubjectUiState,
    val moreState: MoreUiState,
)

internal object StoreScreenshotFixtures {

    private const val COLOR_ORANGE = 0xFFFF9800.toInt()
    private const val COLOR_TEAL = 0xFF009688.toInt()
    private const val COLOR_INDIGO = 0xFF3F51B5.toInt()
    private const val COLOR_PURPLE = 0xFF9C27B0.toInt()
    private const val COLOR_BLUE = 0xFF2196F3.toInt()

    fun build(isSpanish: Boolean): StoreFixtureSet {
        val subjects = buildSubjects(isSpanish)
        val optimizerSubjects = subjects.map { item ->
            item.copy(subject = item.subject.copy(selectedLabGroup = null))
        }
        val rawSolutions =
            ConflictSolver.findSolutions(optimizerSubjects)
                .sortedWith(
                    compareBy<ScheduleSolution> { it.overlapsCount }
                        .thenByDescending { it.freeDaysCount }
                        .thenByDescending { it.compactnessScore }
                )
                .take(3)
        val solutions = rawSolutions.mapIndexed { index, solution ->
            solution.copy(isCurrent = index == 1)
        }

        val exams = buildExams(subjects, isSpanish)
        val catalogFiles = buildCatalogFiles(isSpanish)
        val slotDiffs = buildSlotDiffs(isSpanish)
        val featured = subjects[1] // Operating Systems / Sistemas Operativos I
        val featuredExams = exams.filter { it.exam.subjectId == featured.subject.id }.map { it.exam }

        val featuredSubjectState =
            AddEditSubjectUiState(
                subjectId = featured.subject.id,
                isEditMode = false,
                isNewSubject = false,
                code = featured.subject.code,
                name = featured.subject.name,
                color = featured.subject.color,
                semester = 1,
                periodConfig = PeriodConfig.DEFAULT,
                isActive = true,
                notesText =
                    if (isSpanish) {
                        "Entregas de prácticas en Campus Virtual los viernes antes de las 23:55. Repasar planificación de CPU y memoria virtual."
                    } else {
                        "Lab submissions due Fridays at 23:55 on Campus Virtual. Review CPU scheduling and virtual memory slides before midterm."
                    },
                attachedFiles =
                    if (isSpanish) {
                        listOf(
                            AttachedFileItem(
                                id = "f1",
                                name = "Guia_Docente_SSOO1.pdf",
                                fileType = "PDF",
                                uriString = "content://store/guia_ssoo1.pdf",
                                fileSizeBytes = 420_000L,
                            ),
                            AttachedFileItem(
                                id = "f2",
                                name = "Guion_Practicas_Linux.pdf",
                                fileType = "PDF",
                                uriString = "content://store/guion_linux.pdf",
                                fileSizeBytes = 1_280_000L,
                            ),
                        )
                    } else {
                        listOf(
                            AttachedFileItem(
                                id = "f1",
                                name = "OS1_Syllabus_2026.pdf",
                                fileType = "PDF",
                                uriString = "content://store/syllabus_os1.pdf",
                                fileSizeBytes = 420_000L,
                            ),
                            AttachedFileItem(
                                id = "f2",
                                name = "Linux_Lab_Handbook.pdf",
                                fileType = "PDF",
                                uriString = "content://store/lab_handbook.pdf",
                                fileSizeBytes = 1_280_000L,
                            ),
                        )
                    },
                slots = featured.slots.map { it.toUiModel() },
                selectedLabGroup = featured.subject.selectedLabGroup,
                onboardingTooltipsEnabled = false,
                hasSeenLabSelectionTooltip = true,
                dayStartTime = LocalTime.of(8, 30),
                dayEndTime = LocalTime.of(15, 30),
                exams = featuredExams,
            )

        val moreState =
            MoreUiState(
                themeMode = "dark",
                appLanguage = if (isSpanish) "es" else "en",
                scrollableTabs = false,
                showNowLine = true,
                nowLineStyle = "obvious",
                highContrast = false,
                selectedTheme = "clementine",
                onboardingTooltipsEnabled = false,
                dayStartTime = LocalTime.of(8, 30),
                dayEndTime = LocalTime.of(15, 30),
                syncMode = SyncMode.ONLINE,
                selectedUniversityId = "uclm",
                selectedFacultyId = "esi",
                linkedFacultyLabel = "UCLM · Escuela Superior de Informática (Ciudad Real)",
                periodConfig = PeriodConfig.DEFAULT,
                subjectCountsBySemester = mapOf(1 to 5, 2 to 5),
            )

        return StoreFixtureSet(
            subjects = subjects,
            optimizerSubjects = optimizerSubjects,
            optimizerSolutions = solutions,
            exams = exams,
            catalogFiles = catalogFiles,
            slotDiffs = slotDiffs,
            featuredSubjectState = featuredSubjectState,
            moreState = moreState,
        )
    }

    fun scheduleState(fixtures: StoreFixtureSet, highContrast: Boolean = false): ScheduleUiState {
        return ScheduleUiState(
            isLoading = false,
            selectedTab = ScheduleTab.TUESDAY,
            selectedSemester = 1,
            periodConfig = PeriodConfig.DEFAULT,
            subjectsWithSlots = fixtures.subjects,
            scrollableTabs = false,
            showNowLine = false,
            nowLineStyle = "discrete",
            highContrast = highContrast,
            hasOverlaps = false,
            isSemesterSwitcherVisible = false,
            hasAnySubjects = true,
            onboardingTooltipsEnabled = false,
            hasSeenOptimizerTooltip = true,
            showAutoChangeTooltip = false,
            dayStartTime = LocalTime.of(8, 30),
            dayEndTime = LocalTime.of(15, 30),
        )
    }

    fun examsState(
        fixtures: StoreFixtureSet,
        viewMode: ExamViewMode,
        highContrast: Boolean = true,
    ): SubjectsUiState {
        val semesterSubjects = fixtures.subjects.filter { it.subject.semester == 1 }
        val convocatorias = examConvocatorias(fixtures.exams)
        val convocatoriaFilter = resolveConvocatoriaFilter(null, convocatorias)
        return SubjectsUiState(
            subjects = semesterSubjects,
            activeSubjectsInSelectedSemester = semesterSubjects.filter { it.subject.isActive },
            filteredSubjects = semesterSubjects,
            hasAnySubjects = fixtures.subjects.isNotEmpty(),
            hasMultipleSubjects = fixtures.subjects.size >= 2,
            selectedSemester = 1,
            periodConfig = PeriodConfig.DEFAULT,
            highContrast = highContrast,
            showExamCalendarHint = false,
            isExamsMode = true,
            exams = fixtures.exams,
            examConvocatorias = convocatorias,
            examConvocatoriaFilter = convocatoriaFilter,
            filteredExams = filterExamsByConvocatoria(fixtures.exams, convocatoriaFilter),
            savedExamConvocatoria = null,
            isFacultyLinked = true,
            hasExamFeed = true,
            examViewMode = viewMode,
            dayStartTime = LocalTime.of(8, 30),
            dayEndTime = LocalTime.of(15, 30),
        )
    }

    /**
     * Curated single-day schedule for the Home Screen Widget showcase, including a 1.5h midday break so the widget's
     * scrollable gap hairlines are clearly visible.
     */
    fun widgetDaySlots(isSpanish: Boolean): List<Pair<Subject, ClassSlot>> {
        val subjects = buildSubjects(isSpanish)
        val s1 = subjects[0].subject
        val s2 = subjects[1].subject
        val s3 = subjects[2].subject
        val s4 = subjects[3].subject
        return listOf(
            s1 to
                ClassSlot(
                    id = 901L,
                    subjectId = s1.id,
                    dayOfWeek = DayOfWeek.TUESDAY,
                    startTime = LocalTime.of(8, 30),
                    endTime = LocalTime.of(10, 0),
                    entryType = EntryType.THEORY,
                ),
            s1 to
                ClassSlot(
                    id = 902L,
                    subjectId = s1.id,
                    dayOfWeek = DayOfWeek.TUESDAY,
                    startTime = LocalTime.of(10, 0),
                    endTime = LocalTime.of(11, 30),
                    entryType = EntryType.LAB,
                    labGroupName = "Lab-A2",
                ),
            s2 to
                ClassSlot(
                    id = 903L,
                    subjectId = s2.id,
                    dayOfWeek = DayOfWeek.TUESDAY,
                    startTime = LocalTime.of(11, 30),
                    endTime = LocalTime.of(13, 0),
                    entryType = EntryType.THEORY,
                ),
            // 1.5h break (13:00 - 14:30) renders cleanly as 3 half-hour gap hairlines
            s3 to
                ClassSlot(
                    id = 904L,
                    subjectId = s3.id,
                    dayOfWeek = DayOfWeek.TUESDAY,
                    startTime = LocalTime.of(14, 30),
                    endTime = LocalTime.of(16, 0),
                    entryType = EntryType.THEORY,
                ),
            s4 to
                ClassSlot(
                    id = 905L,
                    subjectId = s4.id,
                    dayOfWeek = DayOfWeek.TUESDAY,
                    startTime = LocalTime.of(16, 0),
                    endTime = LocalTime.of(17, 30),
                    entryType = EntryType.LAB,
                    labGroupName = "Lab-A1",
                ),
        )
    }

    private fun buildSubjects(isSpanish: Boolean): List<SubjectWithSlots> {
        val s1 =
            Subject(
                id = 1L,
                code = if (isSpanish) "TeCo" else "CompArch",
                name = if (isSpanish) "Tecnología de Computadores" else "Computer Architecture",
                color = COLOR_ORANGE,
                courseGroup = if (isSpanish) "2º A" else "Year 2 · A",
                isActive = true,
                selectedLabGroup = "Lab-A2",
                semester = 1,
            )
        val s2 =
            Subject(
                id = 2L,
                code = if (isSpanish) "SSOO1" else "OS-I",
                name = if (isSpanish) "Sistemas Operativos I" else "Operating Systems I",
                color = COLOR_TEAL,
                courseGroup = if (isSpanish) "2º A" else "Year 2 · A",
                isActive = true,
                selectedLabGroup = "Lab-A1",
                semester = 1,
            )
        val s3 =
            Subject(
                id = 3L,
                code = if (isSpanish) "EstDatos" else "DataStr",
                name = if (isSpanish) "Estructura de Datos" else "Data Structures",
                color = COLOR_INDIGO,
                courseGroup = if (isSpanish) "2º A" else "Year 2 · A",
                isActive = true,
                selectedLabGroup = "Lab-A1",
                semester = 1,
            )
        val s4 =
            Subject(
                id = 4L,
                code = if (isSpanish) "IngSoft" else "SoftEng",
                name = if (isSpanish) "Ingeniería del Software" else "Software Engineering",
                color = COLOR_PURPLE,
                courseGroup = if (isSpanish) "2º A" else "Year 2 · A",
                isActive = true,
                selectedLabGroup = "Lab-A2",
                semester = 1,
            )
        val s5 =
            Subject(
                id = 5L,
                code = if (isSpanish) "Cálculo" else "Calc",
                name = if (isSpanish) "Cálculo y Métodos Numéricos" else "Calculus & Linear Algebra",
                color = COLOR_BLUE,
                courseGroup = if (isSpanish) "2º A" else "Year 2 · A",
                isActive = true,
                selectedLabGroup = null,
                semester = 1,
            )

        val roomA1 = if (isSpanish) "A1.1 · Von Neumann" else "1.04 · Main Hall"
        val roomA2 = if (isSpanish) "A0.5 · Edsger W." else "0.05 · Turing"
        val lab1 = if (isSpanish) "LD4 · John Carmack" else "Lab D4"
        val lab2 = if (isSpanish) "LD2 · Ada Lovelace" else "Lab D2"
        val lab3 = if (isSpanish) "LD1 · Alan Turing" else "Lab D1"

        val prof1 = if (isSpanish) "Dr. Fernando Rincón" else "Dr. Elena Vance"
        val prof2 = if (isSpanish) "Dra. Elena Navarro" else "Dr. Marcus Cole"
        val prof3 = if (isSpanish) "Dr. Manuel Serrano" else "Dr. David Chen"
        val prof4 = if (isSpanish) "Dra. Coral Calero" else "Dr. Sarah Jenkins"
        val prof5 = if (isSpanish) "Dr. Carlos González" else "Dr. Liam Brooks"

        var slotId = 100L
        fun slot(
            subjectId: Long,
            day: DayOfWeek,
            startH: Int,
            startM: Int,
            endH: Int,
            endM: Int,
            room: String,
            prof: String,
            type: EntryType = EntryType.THEORY,
            labGroup: String? = null,
        ): ClassSlot =
            ClassSlot(
                id = slotId++,
                subjectId = subjectId,
                dayOfWeek = day,
                startTime = LocalTime.of(startH, startM),
                endTime = LocalTime.of(endH, endM),
                classroom = room,
                labGroupName = labGroup,
                entryType = type,
                professor = prof,
            )

        return listOf(
            SubjectWithSlots(
                subject = s1,
                slots =
                    listOf(
                        slot(s1.id, DayOfWeek.TUESDAY, 8, 30, 10, 0, roomA1, prof1),
                        slot(s1.id, DayOfWeek.THURSDAY, 8, 30, 10, 0, roomA1, prof1),
                        slot(s1.id, DayOfWeek.TUESDAY, 10, 0, 11, 30, lab1, prof1, EntryType.LAB, "Lab-A2"),
                        slot(s1.id, DayOfWeek.FRIDAY, 10, 0, 11, 30, lab1, prof1, EntryType.LAB, "Lab-A1"),
                    ),
            ),
            SubjectWithSlots(
                subject = s2,
                slots =
                    listOf(
                        slot(s2.id, DayOfWeek.MONDAY, 10, 0, 11, 30, roomA2, prof2),
                        slot(s2.id, DayOfWeek.TUESDAY, 11, 30, 13, 0, roomA2, prof2),
                        slot(s2.id, DayOfWeek.WEDNESDAY, 10, 0, 11, 30, lab2, prof2, EntryType.LAB, "Lab-A1"),
                        slot(s2.id, DayOfWeek.FRIDAY, 11, 30, 13, 0, lab2, prof2, EntryType.LAB, "Lab-A2"),
                    ),
            ),
            SubjectWithSlots(
                subject = s3,
                slots =
                    listOf(
                        slot(s3.id, DayOfWeek.MONDAY, 11, 30, 13, 0, roomA2, prof3),
                        slot(s3.id, DayOfWeek.TUESDAY, 13, 0, 14, 30, roomA2, prof3),
                        slot(s3.id, DayOfWeek.WEDNESDAY, 11, 30, 13, 0, lab3, prof3, EntryType.LAB, "Lab-A1"),
                        slot(s3.id, DayOfWeek.THURSDAY, 13, 0, 14, 30, lab3, prof3, EntryType.LAB, "Lab-A2"),
                    ),
            ),
            SubjectWithSlots(
                subject = s4,
                slots =
                    listOf(
                        slot(s4.id, DayOfWeek.MONDAY, 8, 30, 10, 0, roomA1, prof4),
                        slot(s4.id, DayOfWeek.WEDNESDAY, 8, 30, 10, 0, roomA1, prof4),
                        slot(s4.id, DayOfWeek.THURSDAY, 10, 0, 11, 30, lab2, prof4, EntryType.LAB, "Lab-A2"),
                        slot(s4.id, DayOfWeek.FRIDAY, 8, 30, 10, 0, lab2, prof4, EntryType.LAB, "Lab-A1"),
                    ),
            ),
            SubjectWithSlots(
                subject = s5,
                slots =
                    listOf(
                        slot(s5.id, DayOfWeek.MONDAY, 13, 0, 14, 30, roomA1, prof5),
                        slot(s5.id, DayOfWeek.THURSDAY, 11, 30, 13, 0, roomA1, prof5),
                    ),
            ),
        )
    }

    private fun buildExams(
        subjects: List<SubjectWithSlots>,
        isSpanish: Boolean,
    ): List<ExamWithSubject> {
        val base = LocalDate.now()
        val ord = if (isSpanish) "Ordinaria" else "Final"
        val partial = if (isSpanish) "Parcial" else "Midterm"

        fun exam(
            id: Long,
            subjectIndex: Int,
            conv: String,
            daysFromNow: Long,
            hour: Int,
            minute: Int,
            rooms: String,
            remote: Boolean = true,
        ): ExamWithSubject {
            val subject = subjects[subjectIndex].subject
            return ExamWithSubject(
                exam =
                    Exam(
                        id = id,
                        subjectId = subject.id,
                        convocatoria = conv,
                        date = base.plusDays(daysFromNow),
                        startTime = LocalTime.of(hour, minute),
                        rooms = rooms,
                        isFromRemote = remote,
                        remoteKey = if (remote) "remote_$id" else null,
                    ),
                subjectName = subject.name,
                subjectColor = subject.color,
            )
        }

        return listOf(
            exam(1L, 1, partial, 2L, 10, 0, if (isSpanish) "Aula A1.1 · A1.2" else "Hall 1.04 · 1.05", remote = false),
            exam(2L, 0, ord, 5L, 9, 0, if (isSpanish) "Salón de Actos · F0.1" else "Main Auditorium"),
            exam(3L, 2, ord, 8L, 9, 30, if (isSpanish) "Aula A0.5 · Edsger W." else "Room 0.05 · 0.06"),
            exam(4L, 4, ord, 8L, 16, 0, if (isSpanish) "Aula B1.2" else "Room B1.2"),
            exam(5L, 3, ord, 12L, 11, 0, if (isSpanish) "Aula A1.1 · Von Neumann" else "Hall 2.01"),
            exam(6L, 1, ord, 16L, 9, 0, if (isSpanish) "Aula A1.1 · LD2" else "Hall 1.04 · Lab D2"),
            exam(7L, 0, ord, 24L, 9, 30, if (isSpanish) "Aula A1.2 · Alan Turing" else "Hall 1.08"),
            exam(8L, 2, ord, 29L, 11, 0, if (isSpanish) "Aula A0.5 · Edsger W." else "Room 0.05"),
        )
    }

    private fun buildCatalogFiles(isSpanish: Boolean): List<ImportFile> {
        return listOf(
            ImportFile(
                id = "uclm_esi_1c",
                title = if (isSpanish) "Primer Cuatrimestre" else "1st Semester (1C)",
                sourceType = ImportSourceType.REMOTE,
                remotePath = "1C.json",
                description =
                    if (isSpanish) {
                        "Horario oficial ESI UCLM · 2026-2027"
                    } else {
                        "Official ESI UCLM Schedule · 2026-2027"
                    },
                isCached = true,
                isUpdateAvailable = false,
                updatedTime = "2026-12-07",
                universityId = "uclm",
                universityName = "Universidad de Castilla-La Mancha",
                facultyId = "esi",
                facultyName = "Escuela Superior de Informática (Ciudad Real)",
                termId = "1C",
                isLinkedFaculty = true,
            ),
            ImportFile(
                id = "uclm_esi_2c",
                title = if (isSpanish) "Segundo Cuatrimestre" else "2nd Semester (2C)",
                sourceType = ImportSourceType.REMOTE,
                remotePath = "2C.json",
                description =
                    if (isSpanish) {
                        "Horario oficial ESI UCLM · 2026-2027"
                    } else {
                        "Official ESI UCLM Schedule · 2026-2027"
                    },
                isCached = true,
                isUpdateAvailable = true,
                updatedTime = "2026-12-10",
                universityId = "uclm",
                universityName = "Universidad de Castilla-La Mancha",
                facultyId = "esi",
                facultyName = "Escuela Superior de Informática (Ciudad Real)",
                termId = "2C",
                isLinkedFaculty = true,
            ),
            ImportFile(
                id = "uclm_esii_1c",
                title = if (isSpanish) "Primer Cuatrimestre" else "1st Semester (1C)",
                sourceType = ImportSourceType.REMOTE,
                remotePath = "uclm/esii/1C.json",
                description =
                    if (isSpanish) {
                        "Horario oficial ESII Albacete · 2026-2027"
                    } else {
                        "Official ESII Albacete Schedule · 2026-2027"
                    },
                isCached = false,
                isUpdateAvailable = false,
                updatedTime = "2026-12-10",
                universityId = "uclm",
                universityName = "Universidad de Castilla-La Mancha",
                facultyId = "esii",
                facultyName = "Escuela Superior de Ingeniería Informática (Albacete)",
                termId = "1C",
                isLinkedFaculty = false,
            ),
            ImportFile(
                id = "uclm_esii_2c",
                title = if (isSpanish) "Segundo Cuatrimestre" else "2nd Semester (2C)",
                sourceType = ImportSourceType.REMOTE,
                remotePath = "uclm/esii/2C.json",
                description =
                    if (isSpanish) {
                        "Horario oficial ESII Albacete · 2026-2027"
                    } else {
                        "Official ESII Albacete Schedule · 2026-2027"
                    },
                isCached = false,
                isUpdateAvailable = false,
                updatedTime = "2026-12-10",
                universityId = "uclm",
                universityName = "Universidad de Castilla-La Mancha",
                facultyId = "esii",
                facultyName = "Escuela Superior de Ingeniería Informática (Albacete)",
                termId = "2C",
                isLinkedFaculty = false,
            ),
            ImportFile(
                id = "custom_master",
                title = if (isSpanish) "Erasmus_Semestre1.json" else "Exchange_Fall_2026.json",
                sourceType = ImportSourceType.CUSTOM,
                description = if (isSpanish) "Archivo local importado" else "Imported from device",
                isCached = true,
            ),
        )
    }

    private fun buildSlotDiffs(isSpanish: Boolean): List<SlotDiff> {
        return listOf(
            SlotDiff(
                subjectCode = if (isSpanish) "SSOO1" else "OS-I",
                subjectName = if (isSpanish) "Sistemas Operativos I" else "Operating Systems I",
                subjectKey = "1:SSOO1",
                subjectColor = COLOR_TEAL,
                changeType = DiffType.MODIFIED,
                oldSlot =
                    DiffSlotSnapshot(
                        dayOfWeek = DayOfWeek.TUESDAY,
                        startTime = LocalTime.of(11, 30),
                        endTime = LocalTime.of(13, 0),
                        entryType = EntryType.THEORY,
                        classroom = if (isSpanish) "A0.5 · Edsger W." else "0.05 · Turing",
                    ),
                newSlot =
                    DiffSlotSnapshot(
                        dayOfWeek = DayOfWeek.TUESDAY,
                        startTime = LocalTime.of(12, 0),
                        endTime = LocalTime.of(13, 30),
                        entryType = EntryType.THEORY,
                        classroom = if (isSpanish) "A1.2 · Alan Turing" else "1.08 · Lovelace",
                    ),
            ),
            SlotDiff(
                subjectCode = if (isSpanish) "EstDatos" else "DataStr",
                subjectName = if (isSpanish) "Estructura de Datos" else "Data Structures",
                subjectKey = "1:EstDatos",
                subjectColor = COLOR_INDIGO,
                changeType = DiffType.ADDED,
                newSlot =
                    DiffSlotSnapshot(
                        dayOfWeek = DayOfWeek.THURSDAY,
                        startTime = LocalTime.of(15, 30),
                        endTime = LocalTime.of(17, 0),
                        entryType = EntryType.LAB,
                        classroom = if (isSpanish) "LD3 · Bill Gates" else "Lab D3",
                        labGroupName = "Lab-A3",
                    ),
            ),
            SlotDiff(
                subjectCode = if (isSpanish) "IngSoft" else "SoftEng",
                subjectName = if (isSpanish) "Ingeniería del Software" else "Software Engineering",
                subjectKey = "1:IngSoft",
                subjectColor = COLOR_PURPLE,
                changeType = DiffType.REMOVED,
                oldSlot =
                    DiffSlotSnapshot(
                        dayOfWeek = DayOfWeek.FRIDAY,
                        startTime = LocalTime.of(8, 30),
                        endTime = LocalTime.of(10, 0),
                        entryType = EntryType.THEORY,
                        classroom = if (isSpanish) "A1.1 · Von Neumann" else "1.04 · Main Hall",
                    ),
            ),
        )
    }
}

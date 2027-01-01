# Exams Support — Architecture & Design Specification

> **Status:** Implemented (live).
> Room v3 (`Exam`, `ExamDao`, `MIGRATION_2_3`), `schedules/dist/<uni>/<fac>/exams.json`, catalog v2 `exams` block, `hash_exams` FCM delivery, and the `Assignment` mode toggle in `SubjectsScreen` / per-subject section in `AddEditSubjectScreen` are live. See `.agents/skills/{schedule-pipeline,room-and-data,widget-and-workers}/SKILL.md` for concise subsystem rules.

## 1. Overview & Goals

ClemenTime will support viewing and managing **exams for imported and manually created subjects**, starting with the official ESI Ciudad Real exam feed:

```text
https://esi.uclm.es/TV/hall/examenes.json
```

Design principles:
- **Faculty-agnostic Android client**: All school-specific URLs, formats, and subject-name resolution live in the Python schedule pipeline (`schedules/script/adapters/<faculty>/`), never in Android parsers.
- **Offline-first & reactive**: Exams are stored in Room linked to `Subject` rows, synced automatically via the existing catalog + FCM + WorkManager stack, and work offline once synced.
- **Synced official exams + manual exams**: Official faculty exams stay accurate and immutable (with dismiss/restore), while students can freely add, edit, and delete manual exams (e.g., midterms/*parciales* or exams for custom subjects/unlinked faculties).
- **Clean, low-chrome UI**: No extra bottom-navigation tab and no badge clutter; exams live inside the existing `Subjects` tab via a top-bar toggle and inside each subject's detail screen.

```mermaid
flowchart LR
    subgraph Source["1. Faculty Adapter (ESI)"]
        RAW["examenes.json<br/>(TV Hall API)"]
        MAP["mappings.json<br/>(official subject names -> codigo)"]
    end

    subgraph Pipeline["2. Shared Python Pipeline"]
        NORM["Normalize & validate<br/>(skip unscheduled optativas)"]
        DIST["schedules/dist/{uni}/{fac}/exams.json"]
        CAT["schedules_catalog.json (v2)<br/>+ optional faculty.exams block"]
        FCM["notify_fcm.py<br/>hash_exams in topic payload"]
    end

    subgraph Android["3. Android App"]
        SYNC["ScheduleUpdateWorker + ImportRepository<br/>SHA-256 verified fetch"]
        DB["Room DB v3<br/>Subject (1) -> Exam (N)"]
        UI["SubjectsScreen (Quiz toggle)<br/>+ AddEditSubjectScreen"]
    end

    RAW --> NORM
    MAP --> NORM
    NORM --> DIST
    DIST --> CAT
    CAT --> FCM
    FCM --> SYNC
    CAT --> SYNC
    DIST --> SYNC
    SYNC --> DB
    DB --> UI
```

---

## 2. Python Schedule Pipeline & Catalog Extension

### 2.1. ESI Source (`examenes.json`) Analysis

The live ESI endpoint (`https://esi.uclm.es/TV/hall/examenes.json`) returns:

```json
{
  "metadata": {
    "titulo": "Exámenes Grado Ingeniería Informática - ESI",
    "centro": "Escuela Superior de Informática",
    "titulacion": "Grado en Ingeniería Informática",
    "cursoAcademico": "2026/2027",
    "colorCorporativo": "#0397D8"
  },
  "convocatorias": [
    {
      "id": "ord-1c",
      "nombre": "Ordinaria - Primer Cuatrimestre",
      "convocatoria": "Ordinaria",
      "cuatrimestre": "Primer cuatrimestre",
      "fechaInicio": "2026-12-17",
      "fechaFin": "2027-01-13",
      "examenes": [
        {
          "id": 1,
          "subject": "Cálculo y Métodos Numéricos",
          "date": "2026-12-17",
          "displayDate": "Jueves 17 de diciembre",
          "time": "9:00",
          "course": "1",
          "type": "Obligatoria",
          "rooms": "Charles Babbage, Hedy Lamarr, Edsger W. Dijkstra, Claude Shannon, -1.22"
        }
      ]
    }
  ]
}
```

Key findings from inspecting the feed (136 exams across 4 convocatorias: `ord-1c`, `extra-1c`, `ord-2c`, `extra-2c`; 68 distinct subjects):
- There is **no subject `codigo`** in `examenes.json`—only full Spanish display names (`subject`).
- There is **no end time**, only a start `time` (`"9:00"`, `"12:00"`, `"16:00"`, `"18:00"`), which must be zero-padded to `HH:mm` (`"09:00"`).
- `rooms` is a comma-separated string that can list up to 5 classrooms.
- **53 of 68** exam subject names already match `schedules/dist/{1C,2C}.json` verbatim.

### 2.2. Single Source of Truth in ESI `mappings.json`

To avoid maintaining a parallel alias table, the 12 differing `matters` values in [`schedules/script/adapters/esi/mappings.json`](../schedules/script/adapters/esi/mappings.json) will be updated to match ESI's official exam names verbatim:

| Raw ESI `codigo` | Current `mappings.json` name | Updated official name (matches `examenes.json`) |
| --- | --- | --- |
| `Algebra`, `Álgebra` | `Álgebra` | `Álgebra y Matemática Discreta` |
| `Cálculo` | `Cálculo` | `Cálculo y Métodos Numéricos` |
| `Física` | `Física` | `Fundamentos Físicos de la Informática` |
| `FunProg1` | `Fundamentos de Programación I` | `Fundamentos de la Programación I` |
| `FPII` | `Fundamentos de Programación II` | `Fundamentos de la Programación II` |
| `SSOO1` | `Sistemas Operativos I` | `Sistemas Operativos` |
| `IPO1` | `Interacción Persona-Ordenador` | `Interacción Persona-Ordenador I` |
| `DiseñoSW` | `Diseño del Software` | `Diseño de Software` |
| `PCTR` | `Programación Concurrente y de Tiempo Real` | `Programación Concurrente y Tiempo Real` |
| `SistConocimiento` | `Sistemas de Conocimiento` | `Sistemas basados en Conocimiento` |
| `TecSWeb` | `Tecnología y Sistemas Web` | `Tecnologías y Sistemas Web` |
| `TeoríaAC` | `Teoría de Autómatas y Computabilidad` | `Teoría de Autómatas y Computación` |

> **Compatibility note:** [`ScheduleDiffChecker.kt`](../app/src/main/java/com/marcoslorcar/clementime/utils/ScheduleDiffChecker.kt) keys subjects by `subject.code` and hashes only slot fields, so updating display names in `mappings.json` will not trigger false timetable diffs for existing users.

#### Known Edge Cases in ESI Mapping
1. **Unscheduled exam-only optativas (3 subjects):**
   - `Aplicaciones Distribuidas de Internet`
   - `Diseño VLSI`
   - `Gráficos por Computador`
   - These do not appear in `horarios.json` / `mappings.json`, so students cannot import them from the timetable. The ESI exam normalizer ignores exam subjects not present in `mappings.json`'s `matters` values and logs skipped subject names in the sync summary.
2. **Duplicate raw codes sharing one display name (3 pairs):**
   - `Algebra` & `Álgebra` → `Álgebra y Matemática Discreta` (both emitted in `2C.json`)
   - `FunGesEmp` & `FunGesEmpr` → `Fundamentos de Gestión Empresarial` (both emitted in `1C.json`)
   - `SisInt` & `SistInt` → `Sistemas Inteligentes` (both emitted in `1C.json`)
   - Because different groups in `horarios.json` carry different raw codes for the same subject, the normalized exam wire format includes a `codigos` list (all codes resolving to that subject) alongside the primary `codigo`, so Android matches whichever code the student imported.

### 2.3. Declarative Config & Cache Isolation

Add optional exam source configuration to an adapter's `config.json` (e.g., [`schedules/script/adapters/esi/config.json`](../schedules/script/adapters/esi/config.json)):

```json
{
  "exams_source_url": "https://esi.uclm.es/TV/hall/examenes.json",
  "exams_path": "uclm/esi/exams.json"
}
```

- Raw exam input and conditional GET (`ETag`/`Last-Modified`) metadata are cached under `schedules/input/` (e.g., `schedules/input/esi_exams.json` and `schedules/input/esi_exams_meta.json`, or `schedules/input/<uni>/<fac>/` for new faculties) and written only after normalization and publication succeed.
- **Failure isolation**: If the exam endpoint fails transiently while timetable sync succeeds, the pipeline retains the previously published `exams.json`, its catalog hash/timestamp, and prior cache instead of wiping exams or blocking timetable updates.
- Legacy `schedules_index.json` stays untouched (exams are catalog v2 only).

### 2.4. Faculty-Agnostic Exam Wire Format

Published at `schedules/dist/<university_id>/<faculty_id>/exams.json` (LF-normalized deterministic JSON):

```json
[
  {
    "id": "ord-1c:FunProg1",
    "periodo": "1C",
    "convocatoria_id": "ord-1c",
    "convocatoria": "Ordinaria",
    "codigo": "FunProg1",
    "codigos": ["FunProg1"],
    "asignatura": "Fundamentos de la Programación I",
    "fecha": "2026-12-21",
    "hora": "09:00",
    "aulas": [
      "Charles Babbage",
      "Hedy Lamarr",
      "Edsger W. Dijkstra",
      "Claude Shannon",
      "-1.22"
    ]
  }
]
```

Field rules:
- `id`: Deterministic stable key (`<convocatoria_id>:<primary_codigo>`) used as `remoteKey` on Android to preserve hide/dismiss state and detect upstream changes.
- `periodo`: Period code resolvable by Android's `TermCodeParser` (`1C` → `1`, `2C` → `2`, up to `1..8`).
- `convocatoria`: Human-readable call label (`"Ordinaria"`, `"Extraordinaria"`, etc.).
- `codigo` / `codigos`: Canonical subject code and full set of matching subject codes for multi-code aliases.
- `fecha`: ISO-8601 date (`YYYY-MM-DD`).
- `hora`: Zero-padded 24-hour local time (`HH:mm`).
- `aulas`: Cleaned list of classroom names (trimmed, empty entries dropped).

### 2.5. Catalog v2 & Selective FCM Extension

Extend `FacultyCatalogEntry` in `schedules_catalog.json` with an optional `exams` object (omitted for faculties without an exam feed):

```json
{
  "id": "esi",
  "name": "Escuela Superior de Informática (Ciudad Real)",
  "fcm_topic_prefix": "uclm_esi",
  "subgroups_label": "Laboratorios",
  "exams": {
    "path": "uclm/esi/exams.json",
    "hash": "<sha256-of-lf-bytes>",
    "updatedTime": "2026-12-07"
  },
  "terms": [ ... ]
}
```

- **Backward compatibility**: Android's kotlinx.serialization `Json` uses `ignoreUnknownKeys = true`, so existing app builds safely ignore `exams`.
- **FCM payload**: `notify_fcm.py` includes `"hash_exams": "<sha256>"` in the faculty's topic data message (`sched_<uni>_<fac>`) and marks the faculty changed in `sync-report.json` when either term hashes or `exams.hash` change (dispatched only after a confirmed `git push`).

---

## 3. Android Data Layer & Sync Architecture

### 3.1. Room Schema (`DB v2 → v3`)

Add an `Exam` entity (`tableName = "exams"`, with a `UNIQUE` index on `(subjectId, remoteKey)` and `ExamWithSubject` projection) with explicit `MIGRATION_2_3` registered in **both** [`AppDatabase.kt`](../app/src/main/java/com/marcoslorcar/clementime/data/AppDatabase.kt) and [`DatabaseModule.kt`](../app/src/main/java/com/marcoslorcar/clementime/di/DatabaseModule.kt), plus [`ExamDao.kt`](../app/src/main/java/com/marcoslorcar/clementime/data/ExamDao.kt) (extended by [`ScheduleDao.kt`](../app/src/main/java/com/marcoslorcar/clementime/data/ScheduleDao.kt)) and mirrored in [`FakeScheduleDao.kt`](../app/src/test/java/com/marcoslorcar/clementime/testing/FakeScheduleDao.kt).

| Column | Kotlin Type | Notes |
| --- | --- | --- |
| `id` | `Long` | `@PrimaryKey(autoGenerate = true)` |
| `subjectId` | `Long` | Foreign key → `subjects(id)` with `ON DELETE CASCADE`; indexed |
| `convocatoria` | `String` | e.g., `"Ordinaria"`, `"Extraordinaria"`, `"Parcial"`, or custom label |
| `date` | `LocalDate` | Stored via Room type converter (`ISO_LOCAL_DATE`) |
| `startTime` | `LocalTime` | Stored via existing Room `LocalTime` converter |
| `rooms` | `String` | Newline-joined classroom names for synced official exams (`aulas.joinToString("\n")`); free-text for manual exams (formatted cleanly in UI) |
| `notes` | `String` | Optional free-text notes (used by manual exams; default `""`) |
| `isFromRemote` | `Boolean` | `true` for faculty-synced official exams, `false` for manual exams |
| `remoteKey` | `String?` | Deterministic key (`<convocatoria_id>:<codigo>`) for synced exams; `null` for manual exams |
| `isHidden` | `Boolean` | Default `false`; allows dismissing synced exams (e.g., hiding Extraordinaria after passing Ordinaria) without sync resurrecting them |

### 3.2. Mutability & Ownership Rules

- **Synced official exams (`isFromRemote = true`)**:
  - Date, time, convocatoria, and rooms are **immutable** in the UI so official faculty data stays authoritative with zero merge ambiguity.
  - Users can **hide/dismiss** a synced exam (`isHidden = true`) and **restore** it later from Subject detail.
  - Sync preserves `isHidden` by matching on `(subjectId, remoteKey)`.
- **Manual exams (`isFromRemote = false`)**:
  - Full create, edit, and delete support (subject, convocatoria/label with quick presets `Parcial`/`Ordinaria`/`Extraordinaria` or custom text, date, start time, room/location, notes).
  - Never modified or deleted by background sync.

### 3.3. DataStore & Background Sync Lifecycle

Add DataStore keys `last_known_exams_hash`, `exams_import_needs_sync` (recovery flag set if import-time exam sync fails so background sync retries even when the remote hash matches), and `exams_checked_faculty_key` (`"<universityId>/<facultyId>"` marker recorded when an exam hash is stored or when the catalog confirms a faculty has no exam feed, preventing repeated startup exam backfill while keeping `last_known_exams_hash` blank) in [`SettingsRepository.kt`](../app/src/main/java/com/marcoslorcar/clementime/data/SettingsRepository.kt); all three are cleared when unlinking/switching faculties or resetting schedule hashes.

1. **At subject import time (`ImportRepository`)**:
   - If the selected faculty in `schedules_catalog.json` defines `exams`, download and SHA-256-verify `exams.json` via `RemoteScheduleFetcher` and reconcile matching remote exams via `ExamDao.reconcileRemoteExams` / `ExamSyncReconciler` (matching `Subject.code in exam.codigos` and `Subject.semester == TermCodeParser.parseTermIndex(exam.periodo)`). If download/verification fails, `exams_import_needs_sync` is set to `true` for later recovery.
2. **Background & automatic sync (`ClemenTimeFirebaseMessagingService` + `ScheduleUpdateWorker`)**:
   - `ClemenTimeFirebaseMessagingService` checks `hash_exams` (and `exams_import_needs_sync`) alongside `hash_{term}` and enqueues expedited `ScheduleUpdateWorker` when it differs from `last_known_exams_hash` or recovery is pending.
   - `ScheduleUpdateWorker` checks the linked faculty's `exams.hash`:
     - If `last_known_exams_hash` is absent (e.g., existing ESI user upgrading to the version with exam support), it **backfills** exams for all currently stored matching subjects without firing a noisy "changed" alert.
     - On subsequent hash changes, `ExamSyncReconciler` reconciles remote exams (inserting new ones, updating changed date/time/rooms, removing remote exams dropped upstream while keeping `isHidden` flags and all manual exams intact).
     - If any **upcoming, non-hidden** official exam for an **active** subject changed its `date`, `startTime`, or `rooms`, post a concise notification summarizing the change.
   - Hash verification failures follow the same `ScheduleHashMismatchException` → `Result.retry()` path as schedules and do not advance `last_known_exams_hash`.

---

## 4. Android UI & UX Design

### 4.1. Navigation & Top-Bar Toggle (`SubjectsScreen`)

- Keep the **3 bottom-navigation tabs** (`Schedule`, `Subjects`, `More`) unchanged.
- In [`SubjectsScreen.kt`](../app/src/main/java/com/marcoslorcar/clementime/ui/screens/subject/SubjectsScreen.kt), add a top-bar mode toggle button using **`Icons.AutoMirrored.Outlined.Assignment` ↔ `Icons.AutoMirrored.Filled.Assignment`** (distinct from the neighboring `DateRange` semester icon and the bottom-nav `School` icon):
  - Uses a tonal highlight when Exams mode is active (`FilledTonalIconToggleButton` or tinted toggle consistent with `DateRange` / `FilterList`).
  - Smoothly animates the icon transition (`AnimatedContent` with subtle crossfade + scale) and animates the top-bar title between `"Subjects"` and `"Exams"`, while crossfading the screen body.
  - **In Exams mode**:
    - `DateRange` (`SemesterSwitcher`) stays active and controls which semester's exams are displayed.
    - Subject-only top-bar actions (`FilterList` course-group filter, `Delete` nuke-all, multi-select mode) animate out cleanly.
    - The FAB switches to **"Add Exam"** (opening the manual Add/Edit Exam bottom sheet).

### 4.2. Exams Calendar & List Views

- **View Switcher & Scope**:
  - The top-bar Exams toggle button is hidden until at least one subject exists in the app, and Exams mode automatically exits if all subjects are removed.
  - Strictly shows exams for **active** subjects in the currently selected semester (no "all faculty exams" browse mode).
  - A single compact top controls row pairs a Material 3 Expressive tonal dropdown pill on the left (`All` + distinct `convocatoria` labels such as `Ordinaria`, `Extraordinaria`, hidden when `<= 1` call exists) with a compact 2-icon connected **`ToggleButton`** group (`ButtonGroupDefaults.connectedLeading/TrailingButtonShapes()`) on the right that crossfades between **Calendar** (default, `ExamViewMode.CALENDAR`) and **List** (`ExamViewMode.LIST`).
  - Convocatoria selection defaults to `Ordinaria` when present (otherwise `All`), persists in DataStore (`selected_exam_convocatoria`), and applies uniformly to both Calendar and List views.
- **Dynamic Multi-Month Calendar View (Default)**:
  - The vertical calendar keeps a fixed weekday header and collapses empty months between exam months. Today has a short underline, including on exam days. In high contrast, exam cells use a 95% subject fill with black or white text and a matching underline. Split dates adjust the second fill when the same text would be hard to read across both halves. Past dates are muted and past exams are desaturated. A single exam shows its start time on a subject-tinted surface. Two or more display the visible count over the first two subject colors in start-time order. The sheet includes every visible exam. Upcoming exact-time clashes have an error border and icon. Only marked dates are actionable. Screen readers announce the date, exam count, single-exam subject and time, and exact-time clashes.
  - The calendar scrolls to the month of the next exam (or most recent past exam) without opening anything. When onboarding help is enabled, a hint remains until the first tap on a marked date (DataStore `seen_exam_calendar_hint`). Resetting the tutorials restores it. A single exam opens its details directly. Multiple exams or a conflict across filters open a scrollable day sheet using the list view’s date header and cards. Dismissing the sheet preserves the grid position.
- **Chronological Date-Grouped List View**:
  - Grouped under clean **date section headers** (e.g., `Thu, 17 Dec` with understated right-aligned relative timing like `In 5 days`, `Tomorrow`, `Today`).
  - Each exam renders as a subject-tinted card matching `SubjectItemCard` (`Subject.color` at `30%` alpha, or `95%` high-contrast fill with luminance-based foreground), with subject title on the left, plain tabular start time (`09:00`) aligned to the trailing edge (no badge chrome), and a full-width single-line truncated room preview (`Charles Babbage, Hedy Lamarr +3`) + optional convocatoria label below.
  - **Same-day / overlapping exam conflicts**:
    - Both views evaluate conflicts against the full semester's visible exams (`conflictScope`) so convocatoria filtering never hides a real overlap.
    - When two or more active exams share the same date (or exact same start time), show a simple, understated conflict cue on the date header / affected items without loud alarm banners.
  - **Past exams (List view)**:
    - Exams with `date < LocalDate.now()` are placed in a muted, collapsed **"Past exams (N)"** section at the bottom of the list so upcoming exams always occupy the top viewport.
- **Tap Interaction & Bottom Sheets**:
  - Tapping any exam opens a **Exam Detail Bottom Sheet** displaying:
    - Subject name (with color indicator) & convocatoria
    - Full formatted date, relative timing, and start time
    - Full room list (untruncated, cleanly laid out)
    - Notes (if present)
    - Actions: **"Open subject"** (navigates to `AddEditSubjectScreen`) plus **"Hide exam"** (for synced exams) or **"Edit" / "Delete"** (for manual exams).
  - **Add / Edit Manual Exam Bottom Sheet**:
    - Subject picker (active subjects in the current semester; pre-selected and locked when opened from `AddEditSubjectScreen`)
    - Call / convocatoria field with quick presets (`Parcial`, `Ordinaria`, `Extraordinaria`) + custom text
    - Material 3 DatePicker & TimePicker
    - Room / location text field & optional notes field
- **Empty States**:
  - Linked faculty with no imported subjects: prompt to import subjects or add a manual exam.
  - Unlinked / manual-only user or faculty without an exam feed: clean prompt to add a manual exam.

### 4.3. Per-Subject Exams Section (`AddEditSubjectScreen`)

Inside [`AddEditSubjectScreen.kt`](../app/src/main/java/com/marcoslorcar/clementime/ui/screens/subject/AddEditSubjectScreen.kt), add a dedicated **Exams** section:
- Lists all visible upcoming and past exams for that subject chronologically, with an **"Add exam"** button pre-bound to the subject.
- If the subject has **hidden synced exams**, displays a subtle expandable/muted row allowing one-tap **Restore** (so accidentally dismissed exams—or an Extraordinaria exam needed later—are never lost).

### 4.4. Visual Craft / Anti-Slop Guardrails

Implementation must adhere to deliberate, restrained Material 3 craft (aligned with ClemenTime's existing design system and anti-slop UI principles):
- **No badge soup**: Prefer clean typography, alignment, and muted secondary text over pill chips on every attribute (use plain typographic relative dates instead of colored countdown pills).
- **No card-in-card nesting or decorative gradients**: Flat/tonal Material 3 surfaces with semantic color tokens only (`Subject.color` accent + theme `surfaceContainer*` / `error` / `onSurfaceVariant`).
- **Disciplined motion**: Fast, purposeful state transitions (icon/title toggle, past-exams expand/collapse) with no gratuitous bounce or decorative animations.
- **Full localization**: Every label, relative date phrasing, empty state, conflict notice, and notification string added to both EN (`values/strings.xml`) and ES (`values-es/strings.xml`).

---

## 5. Out of Scope for v1

Explicitly deferred from the initial implementation to keep scope focused:
- `.ics` calendar export for exams (`IcsExporter`)
- Local scheduled exam reminder notifications (AlarmManager / WorkManager)
- Home-screen Glance widget exam integration
- All-faculty exam browser (viewing exams for subjects the user did not import)
- Editing fields on official faculty-synced exams

---

## 6. Implementation & Verification Checklist

When implementing this specification:
1. **Python pipeline**:
   - Update ESI `mappings.json` (`matters` official names), `config.json` (`exams_source_url`, `exams_path`), ESI exam fetcher/normalizer, catalog publisher, and `notify_fcm.py` (`hash_exams`).
   - Add offline ESI exam fixtures and unit tests (`python -m unittest discover -s schedules/script -p "test_*.py"`, `ruff check .`).
2. **Android data & sync**:
   - Add `Exam` entity, `MIGRATION_2_3` (in both `AppDatabase` and `DatabaseModule`), `ScheduleDao` + `FakeScheduleDao` methods, `SettingsRepository` exam hash key, `RemoteScheduleFetcher` exam download + SHA-256 verification, `ImportRepository` exam import, and `ScheduleUpdateWorker` / `ClemenTimeFirebaseMessagingService` exam sync + change notification.
3. **Android UI**:
   - Add `Quiz` top-bar toggle + Exams view + detail/add-edit bottom sheets in `SubjectsScreen` and per-subject Exams section (with hidden restore) in `AddEditSubjectScreen`.
   - Localize all strings in EN & ES.
4. **Verification & Docs Sync**:
   - Run `./gradlew test`, `./gradlew lint`, `./gradlew detekt`, and `./gradlew assembleDebug`.
   - Update `.agents/skills/schedule-pipeline/SKILL.md`, `.agents/skills/room-and-data/SKILL.md`, `.agents/skills/widget-and-workers/SKILL.md`, and remove the "Planned" banner from this document in the implementation PR.

### Discovering the exam calendar

The bundled `WhatsNewSheet` opens once for existing users who completed onboarding and have no matching `seen_whats_new` in the settings DataStore. Completing onboarding on a new installation records the current content identifier atomically. Keep `SettingsRepository.WHATS_NEW_ID` unchanged for maintenance releases. Change it with the sheet content for a new announcement. Launches from a schedule diff notification defer this sheet so the schedule takes priority. No connectivity, topic subscription or notification permission is required.

**More → What's new** reopens the sheet. **View exams** opens the calendar for the current period after the subject list loads. If there are no subjects yet, the Subjects screen offers initial setup. Debug builds also expose a preview and a simulated update. To test the latter, finish onboarding, trigger the action, close the task from Recents and reopen the app twice. Only the first launch should show the announcement.

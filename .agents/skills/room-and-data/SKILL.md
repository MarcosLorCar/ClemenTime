---
name: room-and-data
description: >-
  Detailed guide for Room database entities, migrations, DAO semantics, and DataStore synchronization in ClemenTime.
  Use when modifying Room entities (Subject, ClassSlot, Exam), writing database migrations, changing ScheduleDao/ExamDao, or dealing with DataStore hashes.
---

# Room Database & Data Layer Architecture

## Data Model

Three Room entities:
- `Subject` (1) -> `ClassSlot` (N, cascade delete), exposed via `SubjectWithSlots` relation and `ScheduleDao` `Flow`s.
- `Subject` (1) -> `Exam` (N, cascade delete, `tableName = "exams"`), with a `UNIQUE` index on `(subjectId, remoteKey)` and `ExamWithSubject` projection, exposed via `ExamDao` (extended by `ScheduleDao` and mirrored in `FakeScheduleDao`).

Key fields:
- `Subject.selectedLabGroup`: Pins one lab variant. Pinned subjects are excluded from conflict solver search.
- `Subject.isDummy`: Placeholder subject, skipped by the conflict solver.
- `Subject.semester`: Academic period index `1..8` (configured via `PeriodConfig` in `data/AcademicPeriod.kt`; UI filters by `SettingsRepository.currentSemesterKey`).
- `ClassSlot.entryType`: `THEORY` or `LAB`. Theory is fixed; labs are the degrees of freedom.
- `Exam.isFromRemote` / `Exam.remoteKey` / `Exam.isHidden`: Official synced exams (`isFromRemote = true`, deterministic `remoteKey`, newline-joined `rooms`) are immutable in UI and reconciled by `(subjectId, remoteKey)` preserving `isHidden`; manual exams (`isFromRemote = false`, `remoteKey = null`) are never modified or deleted by background sync.

## Room Migrations are Explicit

- Database version 3, `exportSchema = false`, no destructive fallback.
- `MIGRATION_1_2` and `MIGRATION_2_3` are declared in `AppDatabase` **and** registered in `di/DatabaseModule`.
- `Converters.kt` includes `LocalDate` (`ISO_LOCAL_DATE`) alongside `LocalTime`.
- A schema change requires updating **both places** or the app crashes on upgrade.

## DAO Upsert Semantics

- `ScheduleDao.upsertSubjectWithSlots` runs `@Update` over **every column** and deletes all existing slots before reinserting. Multi-subject imports and diff updates batch through `@Transaction` helpers `upsertSubjectsWithSlots` and `applySubjectSlotUpdates` so all writes commit atomically with a single `Flow` invalidation.
- Any `Subject` field left at default when rebuilding a row silently overwrites user data (`notes`, `attachedFiles`, `defaultDurationMinutes`).
- Passing an empty slot list empties the subject.
- Applying slot diffs must go through `ImportRepository.applySlotDiffs`, which passes the existing `Subject` row through untouched and batches slot updates and upstream-missing subject deactivations through `applySubjectSlotUpdates` (deactivating via `updateSubjectsActiveStatus(ids, false)` without wiping slots/notes/files when a diff explicitly marks it `isSubjectMissingUpstream` against a non-empty remote period).

## Remote schedule cache

`RemoteScheduleFetcher` retries a failed catalog request on a distinct fallback host. A valid catalog missing the requested faculty ends the lookup. On a download hash mismatch, `recoverCachedSchedule` may run only when the cached hash matches the expected revision. Preserve coroutine cancellation throughout retry and recovery.

Faculty exam feeds are cached inside the same `remote_cache` directory as `exams_<uni>_<fac>.json` (exact verified raw bytes) alongside `exams_<uni>_<fac>.sha256` (lowercase SHA-256 hex digest). `RemoteScheduleCache` verifies the SHA-256 digest before decoding in both online (against `ExamsCatalogEntry.hash`) and offline (against the stored `.sha256` sidecar) flows, rejecting corrupted or hash-mismatched files. The non-`cache_` prefix keeps exam files excluded from schedule cache ID listings and `MAX_CACHED_REMOTE_SCHEDULES` eviction, while `clearRemoteCache` removes them together with cached schedules.

## DataStore Hashes

Three separate per-semester hash entries live in DataStore and have distinct meanings:
1. `last_known_schedule_hash_$semester`: The remote schedule file hash the user accepted or ignored (drives diff detection; advancing it early leaves the diff sheet empty).
2. `last_notified_schedule_hash_$semester`: Prevents duplicate notifications for the same remote version while the user has not yet accepted/ignored it.
3. `last_remote_subject_hashes_$semester`: JSON `Map<String, String>` of per-subject canonical upstream slot hashes (`ScheduleDiffChecker.computeRemoteSubjectHashes`) used to distinguish upstream schedule changes from deliberate manual user edits.
**Do not collapse or interchange them.**

Exam-related keys also live in DataStore:
- `last_known_exams_hash`: SHA-256 of the last successfully reconciled `exams.json` for the linked faculty (cleared on faculty switch/unlink).
- `exams_import_needs_sync`: Boolean recovery flag set when import-time exam sync fails so background sync retries even if `last_known_exams_hash` already matches (cleared on faculty switch/unlink).
- `exams_checked_faculty_key`: `"<universityId>/<facultyId>"` marker written when an exam hash is recorded or when the catalog confirms a faculty has no exam feed (`NoExamFeed` / `fetched.exams == null` on non-legacy catalogs), preventing repeated startup exam backfill while keeping `last_known_exams_hash` blank (cleared on faculty switch/unlink and `resetScheduleHashes`).
- `selected_exam_convocatoria`: Persisted Exams list convocatoria filter (`null`/absent = default to `Ordinaria` when present else `All`; `""` = explicit `All`; non-empty = specific convocatoria label).

## Feature discovery preferences

- The add-slot tooltip was retired. Older stores may contain `has_seen_add_slot_tooltip`. Imports and tutorial resets ignore that key.
- `seen_whats_new` stores the content identifier of the acknowledged announcement. Onboarding completion writes the current identifier in the same edit so fresh installs skip it. The debug update simulation removes only this key. Keep it independent of app versions and sync hashes.
- `seen_exam_calendar_hint` records the first tap on a marked date. It respects `onboarding_tooltips_enabled` and is cleared by `resetOnboardingAndTooltips`.

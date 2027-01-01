---
name: widget-and-workers
description: >-
  Detailed guide for Glance widget mutation push semantics, WorkManager configuration, and HiltWorker constraints in ClemenTime.
  Use when modifying home screen widgets, background workers, or WorkManager schedules.
---

# Widget & Background Workers

## Glance Widget Updates: Push, Not Reactive

- The Glance widget does **not** observe Room or Flow directly.
- Anything mutating schedule data MUST call `ScheduleWidgetUtils.updateWidget(context)`.
- ViewModels that write to the DAO already do this; any new mutation paths must follow this pattern.
- `ScheduleWidgetUtils.updateWidget` runs on `Dispatchers.IO` using a single-flight coalescing loop (no `delay(...)` settlement workarounds — Room `suspend` transactions are already committed when they return), skips `scheduleMidnightAlarm` when no widgets are pinned, and handles exceptions inside its coroutine while rethrowing `CancellationException`. `MainActivity.onStart` calls `ScheduleWidgetUtils.updateWidgetIfDateChanged(this)` to skip redundant same-day foreground resume refreshes.

## Background Schedule Sync, FCM & WorkManager

Schedule update delivery is **event-driven via FCM push**, with periodic WorkManager as a fallback:
- `ClemenTimeApplication.onCreate` triggers `FcmTopicManager.syncRegistration` once per process on an IO coroutine (rather than `MainActivity.onCreate`, avoiding churn on configuration changes).
- `worker/FcmTopicManager` reads a single `SettingsRepository.readFcmRegistrationSnapshot()` and manages topic subscriptions (`sched_{university}_{faculty}`, or `sched_{fcm_topic_prefix}`) whenever `SyncMode.ONLINE` and a faculty is linked. In steady-state online GMS mode where `previousTopic == targetTopic`, it short-circuits without GMS IPC, WorkManager writes, or DataStore writes unless `forceResubscribe = true` (passed by `ClemenTimeFirebaseMessagingService.onNewToken`). On devices without Google Play Services (GMS), or when `subscribeToTopic` fails/cancels, it falls back to periodic `ScheduleUpdateWorker` (every 6h); periodic work is only canceled after `subscribeToTopic` succeeds. In `SyncMode.OFFLINE` or unlinked state, it unsubscribes and cancels periodic work. Exam backfill is evaluated from the same snapshot and skipped once `exams_checked_faculty_key` matches the linked faculty (even when `last_known_exams_hash` stays blank for faculties without an exam feed).
- `worker/ClemenTimeFirebaseMessagingService` receives high-priority data-only pushes containing per-term hashes (`hash_{term}`) and optional `hash_exams`. It checks `hash_exams` against `last_known_exams_hash` (or `exams_import_needs_sync`) and per-term hashes against `last_known_schedule_hash_$semester` for active semesters, enqueuing an expedited one-time `ScheduleUpdateWorker` when any differs.
- `worker/ScheduleUpdateWorker` (a `@HiltWorker`) runs `performSync`:
  - Resolves the linked `(universityId, facultyId)` in `schedules_catalog.json` (falling back to `schedules_index.json` only for legacy `uclm`/`esi`).
  - Runs `ImportRepository.syncRemoteExams` and `performTimetableSync` concurrently in a single wave via `coroutineScope` + `async`, invoking `onExamChanges` before returning so exam notifications still fire before timetable notifications.
  - When the catalog entry includes `exams`, `ImportRepository.syncRemoteExams` (backed by `ExamDao.reconcileRemoteExams` / `ExamSyncReconciler`):
    - Backfills exams silently when `last_known_exams_hash` is absent (e.g., upgrades) or `exams_import_needs_sync` is set.
    - On subsequent hash changes, reconciles official exams (preserving `isHidden` and all manual exams) and posts a concise notification if any **upcoming, non-hidden** official exam for an **active** subject changed `date`, `startTime`, or `rooms`.
    - `ScheduleHashMismatchException` propagates via `hasTransientMismatch` → `Result.retry()` without advancing `last_known_exams_hash` (same retry semantics as schedule downloads).
  - In `performTimetableSync`, loads active subjects for all semesters once via `ScheduleDao.getAllActiveSubjectsWithSlots()`, short-circuits per semester on `last_known_schedule_hash_$semester`, downloads changed flat schedules concurrently up to `MAX_CONCURRENT_SCHEDULE_DOWNLOADS = 4`, and evaluates diffs + writes `SettingsRepository` hashes and `RemoteScheduleCache` sequentially in `semestersToCheck` priority order.
  - Uses `ScheduleDiffChecker` + `last_remote_subject_hashes_$semester` to detect upstream changes while ignoring deliberate manual user edits, then surfaces diffs in `ScheduleDiffBottomSheet`.

### Critical Hilt Worker Constraints

- **`@HiltWorker` requires `HiltWorkerFactory`**: WorkManager's default factory cannot construct assisted-injected workers.
- `ClemenTimeApplication` implements `Configuration.Provider` and `AndroidManifest.xml` removes `WorkManagerInitializer` from `androidx.startup.InitializationProvider`.
- **Do not undo either configuration**: removing either causes background runs to fail silently at worker instantiation.
- Periodic fallback uses `ensurePeriodicWorkScheduled` (`ExistingPeriodicWorkPolicy.KEEP`) so app launches do not reset the timer.

## Widget timetable layout

- Keep class clusters and free intervals in a single Glance `LazyColumn`. Split each free interval into non-clickable rows of at most 30 minutes. A nested column covering a long gap can exceed the RemoteViews child limit and prevent scrolling from the gap.
- Class cards open the app. Use subject names, fall back to codes only for blank names and reserve room for time and lab group when choosing title lines. Professor names belong to the in-app timetable only.

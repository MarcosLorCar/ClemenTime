---
name: schedule-pipeline
description: >-
  Guide for the ClemenTime multi-faculty schedule pipeline, including
  per-adapter declarative config.json, the ESI TV API adapter, mapping and
  normalization rules, multi-faculty publication, selective FCM, and the flat
  wire format. Use when changing schedules/, process_schedules.py, or import
  JSONs.
---

# Schedule Data Pipeline

```
process_schedules.py → registry.py → adapters/<faculty>/ (config.json, HTTP, cache, normalization)
                                   → pipeline.py (registry validation, staging, flat serialization)
                                   → publication.py (staged batch publish, v2 catalog, ESI legacy index)
                                   → notify_fcm.py (selective post-push FCM or manual test/retry)
```

The [modular pipeline contract](../../../docs/modular_schedule_pipeline.md) and
[pipeline diagrams](../../../docs/pipeline_diagrams.md) describe the adapter
boundary, declarative `config.json` loading (`schedules/script/config.py`),
multi-faculty batch publication, CI workflows, and client verification rules.
The production registry contains `uclm/esi` (ESI Ciudad Real) and `uclm/esii`
(ESII Albacete, Grado en Ingeniería Informática). Keep faculty identifiers,
public source URLs (`adapters/<faculty>/config.json`), source format, data
quirks, HTTP state, and mapping rules strictly inside each faculty adapter—do
not add faculty URLs to global `.env` or GitHub Secrets.

## Commands

Run from the root with Python 3.11 or newer (stdlib-only; no third-party dependencies required).

```bash
python process_schedules.py --all --sync --strict --report report.json --summary-file summary.md
python process_schedules.py --faculty uclm/esi --sync --strict
python process_schedules.py --faculty uclm/esi --sync --strict --force
python process_schedules.py --faculty uclm/esi --strict --fixture path/to/local.json --dist-dir scratch-dist
python process_schedules.py --all --strict --dist-dir scratch-dist
python process_schedules.py --all --index-only --report index-report.json
python process_schedules.py --faculty uclm/esi --index-only --remove-period 2C
python schedules/script/notify_fcm.py --report report.json --dry-run
python schedules/script/notify_fcm.py --faculty uclm/esi --dry-run
python -m unittest discover -s schedules/script -p "test_*.py"
```

- A successful HTTP check with unchanged content reprocesses the cached input so
  code, configuration, and mapping edits take effect.
- Multi-faculty runs stage each faculty independently. Valid faculties publish
  even if another faculty fails; failed faculties keep their last valid files
  and committed `schedules/input/` caches untouched (raw caches persist only
  after normalization and publication succeed), and initial failures never add
  empty catalog entries.
- Exit codes: `0` (all succeeded), `2` (partial success: valid faculties
  published, at least one failed), `1` (fatal/config error or all failed).
- ESI keeps `schedules/input/schedules.json`, `schedules/input/esi_meta.json`,
  `schedules/input/esi_exams.json`, `schedules/input/esi_exams_meta.json`,
  and root paths `1C.json`/`2C.json` (`legacy_index=True`).
- Optional exam feeds are declared per adapter via `exams_source_url` and
  `exams_path` in `adapters/<faculty>/config.json`. Exam fetch/normalization
  failures are isolated from timetable sync: a transient exam error retains the
  previously published `exams.json`, its catalog hash/timestamp, and prior
  `schedules/input/*_exams*.json` cache instead of blocking timetable updates.
- New faculties keep their own `schedules/script/adapters/<faculty>/config.json`,
  isolated cache `schedules/input/<faculty>/`, and nested dist paths via
  `contract.default_period_path` (`<uni>/<fac>/<period>.json`).
- Strict mode reports unresolved mappings or structural errors before changing
  public files or committed input caches.

## Wire Format & Publication Rules

- `schedules/dist/{1C,2C}.json` (ESI) and `schedules/dist/<uni>/<fac>/<period>.json`
  (new faculties) contain flat `List<JsonFlatSlot>` arrays with keys such as
  `hora_inicio`, `es_laboratorio`, and `grupo_practicas`.
- `codigo` is the short identifier (for example `FunProg1`) and `asignatura` is
  the display name. Keep both through normalization and serialization;
  `pipeline.py` rejects blank values and colliding `codigo`s across distinct
  subjects within a period.
- `JsonScheduleParser` accepts flat arrays and legacy nested custom imports
  (`years[] → groups[] → matters[]`). The pipeline publishes flat arrays.
- A published period ID must resolve to its declared index (1–8) in Android's
  `TermCodeParser`. Missing source data retains the existing file. Removing a
  previously published period requires explicit `removed_periods` on
  `FacultySpec` or `--remove-period`; an empty period requires `allow_empty=True`.
- Optional faculty exams publish to `schedules/dist/<uni>/<fac>/exams.json`
  as a flat JSON array (`id`, `periodo`, `convocatoria_id`, `convocatoria`,
  `codigo`, `codigos`, `asignatura`, `fecha`, `hora`, `aulas`) and add an
  optional `exams` block (`path`, `hash`, `updatedTime`) to the faculty's entry
  in `schedules_catalog.json` (catalog v2 only; legacy `schedules_index.json`
  is unchanged).
- Hashes cover the exact published LF bytes (enforced by `json_bytes()` and
  `.gitattributes`); unchanged hashes preserve `updatedTime`. `--index-only`
  preserves unregistered/foreign catalog entries.
- FCM dispatches only after a confirmed `git push` and only for faculties in
  `changed_schedule_faculties` (which triggers on either term hash or
  `exams.hash` changes; raw/meta changes do not trigger FCM). `notify_fcm.py`
  includes `hash_exams` in the topic payload when the faculty publishes exams.
  Failed FCM delivery never reverts pushed data; retry via `retry_fcm=true` in
  workflow dispatch or `notify_fcm.py --faculty <uni/fac>`.

## ESI & ESII Rules

- **ESI (`uclm/esi`)**: `schedules/script/adapters/esi/config.json` stores ESI's
  faculty metadata, periods, and default TV hall URL, and
  `schedules/script/adapters/esi/mappings.json` stores subject and professor
  mappings (`matters` and `professors`; clean multi-word full professor names
  and cleaned classroom names pass through, while abbreviated/unknown codes
  still fail `--strict`).
  The adapter applies subject and professor mappings, collapses common `GENERAL`
  events, preserves sessions for each attending group, rounds end times at `:50`,
  and handles lab suffixes and TV layout fields. See the
  [ESI operating guide](../../../docs/esi_api_schedule_pipeline.md) for details.
- **ESII Albacete (`uclm/esii`)**: `schedules/script/adapters/esii/config.json`
  declares `https://esiiab.uclm.es/horarios/` (schedules) and
  `https://esiiab.uclm.es/examenes/` (exams), isolated cache
  `schedules/input/esii/` (`horarios.html` + `examenes.html`, chrome-stripped
  for deterministic SHA-256 change detection), and nested outputs
  `uclm/esii/{1C,2C,exams}.json`. `schedules/script/adapters/esii/mappings.json`
  maps `/asignatura/<slug>` to globally unique short codes. All schedule slots
  are published as plain `Teoría` (`es_laboratorio: false`, lab-free), group
  headers are normalized (`I (Bilingüe)`, expanded intensifications, and
  `3º Aspectos Prof. Inf.` as year-level `3º` common), and unscheduled exam-only
  subjects (such as `Sistemas Ciber-Físicos`) are skipped with a warning.
  Resolve exam terms by subject code from the validated `FacultySchedule`
  passed to `normalize_exams` in the same run. The on-disk timetable cache
  may still contain the previous term assignments. Fall back to the ordinary
  sitting date for codes absent from the timetable. Reject truncated pages,
  incomplete tables or cards, misaligned rows and unrecognized subject links
  before replacing cached or published data.

"""Validate faculty results and publish the existing flat schedule format."""

import concurrent.futures
import re
from collections.abc import Callable, Collection, Iterable, Mapping, Sequence
from dataclasses import dataclass, replace
from datetime import date
from pathlib import Path
from typing import Any

from .contract import (
    BatchResult,
    Candidate,
    ExamAdapter,
    FacultyAdapter,
    FacultyKey,
    FacultyOutcome,
    FacultySchedule,
    FacultySpec,
    ParseFailure,
    Payload,
    SourceFailure,
    Unchanged,
)
from .notify_fcm import build_topic_name
from .publication import INDEX_FILES, json_bytes, publish_batch, safe_dist_target

DAY_NAMES = ("Lunes", "Martes", "Miércoles", "Jueves", "Viernes", "Sábado", "Domingo")
PERIOD_COUNTS = {"ANNUAL": 1, "SEMESTERS": 2, "TRIMESTERS": 3, "QUARTERS": 4, "CUSTOM": 2}
DEFAULT_MAX_WORKERS = 4


def term_index(term_id: str) -> int | None:
    # Supported wire IDs are a subset of Android's TermCodeParser.
    token = term_id.upper().rsplit("_", 1)[-1]
    if token in {"ANNUAL", "ANUAL", "YEAR"}:
        return 1
    match = re.fullmatch(r"([1-8])[CTSQPA]?|[CTSQPA]([1-8])", token)
    return int(match[1] or match[2]) if match else None


def _claim_output_path(
    dist_resolved: Path, key: FacultyKey, raw_path: str, paths: set[Path], paths_ci: set[str]
) -> None:
    """Validate one published output path and reserve it so no two outputs collide."""
    target = safe_dist_target(dist_resolved, raw_path)
    if target is None:
        raise ValueError(f"Conflicting or unsafe output path for {key}: {raw_path}")
    if target.suffix != ".json" or not all(
        re.fullmatch(r"[a-zA-Z0-9_.-]+", part) for part in target.relative_to(dist_resolved).parts
    ):
        raise ValueError(f"Invalid output path for {key}: {raw_path}")
    target_ci = target.as_posix().lower()
    if target_ci in paths_ci or any(target.is_relative_to(known) or known.is_relative_to(target) for known in paths):
        raise ValueError(f"Conflicting or unsafe output path for {key}: {raw_path}")
    paths.add(target)
    paths_ci.add(target_ci)


def validate_specs(specs: Iterable[FacultySpec], dist: Path) -> None:
    dist_resolved = dist.resolve()
    keys_ci: set[str] = set()
    university_names: dict[str, str] = {}
    topics: dict[str, FacultyKey] = {}
    paths = {dist_resolved / name for name in INDEX_FILES}
    paths_ci = {path.as_posix().lower() for path in paths}
    if any(path.is_symlink() for path in paths):
        raise ValueError("Index paths must be regular files in the distribution directory.")
    legacy_owner = None
    for spec in specs:
        key = spec.key
        if any(not re.fullmatch(r"[a-z0-9][a-z0-9_-]*", part) for part in (key.university_id, key.faculty_id)):
            raise ValueError(f"Invalid faculty key: {key}")
        key_ci = str(key).lower()
        if key_ci in keys_ci:
            raise ValueError(f"Duplicate faculty key: {key}")
        keys_ci.add(key_ci)

        existing_uni_name = university_names.get(key.university_id)
        if existing_uni_name is not None and existing_uni_name != spec.university_name:
            raise ValueError(
                f"Conflicting university names for {key.university_id!r}: "
                f"{existing_uni_name!r} vs {spec.university_name!r}."
            )
        university_names[key.university_id] = spec.university_name

        topic = build_topic_name(key.university_id, key.faculty_id, spec.fcm_topic_prefix)
        if topic in topics:
            raise ValueError(f"Conflicting FCM topic {topic!r} between {topics[topic]} and {key}.")
        topics[topic] = key

        if spec.legacy_index:
            if legacy_owner is not None:
                raise ValueError("Only one faculty can publish the legacy index.")
            legacy_owner = key

        if not spec.periods:
            raise ValueError(f"{key} has no configured periods.")
        ids = set()
        indices = set()
        for period in spec.periods:
            if period.id in ids or period.index in indices or term_index(period.id) != period.index:
                raise ValueError(f"Invalid or duplicate period {period.id!r} (index {period.index}) for {key}.")
            ids.add(period.id)
            indices.add(period.index)

            _claim_output_path(dist_resolved, key, period.path, paths, paths_ci)

        if spec.exams_path:
            _claim_output_path(dist_resolved, key, spec.exams_path, paths, paths_ci)

        removed_seen: set[str] = set()
        for removed_id in spec.removed_periods:
            if removed_id in removed_seen or removed_id in ids:
                raise ValueError(f"Invalid or overlapping removed period {removed_id!r} for {key}.")
            removed_seen.add(removed_id)

        count = spec.period_count
        if count is not None and not 1 <= count <= 8:
            raise ValueError(f"Invalid period count for {key}: {count}")
        if spec.period_type is not None:
            if spec.period_type not in PERIOD_COUNTS:
                raise ValueError(f"Invalid period type for {key}: {spec.period_type}")
            if spec.period_type != "CUSTOM" or count is None:
                count = PERIOD_COUNTS[spec.period_type]
        if count is not None and max(indices) > count:
            raise ValueError(f"The period configuration for {key} does not cover all declared indices.")


def serialize_schedule(spec: FacultySpec, schedule: FacultySchedule) -> dict[str, bytes]:
    if schedule.key != spec.key:
        raise ValueError(f"Expected schedule for {spec.key}, got {schedule.key}.")
    periods = {period.id: period for period in spec.periods}
    output = {}
    for period_id, sessions in schedule.sessions_by_period.items():
        if period_id not in periods:
            raise ValueError(f"Undeclared period {period_id!r} for {spec.key}.")
        period = periods[period_id]
        if not sessions and not period.allow_empty:
            raise ValueError(f"Empty period {period_id!r} for {spec.key}.")
        code_to_name: dict[str, str] = {}
        for session in sessions:
            code = session.subject_code.strip()
            name = session.subject_name.strip()
            if not code or not name:
                raise ValueError(f"Blank subject code or name in {period_id} for {spec.key}.")
            code_key = code.casefold()
            existing_name = code_to_name.get(code_key)
            if existing_name is not None and existing_name != name:
                raise ValueError(
                    f"Conflicting subject code {code!r} in {period_id} for {spec.key}: {existing_name!r} vs {name!r}."
                )
            code_to_name[code_key] = name
            if not 1 <= session.day <= 7 or any(
                value.second or value.microsecond or value.tzinfo is not None for value in (session.start, session.end)
            ):
                raise ValueError(f"Invalid day or time for {session.subject_code!r} in {period_id}.")
        slots = sorted(sessions, key=lambda session: (session.group, session.day, session.start, session.subject_code))
        output[period.path] = json_bytes(
            [
                {
                    "grupo": slot.group,
                    "cuatrimestre": period_id,
                    "dia": DAY_NAMES[slot.day - 1],
                    "hora_inicio": slot.start.strftime("%H:%M"),
                    "hora_fin": slot.end.strftime("%H:%M"),
                    "codigo": slot.subject_code,
                    "asignatura": slot.subject_name,
                    "tipo": slot.kind,
                    "aula": slot.room,
                    "profesor": slot.professor,
                    "es_laboratorio": slot.is_lab,
                    "grupo_practicas": slot.subgroup,
                }
                for slot in slots
            ]
        )
    if not output:
        raise ValueError(f"No publishable periods for {spec.key}.")
    return output


@dataclass(frozen=True)
class _StagedFaculty:
    schedules: dict[str, bytes]
    commit_cache: Callable[[], None] | None = None
    exam_commit_cache: Callable[[], None] | None = None
    warnings: tuple[str, ...] = ()


def _stage_exams(
    spec: FacultySpec,
    adapter: ExamAdapter,
    schedule: FacultySchedule,
    *,
    remote: bool,
    force: bool,
    prefetched_source: Candidate[bytes] | Unchanged | SourceFailure | None = None,
) -> tuple[bytes | None, Callable[[], None] | None, tuple[str, ...]]:
    """Stage optional exams without ever blocking the timetable; failures retain the published exams."""
    retained = "retained previously published exams"
    if prefetched_source is not None:
        source = prefetched_source
    else:
        source = adapter.acquire_exams(force=force) if remote else adapter.read_local_exams()
    deferred_commit: Callable[[], None] | None = None
    if isinstance(source, Unchanged):
        deferred_commit = source.commit_cache
        print(f"[Source] {spec.key}: exams unchanged. Reprocessing the cached exam input.")
        source = adapter.read_local_exams()
    if isinstance(source, SourceFailure):
        return None, None, (f"exams source: {source.diagnostic} ({retained}).",)
    exams = adapter.normalize_exams(source.payload, spec, schedule)
    if isinstance(exams, ParseFailure):
        return None, None, (f"exams parse: {exams.diagnostic} ({retained}).",)
    warnings = ()
    if exams.skipped_subjects:
        warnings = (
            f"exams: skipped {len(exams.skipped_subjects)} subject(s) not in mappings: "
            + ", ".join(exams.skipped_subjects),
        )
    return exams.content, source.commit_cache or deferred_commit, warnings


def stage_faculty(
    spec: FacultySpec,
    adapter: FacultyAdapter[Payload],
    *,
    fixture: Path | None = None,
    remote: bool = False,
    force: bool = False,
    strict: bool = False,
    prefetched_source: Candidate[Payload] | Unchanged | SourceFailure | None = None,
    prefetched_exams_source: Candidate[bytes] | Unchanged | SourceFailure | None = None,
) -> _StagedFaculty | SourceFailure | ParseFailure:
    if prefetched_source is not None:
        source = prefetched_source
    else:
        source = adapter.acquire(force=force) if remote else adapter.read_local(fixture)
    deferred_commit: Callable[[], None] | None = None
    if isinstance(source, Unchanged):
        deferred_commit = source.commit_cache
        print(f"[Source] {spec.key}: Unchanged. Reprocessing the cached input with the current pipeline.")
        source = adapter.read_local(None)
    if isinstance(source, SourceFailure):
        return source

    schedule = adapter.normalize(source.payload, strict=strict)
    if isinstance(schedule, ParseFailure):
        return schedule
    try:
        serialized = serialize_schedule(spec, schedule)
    except ValueError as error:
        return ParseFailure(str(error))
    exam_commit = None
    warnings: tuple[str, ...] = ()
    if spec.exams_path and fixture is None and getattr(adapter, "exams_enabled", False):
        exams, exam_commit, warnings = _stage_exams(
            spec,
            adapter,
            schedule,
            remote=remote,
            force=force,
            prefetched_source=prefetched_exams_source,
        )
        if exams is not None:
            serialized[spec.exams_path] = exams
    return _StagedFaculty(
        schedules=serialized,
        commit_cache=source.commit_cache or deferred_commit,
        exam_commit_cache=exam_commit,
        warnings=warnings,
    )


def _acquire_remote_sources(
    entries: Sequence[tuple[FacultySpec, FacultyAdapter[Any]]],
    *,
    fixture_by_faculty: Mapping[FacultyKey, Path] | None,
    remote_by_faculty: Mapping[FacultyKey, bool] | None,
    remote: bool,
    force: bool,
    max_workers: int,
) -> tuple[
    dict[FacultyKey, Candidate[Any] | Unchanged | SourceFailure],
    dict[FacultyKey, Candidate[bytes] | Unchanged | SourceFailure],
]:
    """Fetch all independent remote schedule and exam feeds concurrently in a bounded thread pool."""
    schedule_tasks: list[tuple[FacultyKey, FacultyAdapter[Any]]] = []
    exam_tasks: list[tuple[FacultyKey, ExamAdapter]] = []

    for spec, adapter in entries:
        fixture = fixture_by_faculty.get(spec.key) if fixture_by_faculty else None
        use_remote = remote_by_faculty.get(spec.key, remote) if remote_by_faculty else remote
        if not use_remote:
            continue
        schedule_tasks.append((spec.key, adapter))
        if spec.exams_path and fixture is None and getattr(adapter, "exams_enabled", False):
            exam_tasks.append((spec.key, adapter))

    total_tasks = len(schedule_tasks) + len(exam_tasks)
    if total_tasks == 0:
        return {}, {}

    worker_count = min(max_workers, total_tasks)
    schedule_futures: dict[FacultyKey, concurrent.futures.Future[Candidate[Any] | Unchanged | SourceFailure]] = {}
    exam_futures: dict[FacultyKey, concurrent.futures.Future[Candidate[bytes] | Unchanged | SourceFailure]] = {}

    with concurrent.futures.ThreadPoolExecutor(max_workers=worker_count) as executor:
        for key, adapter in schedule_tasks:
            schedule_futures[key] = executor.submit(adapter.acquire, force=force)
        for key, exam_adapter in exam_tasks:
            exam_futures[key] = executor.submit(exam_adapter.acquire_exams, force=force)

        schedules = {key: future.result() for key, future in schedule_futures.items()}
        exams = {key: future.result() for key, future in exam_futures.items()}

    return schedules, exams


def run_batch_pipeline(
    entries: Sequence[tuple[FacultySpec, FacultyAdapter[Any]]],
    dist: Path,
    today: date,
    *,
    all_specs: Iterable[FacultySpec] | None = None,
    fixture_by_faculty: Mapping[FacultyKey, Path] | None = None,
    remote_by_faculty: Mapping[FacultyKey, bool] | None = None,
    remote: bool = False,
    force: bool = False,
    strict: bool = False,
    remove_periods: Mapping[FacultyKey, Collection[str]] | None = None,
    max_workers: int = DEFAULT_MAX_WORKERS,
) -> BatchResult:
    """Acquire remote feeds concurrently, then stage and publish all valid faculties sequentially in one batch."""
    if max_workers < 1:
        raise ValueError("max_workers must be at least 1")
    dist_resolved = dist.resolve()
    specs_to_validate = tuple(all_specs) if all_specs is not None else tuple(spec for spec, _ in entries)
    validate_specs(specs_to_validate, dist_resolved)

    prefetched_schedules, prefetched_exams = _acquire_remote_sources(
        entries,
        fixture_by_faculty=fixture_by_faculty,
        remote_by_faculty=remote_by_faculty,
        remote=remote,
        force=force,
        max_workers=max_workers,
    )

    staged_specs: list[FacultySpec] = []
    schedules_by_faculty: dict[FacultyKey, dict[str, bytes]] = {}
    cache_commits: dict[FacultyKey, Callable[[], None]] = {}
    exam_cache_commits: dict[FacultyKey, Callable[[], None]] = {}
    warnings_by_key: dict[FacultyKey, tuple[str, ...]] = {}
    pre_failures: dict[FacultyKey, FacultyOutcome] = {}

    for spec, adapter in entries:
        fixture = fixture_by_faculty.get(spec.key) if fixture_by_faculty else None
        use_remote = remote_by_faculty.get(spec.key, remote) if remote_by_faculty else remote
        staged = stage_faculty(
            spec,
            adapter,
            fixture=fixture,
            remote=use_remote,
            force=force,
            strict=strict,
            prefetched_source=prefetched_schedules.get(spec.key),
            prefetched_exams_source=prefetched_exams.get(spec.key),
        )
        if isinstance(staged, SourceFailure):
            pre_failures[spec.key] = FacultyOutcome(
                key=spec.key,
                status="failed",
                stage="source",
                diagnostic=staged.diagnostic,
            )
            continue
        if isinstance(staged, ParseFailure):
            pre_failures[spec.key] = FacultyOutcome(
                key=spec.key,
                status="failed",
                stage="parse",
                diagnostic=staged.diagnostic,
            )
            continue
        staged_specs.append(spec)
        schedules_by_faculty[spec.key] = staged.schedules
        if staged.commit_cache is not None:
            cache_commits[spec.key] = staged.commit_cache
        if staged.exam_commit_cache is not None and spec.exams_path in staged.schedules:
            exam_cache_commits[spec.key] = staged.exam_commit_cache
        if staged.warnings:
            warnings_by_key[spec.key] = staged.warnings

    if not staged_specs:
        return BatchResult(outcomes=tuple(pre_failures[spec.key] for spec, _ in entries))

    published = publish_batch(
        specs=staged_specs,
        dist=dist_resolved,
        today=today,
        schedules_by_faculty=schedules_by_faculty,
        remove_periods=remove_periods,
        isolate_failures=True,
    )
    outcomes_by_key = {**pre_failures, **{outcome.key: outcome for outcome in published.outcomes}}
    for outcome in published.outcomes:
        if outcome.status != "failed" and outcome.key in cache_commits:
            try:
                cache_commits[outcome.key]()
            except OSError as error:
                outcomes_by_key[outcome.key] = FacultyOutcome(
                    key=outcome.key,
                    status="failed",
                    changed_periods=outcome.changed_periods,
                    written_files=outcome.written_files,
                    removed_files=outcome.removed_files,
                    stage="cache",
                    diagnostic=f"Could not persist input cache: {error}",
                )
    for outcome in published.outcomes:
        if outcome.status != "failed" and outcome.key in exam_cache_commits:
            try:
                exam_cache_commits[outcome.key]()
            except OSError as error:
                outcomes_by_key[outcome.key] = replace(
                    outcomes_by_key[outcome.key],
                    status="failed",
                    stage="cache",
                    diagnostic=f"Could not persist exams input cache: {error}",
                )
    for key, warnings in warnings_by_key.items():
        if key in outcomes_by_key:
            outcomes_by_key[key] = replace(outcomes_by_key[key], warnings=warnings)
    ordered_outcomes = tuple(outcomes_by_key[spec.key] for spec, _ in entries if spec.key in outcomes_by_key)
    return BatchResult(
        outcomes=ordered_outcomes,
        written_files=published.written_files,
        removed_files=published.removed_files,
        changed_schedule_faculties=published.changed_schedule_faculties,
    )


def format_batch_summary(result: BatchResult, *, mode: str) -> str:
    """Render a concise GitHub-flavored Markdown summary table for CI step summaries."""
    lines = [
        f"### Schedule Pipeline Summary (`{mode}`)",
        "",
        f"Overall status: **{result.status}**",
        "",
        "| Faculty | Status | Changed periods | Details |",
        "| --- | --- | --- | --- |",
    ]
    for outcome in result.outcomes:
        changed = ", ".join(outcome.changed_periods) if outcome.changed_periods else "none"
        if outcome.status == "failed":
            detail = f"{outcome.stage or 'error'}: {outcome.diagnostic or 'unknown error'}"
        elif outcome.written_files or outcome.removed_files:
            parts = []
            if outcome.written_files:
                parts.append("wrote " + ", ".join(outcome.written_files))
            if outcome.removed_files:
                parts.append("removed " + ", ".join(outcome.removed_files))
            detail = "; ".join(parts)
        else:
            detail = "No published changes"
        safe_detail = detail.replace("|", "\\|").replace("\n", " ")
        lines.append(f"| `{outcome.key}` | **{outcome.status}** | {changed} | {safe_detail} |")
    for outcome in result.outcomes:
        for warning in outcome.warnings:
            lines.extend(["", f"> **Warning** `{outcome.key}`: {warning}"])
    if result.changed_schedule_faculties:
        targets = ", ".join(f"`{key}`" for key in result.changed_schedule_faculties)
        lines.extend(["", f"Faculties eligible for FCM after confirmed push: {targets}"])
    else:
        lines.extend(["", "Faculties eligible for FCM after confirmed push: none"])
    lines.append("")
    return "\n".join(lines)

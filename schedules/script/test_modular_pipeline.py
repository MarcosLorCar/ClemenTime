"""Exercise the modular pipeline with multi-faculty publication, partial failures, explicit removals, and safety checks."""

import csv
import hashlib
import io
import json
import tempfile
import threading
import time as time_module
import unittest
from contextlib import redirect_stderr, redirect_stdout
from dataclasses import replace
from datetime import date, time
from pathlib import Path
from unittest.mock import MagicMock, patch

import process_schedules
from schedules.script.adapters.esi import ESI_KEY, EsiAdapter
from schedules.script.adapters.esi import source as esi_source
from schedules.script.adapters.esi import specification as esi_specification
from schedules.script.config import load_faculty_config
from schedules.script.contract import (
    Candidate,
    FacultyExams,
    FacultyKey,
    FacultySchedule,
    FacultySpec,
    ParseFailure,
    PeriodSpec,
    Session,
    SourceFailure,
    default_period_path,
)
from schedules.script.pipeline import format_batch_summary, run_batch_pipeline, stage_faculty, validate_specs
from schedules.script.publication import publish_batch, safe_dist_target
from schedules.script.registry import registered_faculties

FIXTURES = Path(__file__).resolve().parent / "fixtures" / "esi"
KEY = FacultyKey("mock-university", "mock-faculty")
PERIOD = PeriodSpec("P3", 3, "Study block", None, default_period_path(KEY, "P3"))
SPEC = FacultySpec(KEY, "Mock University", "Mock Faculty", (PERIOD,), period_type="CUSTOM", period_count=3)
TODAY = date(2026, 10, 15)


class CsvAdapter:
    def __init__(self, fixture: Path | None = None, *, fail_source: str | None = None, fail_parse: str | None = None):
        self.fixture = fixture
        self.fail_source = fail_source
        self.fail_parse = fail_parse

    def acquire(self, *, force: bool):
        if self.fail_source is not None:
            return SourceFailure(self.fail_source)
        if self.fixture is None:
            raise AssertionError("Fixture runs must stay offline unless a fixture is configured.")
        return Candidate(self.fixture.read_text(encoding="utf-8"))

    def read_local(self, fixture: Path | None) -> Candidate[str] | SourceFailure:
        if self.fail_source is not None:
            return SourceFailure(self.fail_source)
        target = fixture if fixture is not None else self.fixture
        if target is None:
            raise AssertionError("A CSV fixture path is required.")
        return Candidate(target.read_text(encoding="utf-8"))

    def normalize(self, payload: str, *, strict: bool) -> FacultySchedule | ParseFailure:
        if self.fail_parse is not None:
            return ParseFailure(self.fail_parse)
        sessions: dict[str, list[Session]] = {}
        for row in csv.DictReader(payload.splitlines()):
            session = Session(
                row["course"],
                row["title"],
                row["class"],
                int(row["weekday"]),
                time.fromisoformat(row["from"]),
                time.fromisoformat(row["to"]),
                "lecture",
                "",
                "",
                False,
                "",
            )
            sessions.setdefault(row["block"], []).append(session)
        return FacultySchedule(KEY, {period: tuple(slots) for period, slots in sessions.items()})


class FailingAdapter:
    def __init__(self, *, source_error: str | None = None, parse_error: str | None = None):
        self.source_error = source_error
        self.parse_error = parse_error

    def acquire(self, *, force: bool):
        if self.source_error is not None:
            return SourceFailure(self.source_error)
        return Candidate(b"[]")

    def read_local(self, fixture: Path | None):
        if self.source_error is not None:
            return SourceFailure(self.source_error)
        return Candidate(b"[]")

    def normalize(self, payload, *, strict: bool):
        return ParseFailure(self.parse_error or "Simulated parse failure")


class TestModularPipeline(unittest.TestCase):
    def setUp(self):
        self.root = Path(self.enterContext(tempfile.TemporaryDirectory()))
        self.fixture = self.root / "schedule.csv"
        self.dist = self.root / "dist"
        self.header = "block,course,title,class,weekday,from,to\n"
        self.fixture.write_text(self.header + "P3,101,Reading,A,7,08:00,09:30\n", encoding="utf-8")

    def run_csv(self, spec=SPEC):
        return run_batch_pipeline(
            entries=((spec, CsvAdapter()),),
            dist=self.dist,
            today=TODAY,
            fixture_by_faculty={spec.key: self.fixture},
            strict=True,
        )

    def snapshot(self):
        return {path.relative_to(self.dist).as_posix(): path.read_bytes() for path in self.dist.rglob("*.json")}

    def seed_esi(self, day=15):
        today = date(2026, 10, day)
        spec = esi_specification(today)
        adapter = EsiAdapter(
            self.root / "esi-input", FIXTURES / "mappings.json", "https://example.invalid/schedules.json"
        )
        with redirect_stdout(io.StringIO()):
            result = run_batch_pipeline(
                entries=((spec, adapter),),
                dist=self.dist,
                today=today,
                fixture_by_faculty={spec.key: FIXTURES / "source.json"},
                strict=True,
            )
        self.assertEqual(result.status, "ok", result.outcomes)
        return spec

    def test_non_esi_csv_publishes_only_its_declared_catalog_entry(self):
        self.assertNotIn(KEY, registered_faculties(self.root, TODAY))
        result = self.run_csv()
        self.assertEqual(result.status, "ok")
        self.assertEqual(result.written_files, frozenset({PERIOD.path, "schedules_catalog.json"}))
        self.assertFalse((self.dist / "schedules_index.json").exists())
        (slot,) = json.loads((self.dist / PERIOD.path).read_bytes())
        self.assertEqual(
            (slot["codigo"], slot["asignatura"], slot["cuatrimestre"], slot["dia"], slot["hora_inicio"]),
            ("101", "Reading", "P3", "Domingo", "08:00"),
        )
        catalog = json.loads((self.dist / "schedules_catalog.json").read_bytes())
        (university,) = catalog["universities"]
        (faculty,) = university["faculties"]
        self.assertEqual((university["id"], faculty["id"]), (KEY.university_id, KEY.faculty_id))
        self.assertEqual(faculty["period_count"], 3)
        self.assertEqual(faculty["terms"][0]["path"], PERIOD.path)

    def test_invalid_or_empty_result_preserves_last_publication(self):
        self.run_csv()
        original = self.snapshot()
        for row in (
            "",
            "1C,101,Reading,A,7,08:00,09:30\n",
            "P3,101,Reading,A,8,08:00,09:30\n",
            "P3,,Reading,A,7,08:00,09:30\n",
            "P3,101,Reading,A,1,08:00,09:30\nP3,101,Writing,B,2,10:00,11:30\n",
            "P3,abc,Reading,A,1,08:00,09:30\nP3,ABC,Writing,A,2,10:00,11:30\n",
        ):
            with self.subTest(row=row):
                self.fixture.write_text(self.header + row, encoding="utf-8")
                failed = self.run_csv()
                self.assertEqual(failed.status, "failed")
                self.assertEqual(failed.outcomes[0].stage, "parse")
                self.assertEqual(self.snapshot(), original)

    def test_unsafe_duplicate_and_mismatched_period_configuration_is_rejected(self):
        for period in (
            replace(PERIOD, path="../outside.json"),
            replace(PERIOD, path="/abs/P3.json"),
            replace(PERIOD, path="./P3.json"),
            replace(PERIOD, path="mock-university\\mock-faculty\\P3.json"),
            replace(PERIOD, path="mock-university//mock-faculty/P3.json"),
            replace(PERIOD, path="schedules_catalog.json"),
            replace(PERIOD, path="schedules_index.json"),
            replace(PERIOD, index=2),
        ):
            with self.subTest(period=period), self.assertRaises(ValueError):
                self.run_csv(replace(SPEC, periods=(period,)))

        # Path collision across faculties
        other = replace(SPEC, key=FacultyKey("mock-university", "other"))
        with self.assertRaisesRegex(ValueError, "Conflicting"):
            validate_specs((SPEC, other), self.dist.resolve())

        # Case-insensitive path collision
        case_collision = replace(
            SPEC,
            key=FacultyKey("mock-university", "other"),
            periods=(replace(PERIOD, path="mock-university/mock-faculty/p3.json"),),
        )
        with self.assertRaisesRegex(ValueError, "Conflicting"):
            validate_specs((SPEC, case_collision), self.dist.resolve())

        # Parent-child path collision
        child_collision = replace(
            SPEC,
            key=FacultyKey("mock-university", "other"),
            periods=(replace(PERIOD, path=f"{PERIOD.path}/nested.json"),),
        )
        with self.assertRaisesRegex(ValueError, "Conflicting"):
            validate_specs((SPEC, child_collision), self.dist.resolve())

        # Duplicate faculty key
        with self.assertRaisesRegex(ValueError, "Duplicate faculty key"):
            validate_specs((SPEC, SPEC), self.dist.resolve())

        # Conflicting university names for same university_id
        conflicting_uni = replace(
            SPEC,
            key=FacultyKey("mock-university", "other"),
            university_name="Different Name",
            periods=(replace(PERIOD, path="mock-university/other/P3.json"),),
        )
        with self.assertRaisesRegex(ValueError, "Conflicting university names"):
            validate_specs((SPEC, conflicting_uni), self.dist.resolve())

        # Multiple legacy index owners
        esi_spec = esi_specification(TODAY)
        second_legacy = replace(
            SPEC,
            legacy_index=True,
        )
        with self.assertRaisesRegex(ValueError, "legacy index"):
            validate_specs((esi_spec, second_legacy), self.dist.resolve())

        # Conflicting FCM topic
        topic_collision = replace(
            SPEC,
            fcm_topic_prefix="uclm_esi",
        )
        with self.assertRaisesRegex(ValueError, "Conflicting FCM topic"):
            validate_specs((esi_spec, topic_collision), self.dist.resolve())

        # Overlapping removed_periods and active periods
        with self.assertRaisesRegex(ValueError, "removed period"):
            validate_specs((replace(SPEC, removed_periods=("P3",)),), self.dist.resolve())

        self.assertFalse(self.dist.exists())

    def test_symlink_escape_inside_dist_is_rejected(self):
        self.dist.mkdir(parents=True, exist_ok=True)
        outside = self.root / "outside"
        outside.mkdir()
        link = self.dist / "mock-university"
        try:
            link.symlink_to(outside, target_is_directory=True)
        except OSError:
            # Windows without symlink privileges: verify the symlink guard via mock.
            with patch.object(Path, "is_symlink", side_effect=lambda self=None: True):
                with self.assertRaisesRegex(ValueError, "Symlink|regular files"):
                    validate_specs((SPEC,), self.dist.resolve())
            return

        with self.assertRaisesRegex(ValueError, "Symlink|Conflicting or unsafe"):
            validate_specs((SPEC,), self.dist.resolve())

    def test_safe_dist_target_validates_paths_and_rejects_symlinks(self):
        self.dist.mkdir(parents=True, exist_ok=True)
        dist_resolved = self.dist.resolve()

        self.assertEqual(safe_dist_target(self.dist, "1C.json"), dist_resolved / "1C.json")
        self.assertEqual(
            safe_dist_target(self.dist, "mock-university/mock-faculty/P3.json"),
            dist_resolved / "mock-university/mock-faculty/P3.json",
        )

        for unsafe_path in (
            "",
            ".",
            "./P3.json",
            "mock-university/./P3.json",
            "mock-university//mock-faculty/P3.json",
            "mock-university/mock-faculty/P3.json/",
            "../outside.json",
            "mock-university/../outside.json",
            "/abs/P3.json",
            "mock-university\\mock-faculty\\P3.json",
            "\\P3.json",
        ):
            with self.subTest(unsafe_path=unsafe_path):
                self.assertIsNone(safe_dist_target(self.dist, unsafe_path))

        outside = self.root / "outside"
        outside.mkdir()
        outside_file = outside / "target.json"
        outside_file.write_text("[]", encoding="utf-8")

        dir_link = self.dist / "linked-dir"
        file_link = self.dist / "linked-file.json"
        try:
            dir_link.symlink_to(outside, target_is_directory=True)
            file_link.symlink_to(outside_file)
        except OSError:
            with patch.object(Path, "is_symlink", side_effect=lambda self=None: True):
                self.assertIsNone(safe_dist_target(self.dist, "mock-university/P3.json"))
            return

        self.assertIsNone(safe_dist_target(self.dist, "linked-dir/P3.json"))
        self.assertIsNone(safe_dist_target(self.dist, "linked-file.json"))

    def test_failed_replacement_restores_previous_files(self):
        self.run_csv()
        original = self.snapshot()
        self.fixture.write_text(self.header + "P3,101,Writing,A,7,08:00,09:30\n", encoding="utf-8")
        replace_path = Path.replace

        def fail_catalog_replace(path, target):
            if target.name == "schedules_catalog.json":
                raise PermissionError("Simulated locked catalog")
            return replace_path(path, target)

        with patch.object(Path, "replace", fail_catalog_replace), self.assertRaises(PermissionError):
            self.run_csv()
        self.assertEqual(self.snapshot(), original)

    def test_esi_failure_allows_other_faculty_to_progress_without_erasing_esi(self):
        esi_spec = self.seed_esi(day=15)
        esi_1c_before = (self.dist / "1C.json").read_bytes()
        esi_2c_before = (self.dist / "2C.json").read_bytes()
        legacy_before = (self.dist / "schedules_index.json").read_bytes()

        batch = run_batch_pipeline(
            entries=(
                (esi_spec, FailingAdapter(source_error="ESI endpoint returned 503")),
                (SPEC, CsvAdapter(self.fixture)),
            ),
            dist=self.dist,
            today=date(2026, 10, 16),
            remote=True,
            strict=True,
        )

        self.assertEqual(batch.status, "partial")
        self.assertTrue(batch.has_failures)
        self.assertFalse(batch.all_failed)
        self.assertEqual(batch.changed_schedule_faculties, (KEY,))
        self.assertEqual((self.dist / "1C.json").read_bytes(), esi_1c_before)
        self.assertEqual((self.dist / "2C.json").read_bytes(), esi_2c_before)
        self.assertEqual((self.dist / "schedules_index.json").read_bytes(), legacy_before)
        self.assertTrue((self.dist / PERIOD.path).is_file())

        catalog = json.loads((self.dist / "schedules_catalog.json").read_text(encoding="utf-8"))
        uni_ids = {u["id"]: u for u in catalog["universities"]}
        self.assertIn("uclm", uni_ids)
        self.assertIn(KEY.university_id, uni_ids)
        self.assertEqual(uni_ids["uclm"]["faculties"][0]["id"], "esi")
        self.assertEqual(len(uni_ids["uclm"]["faculties"][0]["terms"]), 2)
        self.assertEqual(uni_ids[KEY.university_id]["faculties"][0]["id"], KEY.faculty_id)

        summary = format_batch_summary(batch, mode="sync")
        self.assertIn("Overall status: **partial**", summary)
        self.assertIn("`uclm/esi` | **failed**", summary)
        self.assertIn("`mock-university/mock-faculty` | **published**", summary)

    def test_initial_failure_of_new_faculty_does_not_add_empty_entry_to_catalog(self):
        esi_spec = self.seed_esi(day=15)
        esi_adapter = EsiAdapter(
            self.root / "esi-input", FIXTURES / "mappings.json", "https://example.invalid/schedules.json"
        )
        (self.root / "esi-input").mkdir(parents=True, exist_ok=True)
        (self.root / "esi-input" / "schedules.json").write_bytes((FIXTURES / "source.json").read_bytes())
        before = self.snapshot()

        with redirect_stdout(io.StringIO()):
            batch = run_batch_pipeline(
                entries=(
                    (esi_spec, esi_adapter),
                    (SPEC, FailingAdapter(parse_error="HTML structure changed")),
                ),
                dist=self.dist,
                today=date(2026, 10, 16),
                remote=False,
                strict=True,
            )

        self.assertEqual(batch.status, "partial")
        self.assertEqual(batch.changed_schedule_faculties, ())
        self.assertEqual(self.snapshot(), before)
        catalog = json.loads((self.dist / "schedules_catalog.json").read_text(encoding="utf-8"))
        self.assertEqual([u["id"] for u in catalog["universities"]], ["uclm"])
        self.assertFalse((self.dist / PERIOD.path).exists())

    def test_explicit_period_removal_required_and_unexpected_missing_period_rejected(self):
        p1 = PeriodSpec("1C", 1, "First", None, default_period_path(KEY, "1C"))
        p2 = PeriodSpec("2C", 2, "Second", None, default_period_path(KEY, "2C"))
        two_period_spec = replace(SPEC, periods=(p1, p2), period_type="SEMESTERS", period_count=2)
        self.fixture.write_text(
            self.header + "1C,101,Alpha,A,1,09:00,10:30\n2C,201,Beta,A,2,09:00,10:30\n",
            encoding="utf-8",
        )
        seeded = run_batch_pipeline(
            entries=((two_period_spec, CsvAdapter()),),
            dist=self.dist,
            today=TODAY,
            fixture_by_faculty={KEY: self.fixture},
            strict=True,
        )
        self.assertEqual(seeded.status, "ok")
        snapshot_both = self.snapshot()

        # 1) Dropping 2C from spec without explicit removal must fail and keep files intact.
        one_period_spec = replace(two_period_spec, periods=(p1,))
        with self.assertRaisesRegex(ValueError, "Refusing to remove previously published period '2C'"):
            publish_batch((one_period_spec,), self.dist, date(2026, 10, 16), {})
        self.assertEqual(self.snapshot(), snapshot_both)

        # 2) Unexpected missing file on disk for previously published 2C must also fail.
        (self.dist / p2.path).unlink()
        with self.assertRaisesRegex(ValueError, "Previously published period '2C'.*missing"):
            publish_batch((two_period_spec,), self.dist, date(2026, 10, 16), {})

        # Restore file, then explicitly authorize removing 2C via removed_periods.
        (self.dist / p2.path).write_bytes(snapshot_both[p2.path])
        explicit_spec = replace(one_period_spec, removed_periods=("2C",))
        res = publish_batch((explicit_spec,), self.dist, date(2026, 10, 16), {})
        self.assertEqual(res.status, "ok")
        self.assertEqual(res.changed_schedule_faculties, (KEY,))
        self.assertEqual(res.removed_files, frozenset({p2.path}))
        self.assertFalse((self.dist / p2.path).exists())
        catalog = json.loads((self.dist / "schedules_catalog.json").read_text(encoding="utf-8"))
        terms = catalog["universities"][0]["faculties"][0]["terms"]
        self.assertEqual([t["id"] for t in terms], ["1C"])

        # Explicitly removing the final remaining period removes the faculty cleanly without
        # listing a missing catalog entry in changed_schedule_faculties.
        retire_all = publish_batch(
            (replace(one_period_spec, removed_periods=("2C",)),),
            self.dist,
            date(2026, 10, 17),
            {},
            remove_periods={KEY: ("1C",)},
        )
        self.assertEqual(retire_all.status, "ok")
        self.assertEqual(retire_all.removed_files, frozenset({p1.path}))
        self.assertEqual(retire_all.changed_schedule_faculties, ())
        self.assertEqual(
            json.loads((self.dist / "schedules_catalog.json").read_text(encoding="utf-8"))["universities"], []
        )

    def test_manual_dist_edit_index_only_preserves_other_faculties_and_foreign_entries(self):
        esi_spec = self.seed_esi(day=15)
        self.run_csv()
        unpublished_key = FacultyKey("mock-university", "unpublished")
        unpublished_spec = FacultySpec(
            unpublished_key,
            "Mock University",
            "Unpublished Faculty",
            (PeriodSpec("1C", 1, "First", None, default_period_path(unpublished_key, "1C")),),
        )

        # Inject a foreign (unregistered) faculty entry into schedules_catalog.json.
        catalog_path = self.dist / "schedules_catalog.json"
        catalog = json.loads(catalog_path.read_text(encoding="utf-8"))
        foreign_uni = {
            "id": "external",
            "name": "External Community University",
            "faculties": [
                {
                    "id": "community",
                    "name": "Community Maintained Faculty",
                    "terms": [
                        {
                            "id": "1C",
                            "name": "1C",
                            "description": "Hand maintained",
                            "path": "external/community/1C.json",
                            "hash": "foreign-hash-123",
                            "updatedTime": "2026-09-01",
                        }
                    ],
                }
            ],
        }
        catalog["universities"].append(foreign_uni)
        catalog_path.write_text(json.dumps(catalog, indent=2) + "\n", encoding="utf-8")
        legacy_before = (self.dist / "schedules_index.json").read_bytes()

        # Simulate a manual edit to ONLY the non-ESI faculty's dist JSON.
        non_esi_file = self.dist / PERIOD.path
        edited_bytes = non_esi_file.read_bytes() + b"\n"
        non_esi_file.write_bytes(edited_bytes)

        result = publish_batch(
            specs=(esi_spec, SPEC, unpublished_spec),
            dist=self.dist,
            today=date(2026, 10, 20),
            schedules_by_faculty={},
            index_only=True,
            isolate_failures=True,
        )

        self.assertEqual(result.status, "ok")
        self.assertEqual(result.changed_schedule_faculties, (KEY,))
        self.assertEqual((self.dist / "schedules_index.json").read_bytes(), legacy_before)

        updated_catalog = json.loads(catalog_path.read_text(encoding="utf-8"))
        unis = {u["id"]: u for u in updated_catalog["universities"]}
        # ESI preserved untouched with original updatedTime
        self.assertEqual(unis["uclm"]["faculties"][0]["terms"][0]["updatedTime"], "2026-10-15")
        # Non-ESI updated with new hash and updatedTime; unpublished NOT added
        mock_facs = {f["id"]: f for f in unis[KEY.university_id]["faculties"]}
        self.assertEqual(set(mock_facs), {KEY.faculty_id})
        self.assertEqual(mock_facs[KEY.faculty_id]["terms"][0]["hash"], hashlib.sha256(edited_bytes).hexdigest())
        self.assertEqual(mock_facs[KEY.faculty_id]["terms"][0]["updatedTime"], "2026-10-20")
        # Foreign entry preserved verbatim
        self.assertEqual(unis["external"], foreign_uni)

    def test_cli_all_partial_failure_returns_exit_2_and_writes_report_and_summary(self):
        esi_spec = self.seed_esi(day=15)
        fake_registry = {
            ESI_KEY: (esi_spec, FailingAdapter(source_error="Simulated ESI timeout")),
            KEY: (SPEC, CsvAdapter(self.fixture)),
        }
        report_path = self.root / "report.json"
        summary_path = self.root / "summary.md"

        with (
            patch.object(process_schedules, "registered_faculties", return_value=fake_registry),
            redirect_stdout(io.StringIO()),
            redirect_stderr(io.StringIO()),
        ):
            rc = process_schedules.main(
                [
                    "--all",
                    "--sync",
                    "--strict",
                    "--dist-dir",
                    str(self.dist),
                    "--report",
                    str(report_path),
                    "--summary-file",
                    str(summary_path),
                ]
            )

        self.assertEqual(rc, process_schedules.EXIT_PARTIAL)
        report = json.loads(report_path.read_text(encoding="utf-8"))
        self.assertEqual(report["status"], "partial")
        self.assertEqual(report["changed_schedule_faculties"], [str(KEY)])
        summary = summary_path.read_text(encoding="utf-8")
        self.assertIn("Overall status: **partial**", summary)
        self.assertIn("Simulated ESI timeout", summary)

    def test_declarative_faculty_config_loads_defaults_and_rejects_missing_fields(self):
        cfg_path = self.root / "config.json"
        cfg_path.write_text(
            json.dumps(
                {
                    "university_id": "uclm",
                    "university_name": "Universidad de Castilla-La Mancha",
                    "faculty_id": "sample",
                    "faculty_name": "Sample Faculty",
                    "fcm_topic_prefix": "uclm_sample",
                    "source_url": "https://example.invalid/sample/horarios",
                    "period_type": "SEMESTERS",
                    "period_count": 2,
                    "periods": [
                        {
                            "id": "1C",
                            "index": 1,
                            "name": "Primer Cuatrimestre",
                            "description_template": "Sample 1C ({academic_year})",
                        },
                    ],
                }
            ),
            encoding="utf-8",
        )
        loaded = load_faculty_config(cfg_path, TODAY)
        self.assertEqual(loaded.source_url, "https://example.invalid/sample/horarios")
        self.assertEqual(loaded.spec.key, FacultyKey("uclm", "sample"))
        self.assertEqual(loaded.spec.periods[0].path, "uclm/sample/1C.json")
        self.assertEqual(loaded.spec.periods[0].description, "Sample 1C (2026-2027)")
        self.assertFalse(loaded.spec.legacy_index)

        # Missing source_url is rejected visibly.
        cfg_path.write_text(
            json.dumps(
                {
                    "university_id": "uclm",
                    "university_name": "UCLM",
                    "faculty_id": "sample",
                    "faculty_name": "Sample",
                    "periods": [{"id": "1C", "index": 1, "name": "1C"}],
                }
            ),
            encoding="utf-8",
        )
        with self.assertRaisesRegex(ValueError, "source_url"):
            load_faculty_config(cfg_path, TODAY)

    def test_partial_batch_parse_failure_does_not_overwrite_failed_faculty_cache(self):
        esi_spec = self.seed_esi(day=15)
        esi_input = self.root / "esi-input"
        esi_input.mkdir(parents=True, exist_ok=True)
        valid_source = (FIXTURES / "source.json").read_bytes()
        cache_path = esi_input / "schedules.json"
        meta_path = esi_input / "esi_meta.json"
        cache_path.write_bytes(valid_source)
        initial_meta = {
            "url": "https://example.invalid/schedules.json",
            "last_modified": "Mon, 19 Oct 2026 07:06:11 GMT",
            "etag": '"initial"',
            "sha256": hashlib.sha256(valid_source).hexdigest(),
        }
        meta_path.write_text(json.dumps(initial_meta, indent=2) + "\n", encoding="utf-8")

        bad_entries = json.loads(valid_source.decode("utf-8"))
        bad_entries[0]["asignatura"] = "UNKNOWN_SUBJECT_999"
        bad_payload = json.dumps(bad_entries).encode("utf-8")

        get_resp = MagicMock()
        get_resp.__enter__.return_value.headers = {"ETag": '"broken-update"'}
        get_resp.__enter__.return_value.read.return_value = bad_payload

        esi_adapter = EsiAdapter(esi_input, FIXTURES / "mappings.json", "https://example.invalid/schedules.json")
        with patch.object(esi_source.urllib.request, "urlopen", side_effect=[get_resp]):
            batch = run_batch_pipeline(
                entries=((esi_spec, esi_adapter), (SPEC, CsvAdapter(self.fixture))),
                dist=self.dist,
                today=date(2026, 10, 16),
                remote=True,
                strict=True,
            )

        self.assertEqual(batch.status, "partial")
        self.assertEqual(batch.changed_schedule_faculties, (KEY,))
        self.assertTrue((self.dist / PERIOD.path).is_file())
        # Failed ESI adapter must leave its committed input cache and metadata untouched.
        self.assertEqual(cache_path.read_bytes(), valid_source)
        self.assertEqual(json.loads(meta_path.read_text(encoding="utf-8")), initial_meta)

    def test_cli_single_faculty_index_only_failure_writes_report_and_summary(self):
        esi_spec = self.seed_esi(day=15)
        (self.dist / "2C.json").unlink()
        fake_registry = {
            ESI_KEY: (
                esi_spec,
                EsiAdapter(
                    self.root / "esi-input", FIXTURES / "mappings.json", "https://example.invalid/schedules.json"
                ),
            ),
        }
        report_path = self.root / "index-report.json"
        summary_path = self.root / "index-summary.md"

        with (
            patch.object(process_schedules, "registered_faculties", return_value=fake_registry),
            redirect_stdout(io.StringIO()),
            redirect_stderr(io.StringIO()),
        ):
            rc = process_schedules.main(
                [
                    "--all",
                    "--index-only",
                    "--dist-dir",
                    str(self.dist),
                    "--report",
                    str(report_path),
                    "--summary-file",
                    str(summary_path),
                ]
            )

        self.assertEqual(rc, process_schedules.EXIT_FATAL)
        self.assertTrue(report_path.is_file())
        report = json.loads(report_path.read_text(encoding="utf-8"))
        self.assertEqual(report["status"], "failed")
        self.assertEqual(report["faculties"][0]["stage"], "publication")
        summary = summary_path.read_text(encoding="utf-8")
        self.assertIn("Overall status: **failed**", summary)
        self.assertIn("Previously published period '2C'", summary)

    def test_publication_failure_skips_cache_commit_and_cache_oserror_is_isolated(self):
        # 1) Publication-stage failure must not invoke commit_cache.
        p1 = PeriodSpec("1C", 1, "First", None, default_period_path(KEY, "1C"))
        p2 = PeriodSpec("2C", 2, "Second", None, default_period_path(KEY, "2C"))
        two_period_spec = replace(SPEC, periods=(p1, p2), period_type="SEMESTERS", period_count=2)
        self.fixture.write_text(
            self.header + "1C,101,Alpha,A,1,09:00,10:30\n2C,201,Beta,A,2,09:00,10:30\n",
            encoding="utf-8",
        )
        seeded = run_batch_pipeline(
            entries=((two_period_spec, CsvAdapter()),),
            dist=self.dist,
            today=TODAY,
            fixture_by_faculty={KEY: self.fixture},
            strict=True,
        )
        self.assertEqual(seeded.status, "ok")

        committed: list[str] = []

        class TrackingCsvAdapter(CsvAdapter):
            def __init__(self, fixture: Path, label: str, *, fail_commit: bool = False):
                super().__init__(fixture)
                self.label = label
                self.fail_commit = fail_commit

            def acquire(self, *, force: bool):
                def _commit():
                    if self.fail_commit:
                        raise PermissionError("read-only cache")
                    committed.append(self.label)

                return Candidate(self.fixture.read_text(encoding="utf-8"), commit_cache=_commit)

        # Dropping 2C without explicit removal passes staging (only 1C in fixture)
        # and fails at publication stage -> commit_cache must not run.
        one_period_fixture = self.root / "one_period.csv"
        one_period_fixture.write_text(self.header + "1C,101,Alpha,A,1,09:00,10:30\n", encoding="utf-8")
        one_period_spec = replace(two_period_spec, periods=(p1,))
        pub_fail = run_batch_pipeline(
            entries=((one_period_spec, TrackingCsvAdapter(one_period_fixture, "dropped")),),
            dist=self.dist,
            today=date(2026, 10, 16),
            remote=True,
            strict=True,
        )
        self.assertEqual(pub_fail.status, "failed")
        self.assertEqual(pub_fail.outcomes[0].stage, "publication")
        self.assertEqual(committed, [])

        # 2) Cache-commit OSError for one faculty is isolated without blocking another faculty's commit.
        other_key = FacultyKey("mock-university", "other-faculty")
        other_period = PeriodSpec("P3", 3, "Study block", None, default_period_path(other_key, "P3"))
        other_spec = FacultySpec(
            other_key, "Mock University", "Other Faculty", (other_period,), period_type="CUSTOM", period_count=3
        )
        other_fixture = self.root / "other.csv"
        other_fixture.write_text(self.header + "P3,202,Lab,A,2,10:00,11:30\n", encoding="utf-8")

        class OtherCsvAdapter(TrackingCsvAdapter):
            def normalize(self, payload: str, *, strict: bool):
                parsed = super().normalize(payload, strict=strict)
                if isinstance(parsed, ParseFailure):
                    return parsed
                return FacultySchedule(other_key, parsed.sessions_by_period)

        partial = run_batch_pipeline(
            entries=(
                (two_period_spec, TrackingCsvAdapter(self.fixture, "first", fail_commit=True)),
                (other_spec, OtherCsvAdapter(other_fixture, "second")),
            ),
            dist=self.dist,
            today=date(2026, 10, 16),
            remote=True,
            strict=True,
        )
        self.assertEqual(partial.status, "partial")
        self.assertEqual(partial.outcomes[0].stage, "cache")
        self.assertIn("read-only cache", partial.outcomes[0].diagnostic or "")
        self.assertEqual(partial.outcomes[1].status, "published")
        self.assertEqual(committed, ["second"])

    def _make_concurrent_faculty(self, faculty_id: str, subject_code: str, subject_name: str):
        key = FacultyKey("mock-university", faculty_id)
        period = PeriodSpec("1C", 1, "First", None, default_period_path(key, "1C"))
        spec = FacultySpec(
            key,
            "Mock University",
            f"Faculty {faculty_id}",
            (period,),
            period_type="SEMESTERS",
            period_count=2,
            exams_path=f"mock-university/{faculty_id}/exams.json",
        )
        payload = self.header + f"1C,{subject_code},{subject_name},A,1,09:00,10:30\n"
        exams_payload = (
            json.dumps([{"id": f"ord-1c:{subject_code}", "asignatura": subject_name}]).encode("utf-8") + b"\n"
        )
        return key, spec, payload, exams_payload

    def test_concurrent_remote_acquisition_and_main_thread_sequential_normalization(self):
        barrier = threading.Barrier(4, timeout=5.0)
        main_thread = threading.main_thread()
        normalize_events: list[tuple[str, bool]] = []
        commit_events: list[tuple[str, bool]] = []

        class BarrierExamAdapter:
            exams_enabled = True

            def __init__(self, key: FacultyKey, payload: str, exams_payload: bytes):
                self.key = key
                self.payload = payload
                self.exams_payload = exams_payload

            def acquire(self, *, force: bool):
                barrier.wait()

                def _commit():
                    commit_events.append((f"{self.key}:schedule", threading.current_thread() is main_thread))

                return Candidate(self.payload, commit_cache=_commit)

            def read_local(self, fixture: Path | None):
                return Candidate(self.payload)

            def normalize(self, payload: str, *, strict: bool):
                normalize_events.append((f"{self.key}:schedule", threading.current_thread() is main_thread))
                sessions = tuple(
                    Session(
                        row["course"],
                        row["title"],
                        row["class"],
                        int(row["weekday"]),
                        time.fromisoformat(row["from"]),
                        time.fromisoformat(row["to"]),
                        "lecture",
                        "",
                        "",
                        False,
                        "",
                    )
                    for row in csv.DictReader(payload.splitlines())
                )
                return FacultySchedule(self.key, {"1C": sessions})

            def acquire_exams(self, *, force: bool):
                barrier.wait()

                def _commit():
                    commit_events.append((f"{self.key}:exams", threading.current_thread() is main_thread))

                return Candidate(self.exams_payload, commit_cache=_commit)

            def read_local_exams(self):
                return Candidate(self.exams_payload)

            def normalize_exams(self, payload: bytes, spec: FacultySpec, schedule: FacultySchedule):
                normalize_events.append((f"{self.key}:exams", threading.current_thread() is main_thread))
                return FacultyExams(content=payload)

        key_a, spec_a, payload_a, exams_a = self._make_concurrent_faculty("alpha", "101", "Algorithms")
        key_b, spec_b, payload_b, exams_b = self._make_concurrent_faculty("beta", "202", "Databases")
        entries = (
            (spec_a, BarrierExamAdapter(key_a, payload_a, exams_a)),
            (spec_b, BarrierExamAdapter(key_b, payload_b, exams_b)),
        )

        result = run_batch_pipeline(
            entries=entries, dist=self.dist, today=TODAY, remote=True, strict=True, max_workers=4
        )

        self.assertEqual(result.status, "ok")
        self.assertEqual([outcome.key for outcome in result.outcomes], [key_a, key_b])
        self.assertEqual(
            normalize_events,
            [
                (f"{key_a}:schedule", True),
                (f"{key_a}:exams", True),
                (f"{key_b}:schedule", True),
                (f"{key_b}:exams", True),
            ],
        )
        self.assertEqual(
            commit_events,
            [
                (f"{key_a}:schedule", True),
                (f"{key_b}:schedule", True),
                (f"{key_a}:exams", True),
                (f"{key_b}:exams", True),
            ],
        )

    def test_max_workers_bounds_concurrency_and_rejects_invalid_values(self):
        with self.assertRaises(ValueError):
            run_batch_pipeline(entries=(), dist=self.dist, today=TODAY, max_workers=0)

        lock = threading.Lock()
        active = 0
        peak = 0
        two_active = threading.Barrier(2, timeout=5.0)
        first_wave_done = threading.Event()

        class CappedAdapter:
            exams_enabled = True

            def __init__(self, key: FacultyKey, payload: str, exams_payload: bytes):
                self.key = key
                self.payload = payload
                self.exams_payload = exams_payload

            def _track(self):
                nonlocal active, peak
                with lock:
                    active += 1
                    peak = max(peak, active)
                try:
                    if not first_wave_done.is_set():
                        try:
                            two_active.wait()
                            first_wave_done.set()
                        except threading.BrokenBarrierError:
                            pass
                    time_module.sleep(0.05)
                finally:
                    with lock:
                        active -= 1

            def acquire(self, *, force: bool):
                self._track()
                return Candidate(self.payload)

            def read_local(self, fixture: Path | None):
                return Candidate(self.payload)

            def normalize(self, payload: str, *, strict: bool):
                row = next(csv.DictReader(payload.splitlines()))
                return FacultySchedule(
                    self.key,
                    {
                        "1C": (
                            Session(
                                row["course"],
                                row["title"],
                                row["class"],
                                int(row["weekday"]),
                                time.fromisoformat(row["from"]),
                                time.fromisoformat(row["to"]),
                                "lecture",
                                "",
                                "",
                                False,
                                "",
                            ),
                        )
                    },
                )

            def acquire_exams(self, *, force: bool):
                self._track()
                return Candidate(self.exams_payload)

            def read_local_exams(self):
                return Candidate(self.exams_payload)

            def normalize_exams(self, payload: bytes, spec: FacultySpec, schedule: FacultySchedule):
                return FacultyExams(content=payload)

        key_a, spec_a, payload_a, exams_a = self._make_concurrent_faculty("alpha", "101", "Algorithms")
        key_b, spec_b, payload_b, exams_b = self._make_concurrent_faculty("beta", "202", "Databases")
        entries = (
            (spec_a, CappedAdapter(key_a, payload_a, exams_a)),
            (spec_b, CappedAdapter(key_b, payload_b, exams_b)),
        )

        result = run_batch_pipeline(
            entries=entries, dist=self.dist, today=TODAY, remote=True, strict=True, max_workers=2
        )
        self.assertEqual(result.status, "ok")
        self.assertEqual(peak, 2)

    def test_concurrent_acquisition_benchmark_beats_sequential_with_identical_outputs(self):
        delay_seconds = 0.25

        class DelayedExamAdapter:
            exams_enabled = True

            def __init__(self, key: FacultyKey, payload: str, exams_payload: bytes):
                self.key = key
                self.payload = payload
                self.exams_payload = exams_payload

            def acquire(self, *, force: bool):
                time_module.sleep(delay_seconds)
                return Candidate(self.payload)

            def read_local(self, fixture: Path | None):
                return Candidate(self.payload)

            def normalize(self, payload: str, *, strict: bool):
                row = next(csv.DictReader(payload.splitlines()))
                return FacultySchedule(
                    self.key,
                    {
                        "1C": (
                            Session(
                                row["course"],
                                row["title"],
                                row["class"],
                                int(row["weekday"]),
                                time.fromisoformat(row["from"]),
                                time.fromisoformat(row["to"]),
                                "lecture",
                                "",
                                "",
                                False,
                                "",
                            ),
                        )
                    },
                )

            def acquire_exams(self, *, force: bool):
                time_module.sleep(delay_seconds)
                return Candidate(self.exams_payload)

            def read_local_exams(self):
                return Candidate(self.exams_payload)

            def normalize_exams(self, payload: bytes, spec: FacultySpec, schedule: FacultySchedule):
                return FacultyExams(content=payload)

        key_a, spec_a, payload_a, exams_a = self._make_concurrent_faculty("alpha", "101", "Algorithms")
        key_b, spec_b, payload_b, exams_b = self._make_concurrent_faculty("beta", "202", "Databases")
        entries = (
            (spec_a, DelayedExamAdapter(key_a, payload_a, exams_a)),
            (spec_b, DelayedExamAdapter(key_b, payload_b, exams_b)),
        )

        seq_dist = self.root / "dist-seq"
        t0 = time_module.monotonic()
        seq_result = run_batch_pipeline(
            entries=entries, dist=seq_dist, today=TODAY, remote=True, strict=True, max_workers=1
        )
        seq_elapsed = time_module.monotonic() - t0

        par_dist = self.root / "dist-par"
        t1 = time_module.monotonic()
        par_result = run_batch_pipeline(
            entries=entries, dist=par_dist, today=TODAY, remote=True, strict=True, max_workers=4
        )
        par_elapsed = time_module.monotonic() - t1

        self.assertEqual(par_result, seq_result)
        seq_files = {p.relative_to(seq_dist).as_posix(): p.read_bytes() for p in seq_dist.rglob("*.json")}
        par_files = {p.relative_to(par_dist).as_posix(): p.read_bytes() for p in par_dist.rglob("*.json")}
        self.assertEqual(par_files, seq_files)
        self.assertLess(
            par_elapsed,
            seq_elapsed * 0.6,
            f"Expected concurrent fetch ({par_elapsed:.3f}s) to be significantly faster than sequential ({seq_elapsed:.3f}s)",
        )

    def test_stage_faculty_supports_direct_and_prefetched_callers(self):
        key, spec, payload, exams_payload = self._make_concurrent_faculty("alpha", "101", "Algorithms")
        calls: list[str] = []

        class RecordingAdapter:
            exams_enabled = True

            def acquire(self, *, force: bool):
                calls.append("acquire")
                return Candidate(payload)

            def read_local(self, fixture: Path | None):
                calls.append("read_local")
                return Candidate(payload)

            def normalize(self, raw: str, *, strict: bool):
                row = next(csv.DictReader(raw.splitlines()))
                return FacultySchedule(
                    key,
                    {
                        "1C": (
                            Session(
                                row["course"],
                                row["title"],
                                row["class"],
                                int(row["weekday"]),
                                time.fromisoformat(row["from"]),
                                time.fromisoformat(row["to"]),
                                "lecture",
                                "",
                                "",
                                False,
                                "",
                            ),
                        )
                    },
                )

            def acquire_exams(self, *, force: bool):
                calls.append("acquire_exams")
                return Candidate(exams_payload)

            def read_local_exams(self):
                calls.append("read_local_exams")
                return Candidate(exams_payload)

            def normalize_exams(self, raw: bytes, spec: FacultySpec, schedule: FacultySchedule):
                return FacultyExams(content=raw)

        adapter = RecordingAdapter()
        direct = stage_faculty(spec, adapter, remote=True, strict=True)
        self.assertEqual(calls, ["acquire", "acquire_exams"])

        calls.clear()
        prefetched = stage_faculty(
            spec,
            adapter,
            remote=True,
            strict=True,
            prefetched_source=Candidate(payload),
            prefetched_exams_source=Candidate(exams_payload),
        )
        self.assertEqual(calls, [])
        self.assertEqual(prefetched.schedules, direct.schedules)

    def test_hanging_endpoint_does_not_delay_other_faculties_or_exam_feeds(self):
        key_a, spec_a, payload_a, exams_a = self._make_concurrent_faculty("alpha", "101", "Algorithms")
        key_b, spec_b, payload_b, exams_b = self._make_concurrent_faculty("beta", "202", "Databases")
        lock = threading.Lock()
        completed_fast: set[str] = set()
        all_fast_done = threading.Event()

        def mark_fast_done(name: str) -> None:
            with lock:
                completed_fast.add(name)
                if len(completed_fast) == 3:
                    all_fast_done.set()

        class HangingScheduleAdapter:
            exams_enabled = True

            def __init__(self, key: FacultyKey, payload: str, exams_payload: bytes, *, hang_schedule: bool):
                self.key = key
                self.payload = payload
                self.exams_payload = exams_payload
                self.hang_schedule = hang_schedule

            def acquire(self, *, force: bool):
                if self.hang_schedule:
                    if not all_fast_done.wait(timeout=5.0):
                        raise AssertionError("Hanging endpoint blocked other remote acquisitions")
                    return SourceFailure("Simulated slow timeout")
                mark_fast_done(f"{self.key}:schedule")
                return Candidate(self.payload)

            def read_local(self, fixture: Path | None):
                return Candidate(self.payload)

            def normalize(self, payload: str, *, strict: bool):
                row = next(csv.DictReader(payload.splitlines()))
                return FacultySchedule(
                    self.key,
                    {
                        "1C": (
                            Session(
                                row["course"],
                                row["title"],
                                row["class"],
                                int(row["weekday"]),
                                time.fromisoformat(row["from"]),
                                time.fromisoformat(row["to"]),
                                "lecture",
                                "",
                                "",
                                False,
                                "",
                            ),
                        )
                    },
                )

            def acquire_exams(self, *, force: bool):
                mark_fast_done(f"{self.key}:exams")
                return Candidate(self.exams_payload)

            def read_local_exams(self):
                return Candidate(self.exams_payload)

            def normalize_exams(self, payload: bytes, spec: FacultySpec, schedule: FacultySchedule):
                return FacultyExams(content=payload)

        entries = (
            (spec_a, HangingScheduleAdapter(key_a, payload_a, exams_a, hang_schedule=True)),
            (spec_b, HangingScheduleAdapter(key_b, payload_b, exams_b, hang_schedule=False)),
        )
        result = run_batch_pipeline(
            entries=entries, dist=self.dist, today=TODAY, remote=True, strict=True, max_workers=4
        )
        self.assertEqual(result.status, "partial")
        self.assertEqual([outcome.key for outcome in result.outcomes], [key_a, key_b])
        self.assertEqual(result.outcomes[0].status, "failed")
        self.assertEqual(result.outcomes[0].stage, "source")
        self.assertEqual(result.outcomes[1].status, "published")
        self.assertTrue(all_fast_done.is_set())

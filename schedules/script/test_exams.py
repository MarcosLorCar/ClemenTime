"""Exercise optional ESI exam fetching, normalization, publication, failure isolation, and FCM hashing."""

import hashlib
import io
import json
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from dataclasses import dataclass, replace
from datetime import date, time
from pathlib import Path
from unittest.mock import MagicMock, patch

import process_schedules
from schedules.script.adapters.esi import EsiAdapter, load_config, source
from schedules.script.adapters.esi import specification as esi_specification
from schedules.script.adapters.esi.exams import normalize_exams
from schedules.script.config import load_faculty_config
from schedules.script.contract import (
    Candidate,
    FacultySchedule,
    ParseFailure,
    Session,
    SourceFailure,
    Unchanged,
)
from schedules.script.notify_fcm import build_fcm_messages
from schedules.script.pipeline import format_batch_summary, run_batch_pipeline, validate_specs
from schedules.script.publication import CATALOG, LEGACY_INDEX

SCRIPT_DIR = Path(__file__).resolve().parent
EXAMS_FIXTURE = SCRIPT_DIR / "fixtures" / "esi" / "examenes.json"
REAL_MAPPINGS = SCRIPT_DIR / "adapters" / "esi" / "mappings.json"
TODAY = date(2026, 12, 7)
SPEC = esi_specification(TODAY)
EXAMS_PATH = "uclm/esi/exams.json"


def _session(code: str, name: str, day: int = 1) -> Session:
    return Session(code, name, "A", day, time(9), time(11), "Teoría", "0.04", "Prof", False, "")


@dataclass(frozen=True)
class StubEsiAdapter(EsiAdapter):
    """Real ESI exam normalization over canned timetable/exam acquisition (no network)."""

    exam_outcome: object = None
    timetable_day: int = 1

    def acquire(self, *, force: bool):
        return self.read_local(None)

    def read_local(self, fixture):
        return Candidate(b"timetable")

    def normalize(self, payload, *, strict: bool):
        sessions = {
            "1C": (_session("FunProg1", "Fundamentos de la Programación I", self.timetable_day),),
            "2C": (_session("Algebra", "Álgebra y Matemática Discreta"),),
        }
        return FacultySchedule(self.key, sessions)

    def acquire_exams(self, *, force: bool):
        return self.exam_outcome

    def read_local_exams(self):
        return self.exam_outcome


def _exam_candidate(cache: Path | None = None, payload: bytes | None = None) -> Candidate[bytes]:
    data = payload if payload is not None else EXAMS_FIXTURE.read_bytes()

    def commit() -> None:
        if cache is not None:
            cache.write_bytes(data)

    return Candidate(data, commit_cache=commit)


def _run(adapter: StubEsiAdapter, dist: Path, **kwargs):
    with redirect_stdout(io.StringIO()):
        return run_batch_pipeline(
            entries=((SPEC, adapter),), dist=dist, today=TODAY, remote=True, strict=True, **kwargs
        )


class EsiExamNormalizationTest(unittest.TestCase):
    def setUp(self):
        self.adapter = EsiAdapter(Path("unused"), mappings_path=REAL_MAPPINGS)

    def normalize(self, payload: bytes | None = None):
        return self.adapter.normalize_exams(payload or EXAMS_FIXTURE.read_bytes(), SPEC)

    def test_mappings_use_official_exam_names_verbatim(self):
        matters = json.loads(REAL_MAPPINGS.read_text(encoding="utf-8"))["matters"]
        expected = {
            "Algebra": "Álgebra y Matemática Discreta",
            "Álgebra": "Álgebra y Matemática Discreta",
            "Cálculo": "Cálculo y Métodos Numéricos",
            "Física": "Fundamentos Físicos de la Informática",
            "FunProg1": "Fundamentos de la Programación I",
            "FPII": "Fundamentos de la Programación II",
            "SSOO1": "Sistemas Operativos",
            "IPO1": "Interacción Persona-Ordenador I",
            "DiseñoSW": "Diseño de Software",
            "PCTR": "Programación Concurrente y Tiempo Real",
            "SistConocimiento": "Sistemas basados en Conocimiento",
            "TecSWeb": "Tecnologías y Sistemas Web",
            "TeoríaAC": "Teoría de Autómatas y Computación",
        }
        for code, name in expected.items():
            self.assertEqual(name, matters[code], code)

    def test_wire_format_aliases_padding_rooms_and_skipped_subjects(self):
        result = self.normalize()
        self.assertEqual(("Diseño VLSI",), result.skipped_subjects)
        exams = json.loads(result.content)
        self.assertEqual(
            ["ord-1c:FunProg1", "ord-1c:SisInt", "ord-1c:FunGesEmp", "ord-2c:Algebra"], [e["id"] for e in exams]
        )
        fun_prog = exams[0]
        self.assertEqual(
            {
                "id": "ord-1c:FunProg1",
                "periodo": "1C",
                "convocatoria_id": "ord-1c",
                "convocatoria": "Ordinaria",
                "codigo": "FunProg1",
                "codigos": ["FunProg1"],
                "asignatura": "Fundamentos de la Programación I",
                "fecha": "2026-12-17",
                "hora": "09:00",
                "aulas": ["Charles Babbage", "Hedy Lamarr", "Edsger W. Dijkstra", "Claude Shannon", "-1.22"],
            },
            fun_prog,
        )
        by_id = {e["id"]: e for e in exams}
        self.assertEqual(["Algebra", "Álgebra"], by_id["ord-2c:Algebra"]["codigos"])
        self.assertEqual("2C", by_id["ord-2c:Algebra"]["periodo"])
        self.assertEqual(["Ada Lovelace", "-1.22"], by_id["ord-2c:Algebra"]["aulas"])
        self.assertEqual(["FunGesEmp", "FunGesEmpr"], by_id["ord-1c:FunGesEmp"]["codigos"])
        self.assertEqual(["SisInt", "SistInt"], by_id["ord-1c:SisInt"]["codigos"])
        self.assertEqual([], by_id["ord-1c:SisInt"]["aulas"])
        self.assertEqual("16:00", by_id["ord-1c:FunGesEmp"]["hora"])

    def test_output_is_deterministic_lf_json(self):
        reordered = json.loads(EXAMS_FIXTURE.read_text(encoding="utf-8"))
        reordered["convocatorias"].reverse()
        first = self.normalize().content
        second = self.normalize(json.dumps(reordered).encode("utf-8")).content
        self.assertEqual(first, second)
        self.assertNotIn(b"\r", first)
        self.assertTrue(first.endswith(b"\n"))
        self.assertEqual(hashlib.sha256(first).hexdigest(), hashlib.sha256(second).hexdigest())

    def test_invalid_feeds_are_parse_failures(self):
        for payload in (b"not json", b'{"convocatorias": {}}', b'{"convocatorias": [{"id": "x"}]}'):
            self.assertIsInstance(self.normalize(payload), ParseFailure)
        feed = json.loads(EXAMS_FIXTURE.read_text(encoding="utf-8"))
        feed["convocatorias"][1]["examenes"][0]["time"] = "25:00"
        self.assertIsInstance(self.normalize(json.dumps(feed).encode("utf-8")), ParseFailure)
        feed = json.loads(EXAMS_FIXTURE.read_text(encoding="utf-8"))
        feed["convocatorias"][1]["id"] = "ord-9c"
        self.assertIsInstance(self.normalize(json.dumps(feed).encode("utf-8")), ParseFailure)
        only_unmapped = {
            "convocatorias": [{**feed["convocatorias"][0], "examenes": feed["convocatorias"][0]["examenes"][:1]}]
        }
        only_unmapped["convocatorias"][0]["id"] = "ord-2c"
        self.assertIsInstance(self.normalize(json.dumps(only_unmapped).encode("utf-8")), ParseFailure)


class EsiExamConfigAndSourceTest(unittest.TestCase):
    def test_esi_config_declares_exam_source_and_path(self):
        config = load_config(TODAY)
        self.assertEqual("https://esi.uclm.es/TV/hall/examenes.json", config.exams_source_url)
        self.assertEqual(EXAMS_PATH, config.spec.exams_path)

    def test_exam_config_requires_url_and_path_together(self):
        with tempfile.TemporaryDirectory() as tmp:
            data = json.loads((SCRIPT_DIR / "adapters" / "esi" / "config.json").read_text(encoding="utf-8"))
            del data["exams_path"]
            path = Path(tmp) / "config.json"
            path.write_text(json.dumps(data), encoding="utf-8")
            with self.assertRaises(ValueError):
                load_faculty_config(path, TODAY)

    def test_conflicting_exam_path_is_rejected(self):
        with tempfile.TemporaryDirectory() as tmp:
            for bad in ("1C.json", "../exams.json", "uclm/esi/exams.txt"):
                with self.assertRaises(ValueError, msg=bad):
                    validate_specs([replace(SPEC, exams_path=bad)], Path(tmp))

    def test_exam_acquire_validates_feed_and_defers_cache_commit(self):
        with tempfile.TemporaryDirectory() as tmp:
            cache = Path(tmp) / "esi_exams.json"
            meta = Path(tmp) / "esi_exams_meta.json"
            head = MagicMock()
            head.__enter__.return_value.headers = {"ETag": '"abc"', "Last-Modified": "Mon"}
            get = MagicMock()
            get.__enter__.return_value.read.return_value = EXAMS_FIXTURE.read_bytes()
            with patch.object(source.urllib.request, "urlopen", side_effect=[head, get]):
                result = source.acquire(
                    "https://example.test/examenes.json", cache, meta, force=False, validate=source.require_exam_feed
                )
            self.assertIsInstance(result, Candidate)
            self.assertFalse(cache.exists())
            result.commit_cache()
            self.assertEqual(EXAMS_FIXTURE.read_bytes(), cache.read_bytes())
            self.assertEqual('"abc"', json.loads(meta.read_text(encoding="utf-8"))["etag"])

            get.__enter__.return_value.read.return_value = b"[1]"
            with patch.object(source.urllib.request, "urlopen", side_effect=[head, get]):
                bad = source.acquire(
                    "https://example.test/examenes.json", cache, meta, force=True, validate=source.require_exam_feed
                )
            self.assertIsInstance(bad, SourceFailure)


class EsiExamPublicationTest(unittest.TestCase):
    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self._tmp.cleanup)
        self.root = Path(self._tmp.name)
        self.dist = self.root / "dist"
        self.cache = self.root / "esi_exams.json"

    def adapter(self, outcome, *, day: int = 1) -> StubEsiAdapter:
        return StubEsiAdapter(
            self.root,
            mappings_path=REAL_MAPPINGS,
            exams_url="https://example.test",
            exam_outcome=outcome,
            timetable_day=day,
        )

    def catalog_exams(self) -> dict:
        catalog = json.loads((self.dist / CATALOG).read_text(encoding="utf-8"))
        return catalog["universities"][0]["faculties"][0]["exams"]

    def test_publishes_exams_catalog_block_and_commits_cache_after_publication(self):
        result = _run(self.adapter(_exam_candidate(self.cache)), self.dist)
        self.assertEqual("ok", result.status)
        exams_bytes = (self.dist / EXAMS_PATH).read_bytes()
        self.assertEqual(
            {"path": EXAMS_PATH, "hash": hashlib.sha256(exams_bytes).hexdigest(), "updatedTime": TODAY.isoformat()},
            self.catalog_exams(),
        )
        self.assertIn(EXAMS_PATH, result.outcomes[0].written_files)
        self.assertEqual(("exams: skipped 1 subject(s) not in mappings: Diseño VLSI",), result.outcomes[0].warnings)
        self.assertIn("Diseño VLSI", format_batch_summary(result, mode="sync"))
        self.assertTrue(self.cache.is_file())
        legacy = json.loads((self.dist / LEGACY_INDEX).read_text(encoding="utf-8"))
        self.assertTrue(all("exams" not in item for item in legacy))
        self.assertEqual(["uclm/esi"], [str(key) for key in result.changed_schedule_faculties])

    def test_cache_is_not_committed_when_exam_normalization_fails(self):
        result = _run(self.adapter(_exam_candidate(self.cache, b'{"convocatorias": [{"id": "x"}]}')), self.dist)
        self.assertFalse(self.cache.exists())
        self.assertFalse((self.dist / EXAMS_PATH).exists())
        self.assertNotIn(
            "exams", json.loads((self.dist / CATALOG).read_text(encoding="utf-8"))["universities"][0]["faculties"][0]
        )
        self.assertEqual("published", result.outcomes[0].status)

    def test_transient_exam_failure_retains_previous_exams_and_still_publishes_timetable(self):
        _run(self.adapter(_exam_candidate(self.cache)), self.dist)
        before_bytes = (self.dist / EXAMS_PATH).read_bytes()
        before_entry = self.catalog_exams()
        cache_before = self.cache.read_bytes()
        later = date(2026, 12, 20)

        failures = (SourceFailure("HEAD timed out"), _exam_candidate(self.cache, b"not json"))
        for day, failure in enumerate(failures, start=2):
            with redirect_stdout(io.StringIO()):
                result = run_batch_pipeline(
                    entries=((SPEC, self.adapter(failure, day=day)),),
                    dist=self.dist,
                    today=later,
                    remote=True,
                    strict=True,
                )
            self.assertEqual("ok", result.status)
            self.assertEqual(before_bytes, (self.dist / EXAMS_PATH).read_bytes())
            self.assertEqual(before_entry, self.catalog_exams())
            self.assertEqual(cache_before, self.cache.read_bytes())
            self.assertIn("retained previously published exams", result.outcomes[0].warnings[0])
            self.assertEqual(("1C",), result.outcomes[0].changed_periods)
            self.assertNotIn(EXAMS_PATH, result.outcomes[0].written_files)

    def test_exam_hash_change_marks_faculty_changed_without_period_changes(self):
        _run(self.adapter(_exam_candidate(self.cache)), self.dist)
        feed = json.loads(EXAMS_FIXTURE.read_text(encoding="utf-8"))
        feed["convocatorias"][1]["examenes"][1]["date"] = "2026-12-18"
        later = date(2026, 12, 20)
        with redirect_stdout(io.StringIO()):
            result = run_batch_pipeline(
                entries=(
                    (
                        SPEC,
                        self.adapter(_exam_candidate(self.cache, json.dumps(feed).encode("utf-8"))),
                    ),
                ),
                dist=self.dist,
                today=later,
                remote=True,
                strict=True,
            )
        self.assertEqual((), result.outcomes[0].changed_periods)
        self.assertEqual(["uclm/esi"], [str(key) for key in result.changed_schedule_faculties])
        self.assertEqual(later.isoformat(), self.catalog_exams()["updatedTime"])
        report = result.to_report_dict(mode="sync")
        self.assertEqual(["uclm/esi"], report["changed_schedule_faculties"])

        with redirect_stdout(io.StringIO()):
            unchanged = run_batch_pipeline(
                entries=(
                    (
                        SPEC,
                        self.adapter(_exam_candidate(self.cache, json.dumps(feed).encode("utf-8"))),
                    ),
                ),
                dist=self.dist,
                today=date(2026, 12, 25),
                remote=True,
                strict=True,
            )
        self.assertEqual((), unchanged.changed_schedule_faculties)
        self.assertEqual(later.isoformat(), self.catalog_exams()["updatedTime"])

    def test_fcm_payload_includes_hash_exams_only_when_catalog_has_exams(self):
        _run(self.adapter(_exam_candidate(self.cache)), self.dist)
        catalog = json.loads((self.dist / CATALOG).read_text(encoding="utf-8"))
        data = build_fcm_messages(catalog, updated_at="t")[0]["message"]["data"]
        self.assertEqual(self.catalog_exams()["hash"], data["hash_exams"])
        self.assertIn("hash_1C", data)
        del catalog["universities"][0]["faculties"][0]["exams"]
        data = build_fcm_messages(catalog, updated_at="t")[0]["message"]["data"]
        self.assertNotIn("hash_exams", data)

    def test_cli_all_strict_runs_offline_from_cached_inputs_into_temp_dist(self):
        with redirect_stdout(io.StringIO()), redirect_stderr(io.StringIO()):
            code = process_schedules.main(["--all", "--strict", "--dist-dir", str(self.dist)])
        self.assertEqual(0, code)
        repo_exams = SCRIPT_DIR.parent / "dist" / EXAMS_PATH
        self.assertEqual(repo_exams.read_bytes(), (self.dist / EXAMS_PATH).read_bytes())
        self.assertEqual(hashlib.sha256(repo_exams.read_bytes()).hexdigest(), self.catalog_exams()["hash"])

    def test_malformed_convocatoria_examenes_fails_validation_and_retains_previous_feed(self):
        _run(self.adapter(_exam_candidate(self.cache)), self.dist)
        before_bytes = (self.dist / EXAMS_PATH).read_bytes()
        before_entry = self.catalog_exams()
        malformed = json.loads(EXAMS_FIXTURE.read_text(encoding="utf-8"))
        malformed["convocatorias"][0]["examenes"] = {}
        payload = json.dumps(malformed).encode("utf-8")

        parsed = normalize_exams(payload, SPEC, REAL_MAPPINGS)
        self.assertIsInstance(parsed, ParseFailure)

        with redirect_stdout(io.StringIO()):
            result = run_batch_pipeline(
                entries=((SPEC, self.adapter(_exam_candidate(self.cache, payload), day=2)),),
                dist=self.dist,
                today=date(2026, 12, 20),
                remote=True,
                strict=True,
            )
        self.assertEqual("ok", result.status)
        self.assertEqual(before_bytes, (self.dist / EXAMS_PATH).read_bytes())
        self.assertEqual(before_entry, self.catalog_exams())
        self.assertIn("retained previously published exams", result.outcomes[0].warnings[0])

    def test_unchanged_payload_with_new_etag_defers_metadata_write_until_commit(self):
        payload = EXAMS_FIXTURE.read_bytes()
        digest = hashlib.sha256(payload).hexdigest()
        meta_path = self.cache.parent / "esi_exams_meta.json"
        self.cache.write_bytes(payload)
        meta_path.write_text(
            json.dumps({"url": "https://example/exams.json", "last_modified": "", "etag": "v1", "sha256": digest}),
            encoding="utf-8",
        )

        class _Resp:
            def __init__(self, body: bytes, etag: str):
                self._body = body
                self.headers = {"ETag": etag, "Last-Modified": ""}

            def read(self) -> bytes:
                return self._body

            def __enter__(self):
                return self

            def __exit__(self, *_args):
                return False

        def fake_fetch(_url: str, method: str, timeout: int = 10):
            return _Resp(b"" if method == "HEAD" else payload, etag="v2")

        with patch.object(source, "fetch", side_effect=fake_fetch):
            result = source.acquire(
                "https://example/exams.json",
                self.cache,
                meta_path,
                force=False,
                validate=source.require_exam_feed,
                label="test-exams",
            )
        self.assertIsInstance(result, Unchanged)
        self.assertEqual("v1", json.loads(meta_path.read_text(encoding="utf-8"))["etag"])
        self.assertIsNotNone(result.commit_cache)
        result.commit_cache()
        self.assertEqual("v2", json.loads(meta_path.read_text(encoding="utf-8"))["etag"])


if __name__ == "__main__":
    unittest.main()

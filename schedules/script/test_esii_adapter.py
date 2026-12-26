"""Offline unit and integration tests for the ESII Albacete schedule and exam adapter."""

import io
import json
import tempfile
import unittest
import urllib.error
from contextlib import redirect_stdout
from dataclasses import dataclass
from datetime import date, time
from pathlib import Path
from unittest.mock import MagicMock, patch

from schedules.script.adapters import esi
from schedules.script.adapters.esii import ESII_KEY, EsiiAdapter, load_config, source
from schedules.script.adapters.esii import specification as esii_specification
from schedules.script.adapters.esii.exams import canonical_exams_html, normalize_exams
from schedules.script.adapters.esii.normalize import (
    canonical_schedule_html,
    load_subject_mappings,
    parse_header,
)
from schedules.script.contract import Candidate, ParseFailure, SourceFailure, Unchanged
from schedules.script.notify_fcm import build_fcm_messages
from schedules.script.pipeline import run_batch_pipeline, validate_specs
from schedules.script.publication import CATALOG, LEGACY_INDEX
from schedules.script.registry import registered_faculties

SCRIPT_DIR = Path(__file__).resolve().parent
ESII_FIXTURES = SCRIPT_DIR / "fixtures" / "esii"
ESI_FIXTURES = SCRIPT_DIR / "fixtures" / "esi"
REAL_MAPPINGS = SCRIPT_DIR / "adapters" / "esii" / "mappings.json"
TODAY = date(2026, 12, 10)
SPEC = esii_specification(TODAY)


class _FakeHttpResponse:
    def __init__(self, body: bytes) -> None:
        self._body = body

    def read(self) -> bytes:
        return self._body

    def __enter__(self):
        return self

    def __exit__(self, *_exc):
        return False


@dataclass(frozen=True)
class _StubEsiiAdapter(EsiiAdapter):
    schedule_outcome: object = None
    exam_outcome: object = None

    def acquire(self, *, force: bool):
        return self.schedule_outcome

    def acquire_exams(self, *, force: bool):
        return self.exam_outcome


class EsiiConfigAndMappingsTest(unittest.TestCase):
    def test_config_and_registry_isolation_with_esi(self):
        cfg = load_config(TODAY)
        self.assertEqual(cfg.spec.key, ESII_KEY)
        self.assertEqual(cfg.spec.university_name, "Universidad de Castilla-La Mancha")
        self.assertEqual(cfg.spec.faculty_name, "Escuela Superior de Ingeniería Informática (Albacete)")
        self.assertEqual(cfg.spec.fcm_topic_prefix, "uclm_esii")
        self.assertIsNone(cfg.spec.subgroups_label)
        self.assertFalse(cfg.spec.legacy_index)
        self.assertEqual(cfg.source_url, "https://esiiab.uclm.es/horarios/")
        self.assertEqual(cfg.exams_source_url, "https://esiiab.uclm.es/examenes/")
        self.assertEqual(cfg.spec.exams_path, "uclm/esii/exams.json")
        self.assertEqual(
            [(p.id, p.index, p.path) for p in cfg.spec.periods],
            [("1C", 1, "uclm/esii/1C.json"), ("2C", 2, "uclm/esii/2C.json")],
        )

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            reg = registered_faculties(root, TODAY)
            self.assertIn(esi.ESI_KEY, reg)
            self.assertIn(ESII_KEY, reg)
            validate_specs([spec for spec, _ in reg.values()], root / "dist")

    def test_mappings_are_globally_unique_case_insensitively(self):
        subjects = load_subject_mappings(REAL_MAPPINGS)
        self.assertGreaterEqual(len(subjects), 68)
        codes = [code.casefold() for code in subjects.values()]
        self.assertEqual(len(codes), len(set(codes)))


class EsiiScheduleNormalizationTest(unittest.TestCase):
    def setUp(self):
        self.adapter = EsiiAdapter(Path("unused"), mappings_path=REAL_MAPPINGS)

    def test_header_normalization(self):
        cases = {
            "1º GRUPO A (10) - 1 Semestre 2026-2027 Primer Cuatrimestre": ("1C", "1º A"),
            "1º GRUPO I (13) - 1 Semestre (BILINGÜE) 2026-2027 Primer Cuatrimestre": ("1C", "1º I (Bilingüe)"),
            "2º GRUPO I (12) - 2 Semestre (BILINGÜE) 2026-2027 Segundo Cuatrimestre": ("2C", "2º I (Bilingüe)"),
            "3º Aspectos Prof. Inf. - 2 Semestre 2026-2027 Segundo Cuatrimestre": ("2C", "3º"),
            "3º GRUPO COMPUTAC - 2 Semestre 2026-2027 Segundo Cuatrimestre": ("2C", "3º Computación"),
            "4º GRUPO COMPUTAC. - 1 Semestre 2026-2027 Primer Cuatrimestre": ("1C", "4º Computación"),
            "3º GRUPO ING. COMPUT - 2 Semestre 2026-2027 Segundo Cuatrimestre": ("2C", "3º Ing. Computadores"),
            "4º GRUPO ING. SOFTWARE - 1 Semestre 2026-2027 Primer Cuatrimestre": ("1C", "4º Ing. Software"),
            "3º GRUPO TEC. INFORM. - 2 Semestre 2026-2027 Segundo Cuatrimestre": ("2C", "3º Tec. Información"),
            "4º GRUPO TEC. INFOR. - 1 Semestre 2026-2027 Primer Cuatrimestre": ("1C", "4º Tec. Información"),
            "4º GRUPO O3 - 2 Semestre 2026-2027 Segundo Cuatrimestre": ("2C", "4º O3"),
        }
        for raw, expected in cases.items():
            self.assertEqual(parse_header(raw), expected, raw)

        with self.assertRaises(ValueError):
            parse_header("Sin cuatrimestre ni curso")

    def test_fixture_normalization_plain_theory_and_no_esi_rounding(self):
        raw = (ESII_FIXTURES / "horarios.html").read_bytes()
        schedule = self.adapter.normalize(raw, strict=True)
        self.assertNotIsInstance(schedule, ParseFailure)
        self.assertEqual(set(schedule.sessions_by_period), {"1C", "2C"})

        sessions_1c = schedule.sessions_by_period["1C"]
        sessions_2c = schedule.sessions_by_period["2C"]

        # Every slot is treated as a regular THEORY class (es_laboratorio=False, subgroup="").
        for slot in sessions_1c + sessions_2c:
            self.assertFalse(slot.is_lab)
            self.assertEqual(slot.subgroup, "")
            self.assertEqual(slot.kind, "Teoría")

        # Verify lab rooms keep their exact room names without lab flag.
        tc_slots = [s for s in sessions_1c if s.subject_code == "TC" and s.group == "1º A"]
        self.assertEqual({s.room for s in tc_slots}, {"AULA 1.11", "Elect.Digit.1"})

        # Verify bilingual header preserved after "- 1 Semestre".
        bilingual = [s for s in sessions_1c if s.group == "1º I (Bilingüe)"]
        self.assertEqual(len(bilingual), 1)
        self.assertEqual(bilingual[0].subject_code, "FP1")

        # Verify ESI's :50 rounding is NOT applied to ESII.
        tsw = [s for s in sessions_1c if s.subject_code == "TSW"]
        self.assertEqual(len(tsw), 1)
        self.assertEqual(tsw[0].group, "4º Tec. Información")
        self.assertEqual((tsw[0].start, tsw[0].end), (time(16, 0), time(17, 50)))

        # Verify Aspectos Prof. Inf. maps to year-level common bucket ("3º").
        api_slots = [s for s in sessions_2c if s.subject_code == "API"]
        self.assertEqual(len(api_slots), 2)
        self.assertTrue(all(s.group == "3º" for s in api_slots))

        # Canonical extraction strips WordPress chrome and round-trips identically.
        canonical = canonical_schedule_html(raw)
        self.assertNotIn(b"wp-dynamic-chrome", canonical)
        self.assertEqual(self.adapter.normalize(canonical, strict=True), schedule)

    def test_colspan_rowspan_and_multi_subject_cell(self):
        html_doc = b"""
        <div class="cabeceraRoja">1\xc2\xba GRUPO A (10) - 1 Semestre Primer Cuatrimestre</div>
        <table class="tableHorario">
          <tr><td></td><td>Lunes</td><td>Martes</td><td>Mi\xc3\xa9rcoles</td></tr>
          <tr>
            <td>8:15<br/>9:45</td>
            <td rowspan="2"><a href="/asignatura/tecnologia-de-computadores">Tecnolog\xc3\xada de Computadores</a><br/>AULA 1.1</td>
            <td colspan="2"><a href="/asignatura/fundamentos-de-programacion-i">Fundamentos de Programaci\xc3\xb3n I</a><br/>SOFTW. 7</td>
          </tr>
          <tr>
            <td>9:45<br/>11:15</td>
            <td>
              <a href="/asignatura/logica">L\xc3\xb3gica</a><br/>AULA 1.2<br/>
              <a href="/asignatura/estadistica">Estad\xc3\xadstica</a><br/>AULA 1.3
            </td>
            <td></td>
          </tr>
        </table>
        """
        schedule = self.adapter.normalize(html_doc, strict=True)
        self.assertNotIsInstance(schedule, ParseFailure)
        slots = schedule.sessions_by_period["1C"]
        # Rowspan yields 2 Monday TC slots; colspan yields Tue+Wed FP1 slots; multi-entry yields LOG+EST on Tue.
        self.assertEqual(len([s for s in slots if s.subject_code == "TC" and s.day == 1]), 2)
        self.assertEqual({s.day for s in slots if s.subject_code == "FP1"}, {2, 3})
        self.assertEqual({s.subject_code for s in slots if s.day == 2 and s.start == time(9, 45)}, {"LOG", "EST"})

    def test_strict_rejects_unmapped_subject_and_structural_errors_fail(self):
        unmapped = b"""
        <div class="cabeceraRoja">1\xc2\xba GRUPO A (10) - 1 Semestre Primer Cuatrimestre</div>
        <table class="tableHorario">
          <tr><td></td><td>Lunes</td></tr>
          <tr><td>8:15<br/>9:45</td><td><a href="/asignatura/asignatura-nueva-desconocida">Asignatura Nueva</a><br/>AULA 1.1</td></tr>
        </table>
        """
        strict_res = self.adapter.normalize(unmapped, strict=True)
        self.assertIsInstance(strict_res, ParseFailure)
        self.assertIn("asignatura-nueva-desconocida", strict_res.diagnostic)

        non_strict = self.adapter.normalize(unmapped, strict=False)
        self.assertNotIsInstance(non_strict, ParseFailure)
        self.assertEqual(non_strict.sessions_by_period["1C"][0].subject_code, "AN")

        for broken in (
            b"<html><body>Empty</body></html>",
            b"<table class='tableHorario'><tr><td></td><td>Lunes</td></tr></table>",
        ):
            self.assertIsInstance(self.adapter.normalize(broken, strict=True), ParseFailure)


class EsiiExamsNormalizationTest(unittest.TestCase):
    def test_fixture_exams_wire_format_and_skipped_unmapped_subject(self):
        raw = (ESII_FIXTURES / "examenes.html").read_bytes()
        result = normalize_exams(raw, SPEC, REAL_MAPPINGS)
        self.assertNotIsInstance(result, ParseFailure)
        self.assertEqual(result.skipped_subjects, ("Sistemas Ciber-Físicos",))

        exams = json.loads(result.content)
        self.assertEqual(
            [e["id"] for e in exams],
            ["ord-1c:FP1", "ord-1c:TC", "ord-2c:API", "extra-1c:FP1", "extra-2c:API"],
        )
        fp1_ord = exams[0]
        self.assertEqual(fp1_ord["periodo"], "1C")
        self.assertEqual(fp1_ord["convocatoria_id"], "ord-1c")
        self.assertEqual(fp1_ord["convocatoria"], "Ordinaria")
        self.assertEqual(fp1_ord["codigo"], "FP1")
        self.assertEqual(fp1_ord["codigos"], ["FP1"])
        self.assertEqual(fp1_ord["fecha"], "2027-01-14")
        self.assertEqual(fp1_ord["hora"], "09:30")
        self.assertEqual(fp1_ord["aulas"], ["1.1", "1.3", "1.5"])

        # Canonical extraction strips WordPress chrome and round-trips identically.
        canonical = canonical_exams_html(raw)
        self.assertNotIn(b"wp-dynamic-chrome", canonical)
        self.assertEqual(normalize_exams(canonical, SPEC, REAL_MAPPINGS), result)

    def test_extraordinaria_only_subject_resolves_via_schedule_period_fallback(self):
        html_doc = b"""
        <h3>Convocatoria Extraordinaria</h3>
        <div data-elementor-type="loop-item" class="e-loop-item">
          <a href="https://esiiab.uclm.es/asignatura/robotica-autonoma/">
            <h3><span>Rob\xc3\xb3tica Aut\xc3\xb3noma</span></h3>
            <ul>
              <li>D\xc3\xada: 25-06-2027</li>
              <li>Hora: 09:30</li>
              <li>Aulas: 1.5</li>
            </ul>
          </a>
        </div>
        """
        without_schedule = normalize_exams(html_doc, SPEC, REAL_MAPPINGS)
        self.assertIsInstance(without_schedule, ParseFailure)

        schedule = EsiiAdapter(Path("unused")).normalize((ESII_FIXTURES / "horarios.html").read_bytes(), strict=True)
        with_schedule = normalize_exams(html_doc, SPEC, REAL_MAPPINGS, schedule=schedule)
        self.assertNotIsInstance(with_schedule, ParseFailure)
        (exam,) = json.loads(with_schedule.content)
        self.assertEqual(exam["id"], "extra-2c:RA")
        self.assertEqual(exam["periodo"], "2C")


class EsiiSourceAcquisitionTest(unittest.TestCase):
    def test_partial_downloads_do_not_become_valid_smaller_caches(self):
        for page, canonical, marker in (
            ("horarios", canonical_schedule_html, b'<table class="tableHorario">'),
            ("examenes", canonical_exams_html, b'<div data-elementor-type="loop-item"'),
        ):
            raw = (ESII_FIXTURES / f"{page}.html").read_bytes()
            last = raw.rindex(marker)
            for partial in (raw[:last], raw[: raw.index(b">", last) + 1] + b"</body></html>"):
                with self.subTest(page=page, size=len(partial)), self.assertRaises(ValueError):
                    canonical(partial)

    def test_changed_markup_cannot_silently_drop_a_class_or_exam(self):
        for page, canonical in (("horarios", canonical_schedule_html), ("examenes", canonical_exams_html)):
            raw = (ESII_FIXTURES / f"{page}.html").read_bytes()
            with self.subTest(page=page), self.assertRaises(ValueError):
                canonical(raw.replace(b"/asignatura/", b"/course/", 1))

    def test_incomplete_grids_and_missing_headings_are_rejected(self):
        timetable = (ESII_FIXTURES / "horarios.html").read_bytes()
        for marker in (b"<td>8:15<br/>9:45</td>", b"8:15<br/>9:45", b'class="tableHorario"'):
            with self.subTest(marker=marker), self.assertRaises(ValueError):
                canonical_schedule_html(timetable.replace(marker, b"", 1))
        exams = (ESII_FIXTURES / "examenes.html").read_bytes()
        with self.assertRaisesRegex(ValueError, "sitting heading"):
            canonical_exams_html(exams.replace(b"Convocatoria Ordinaria", b"", 1))

    def test_wordpress_chrome_changes_return_unchanged_without_rewriting_cache(self):
        raw_v1 = (ESII_FIXTURES / "horarios.html").read_bytes()
        raw_v2 = raw_v1.replace(b'data-nonce="abc123"', b'data-nonce="xyz999"')

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            cache = root / "horarios.html"
            meta = root / "horarios_meta.json"

            with patch.object(source, "fetch", return_value=_FakeHttpResponse(raw_v1)):
                first = source.acquire(
                    "https://esiiab.uclm.es/horarios/",
                    cache,
                    meta,
                    force=False,
                    extract_canonical=canonical_schedule_html,
                )
            self.assertIsInstance(first, Candidate)
            self.assertFalse(cache.exists())  # deferred until commit_cache
            first.commit_cache()
            self.assertTrue(cache.is_file())
            self.assertTrue(meta.is_file())

            with patch.object(source, "fetch", return_value=_FakeHttpResponse(raw_v2)):
                second = source.acquire(
                    "https://esiiab.uclm.es/horarios/",
                    cache,
                    meta,
                    force=False,
                    extract_canonical=canonical_schedule_html,
                )
            self.assertIsInstance(second, Unchanged)

    def test_http_retries_transient_errors_and_stops_immediately_on_404(self):
        http_404 = urllib.error.HTTPError("https://esiiab.uclm.es/horarios/", 404, "Not Found", {}, None)
        with patch("urllib.request.urlopen", side_effect=http_404) as mock_open, patch("time.sleep") as mock_sleep:
            with self.assertRaises(urllib.error.HTTPError):
                source.fetch("https://esiiab.uclm.es/horarios/", retries=3)
            self.assertEqual(mock_open.call_count, 1)
            mock_sleep.assert_not_called()

        ok_resp = MagicMock()
        with (
            patch("urllib.request.urlopen", side_effect=[OSError("timeout"), ok_resp]) as mock_open,
            patch("time.sleep") as mock_sleep,
        ):
            result = source.fetch("https://esiiab.uclm.es/horarios/", retries=3)
            self.assertIs(result, ok_resp)
            self.assertEqual(mock_open.call_count, 2)
            mock_sleep.assert_called_once_with(1)


class EsiiBatchPublicationAndIsolationTest(unittest.TestCase):
    def test_exams_use_the_timetable_being_published_even_on_first_sync(self):
        timetable = (ESII_FIXTURES / "horarios.html").read_bytes()
        exams = (ESII_FIXTURES / "examenes.html").read_bytes()
        # Only the second sitting is available. Its term must come from the timetable.
        second_sitting = exams.rindex(b"<h3 ", 0, exams.index(b"Convocatoria Extraordinaria"))
        exams = exams[second_sitting:]
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            adapter = _StubEsiiAdapter(
                input_dir=root,
                exams_url="https://example.invalid/exams",
                schedule_outcome=Candidate(timetable),
                exam_outcome=Candidate(exams),
            )
            for stale in (False, True):
                if stale:
                    old = timetable.replace(b"1 Semestre", b"2 Semestre")
                    adapter.cached_input.write_bytes(old.replace(b"Primer Cuatrimestre", b"Segundo Cuatrimestre"))
                dist = root / str(stale)
                with self.subTest(stale=stale), redirect_stdout(io.StringIO()):
                    result = run_batch_pipeline(
                        entries=((SPEC, adapter),), dist=dist, today=TODAY, remote=True, strict=True
                    )
                    self.assertIn(SPEC.exams_path, result.written_files, result.outcomes)
                    published = json.loads((dist / SPEC.exams_path).read_bytes())
                    self.assertEqual({e["id"] for e in published}, {"extra-1c:FP1", "extra-2c:API"})

    def test_esi_and_esii_publish_together_with_catalog_v2_fcm_and_legacy_isolation(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            dist = root / "dist"
            esii_input = root / "input" / "esii"
            esi_spec = esi.specification(TODAY)
            esi_adapter = esi.EsiAdapter(
                root / "input",
                mappings_path=ESI_FIXTURES / "mappings.json",
                url="https://example.invalid/esi.json",
            )
            hor_bytes = (ESII_FIXTURES / "horarios.html").read_bytes()
            ex_bytes = (ESII_FIXTURES / "examenes.html").read_bytes()

            def commit_hor() -> None:
                esii_input.mkdir(parents=True, exist_ok=True)
                (esii_input / "horarios.html").write_bytes(canonical_schedule_html(hor_bytes))

            def commit_ex() -> None:
                esii_input.mkdir(parents=True, exist_ok=True)
                (esii_input / "examenes.html").write_bytes(canonical_exams_html(ex_bytes))

            esii_adapter = _StubEsiiAdapter(
                input_dir=esii_input,
                mappings_path=REAL_MAPPINGS,
                exams_url="https://esiiab.uclm.es/examenes/",
                schedule_outcome=Candidate(hor_bytes, commit_cache=commit_hor),
                exam_outcome=Candidate(ex_bytes, commit_cache=commit_ex),
            )

            with redirect_stdout(io.StringIO()):
                batch = run_batch_pipeline(
                    entries=((esi_spec, esi_adapter), (SPEC, esii_adapter)),
                    dist=dist,
                    today=TODAY,
                    fixture_by_faculty={esi_spec.key: ESI_FIXTURES / "source.json"},
                    remote_by_faculty={esi_spec.key: False, SPEC.key: True},
                    strict=True,
                )

            self.assertEqual(batch.status, "ok", batch.outcomes)
            self.assertIn(ESII_KEY, batch.changed_schedule_faculties)
            self.assertTrue((dist / "uclm/esii/1C.json").is_file())
            self.assertTrue((dist / "uclm/esii/2C.json").is_file())
            self.assertTrue((dist / "uclm/esii/exams.json").is_file())

            # Legacy index remains strictly ESI-only.
            legacy = json.loads((dist / LEGACY_INDEX).read_text(encoding="utf-8"))
            self.assertTrue(all(item["path"] in {"1C.json", "2C.json"} for item in legacy))

            # Catalog v2 contains both UCLM faculties cleanly with ESII exams block.
            catalog = json.loads((dist / CATALOG).read_text(encoding="utf-8"))
            (uni,) = catalog["universities"]
            facs = {f["id"]: f for f in uni["faculties"]}
            self.assertEqual(set(facs), {"esi", "esii"})
            self.assertEqual(facs["esii"]["exams"]["path"], "uclm/esii/exams.json")
            self.assertNotIn("subgroups_label", facs["esii"])

            # FCM builds selective payload for ESII including hash_1C, hash_2C, and hash_exams.
            messages = build_fcm_messages(catalog, faculties={str(ESII_KEY)})
            self.assertEqual(len(messages), 1)
            payload = messages[0]["message"]
            self.assertEqual(payload["topic"], "sched_uclm_esii")
            self.assertIn("hash_1C", payload["data"])
            self.assertIn("hash_2C", payload["data"])
            self.assertIn("hash_exams", payload["data"])

            # Subsequent structural failure on ESII schedules preserves previously published ESII files.
            prev_1c = (dist / "uclm/esii/1C.json").read_bytes()
            prev_exams = (dist / "uclm/esii/exams.json").read_bytes()
            failing_adapter = _StubEsiiAdapter(
                input_dir=esii_input,
                mappings_path=REAL_MAPPINGS,
                exams_url="https://esiiab.uclm.es/examenes/",
                schedule_outcome=Candidate(b"<html>broken</html>"),
                exam_outcome=SourceFailure("unreachable"),
            )
            with redirect_stdout(io.StringIO()):
                failed = run_batch_pipeline(
                    entries=((SPEC, failing_adapter),),
                    dist=dist,
                    today=TODAY,
                    remote=True,
                    strict=True,
                )
            self.assertEqual(failed.status, "failed")
            self.assertEqual((dist / "uclm/esii/1C.json").read_bytes(), prev_1c)
            self.assertEqual((dist / "uclm/esii/exams.json").read_bytes(), prev_exams)

            # Transient exam failure does not block timetable updates and retains published exams.
            exam_fail_adapter = _StubEsiiAdapter(
                input_dir=esii_input,
                mappings_path=REAL_MAPPINGS,
                exams_url="https://esiiab.uclm.es/examenes/",
                schedule_outcome=Candidate(hor_bytes),
                exam_outcome=SourceFailure("503 Service Unavailable"),
            )
            with redirect_stdout(io.StringIO()):
                partial_ok = run_batch_pipeline(
                    entries=((SPEC, exam_fail_adapter),),
                    dist=dist,
                    today=TODAY,
                    remote=True,
                    strict=True,
                )
            self.assertEqual(partial_ok.status, "ok")
            self.assertEqual((dist / "uclm/esii/exams.json").read_bytes(), prev_exams)
            self.assertTrue(any("retained previously published exams" in w for w in partial_ok.outcomes[0].warnings))


if __name__ == "__main__":
    unittest.main()

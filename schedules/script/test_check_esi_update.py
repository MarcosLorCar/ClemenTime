"""Offline characterization of ESI conditional GET, 304 Not Modified, and cache behavior."""

import hashlib
import json
import tempfile
import unittest
import urllib.error
from datetime import date
from pathlib import Path
from unittest.mock import MagicMock, patch

from schedules.script.adapters.esi import EsiAdapter, specification
from schedules.script.adapters.esi import source as esi_source
from schedules.script.contract import Candidate, SourceFailure, Unchanged
from schedules.script.pipeline import run_batch_pipeline

URL = "https://example.invalid/schedules.json"
FIXTURE = Path(__file__).resolve().parent / "fixtures" / "esi"


class TestEsiAcquisition(unittest.TestCase):
    def setUp(self):
        self.temp = Path(self.enterContext(tempfile.TemporaryDirectory()))
        self.cache = self.temp / "schedules.json"
        self.meta = self.temp / "esi_meta.json"
        self.body = b'[{"asignatura": "Test Subject", "codigo": "TEST"}]'
        self.headers = {"ETag": '"etag-initial"', "Last-Modified": "Mon, 19 Oct 2026 07:06:11 GMT"}
        self.initial_meta = {
            "url": URL,
            "etag": self.headers["ETag"],
            "last_modified": self.headers["Last-Modified"],
            "sha256": hashlib.sha256(self.body).hexdigest(),
        }
        self.cache.write_bytes(self.body)
        self.meta.write_text(json.dumps(self.initial_meta), encoding="utf-8")
        self.enterContext(patch.object(esi_source.time, "sleep"))
        self.urlopen = self.enterContext(patch.object(esi_source.urllib.request, "urlopen"))

    def get_response(self, headers, body):
        response = MagicMock()
        response.__enter__.return_value.headers = headers
        response.__enter__.return_value.read.return_value = body
        return [response]

    def not_modified(self):
        return urllib.error.HTTPError(URL, 304, "Not Modified", {}, None)

    def acquire(self, *, force=False):
        return esi_source.acquire(URL, self.cache, self.meta, force=force)

    def assert_methods(self, *expected):
        self.assertEqual([call.args[0].get_method() for call in self.urlopen.call_args_list], list(expected))

    def request_headers(self, index=0):
        return dict(self.urlopen.call_args_list[index].args[0].header_items())

    def assert_cached(self, body, metadata):
        self.assertEqual(self.cache.read_bytes(), body)
        self.assertEqual(json.loads(self.meta.read_text(encoding="utf-8")), metadata)

    def test_unchanged_304_skips_body_download_and_leaves_files_intact(self):
        self.urlopen.side_effect = [self.not_modified()]
        before = self.meta.read_bytes()
        self.assertEqual(self.acquire(), Unchanged())
        self.assert_methods("GET")
        sent = self.request_headers()
        self.assertEqual(sent.get("If-none-match"), self.headers["ETag"])
        self.assertEqual(sent.get("If-modified-since"), self.headers["Last-Modified"])
        self.assertEqual(self.meta.read_bytes(), before)
        self.assertEqual(self.cache.read_bytes(), self.body)

    def test_missing_etag_and_last_modified_validators_always_downloads(self):
        empty_meta = {**self.initial_meta, "etag": "", "last_modified": ""}
        self.meta.write_text(json.dumps(empty_meta), encoding="utf-8")
        updated_body = b'[{"asignatura": "Updated Subject", "codigo": "UPD"}]'
        self.urlopen.side_effect = self.get_response({}, updated_body)
        result = self.acquire()
        self.assertEqual(result, Candidate(updated_body))
        self.assert_methods("GET")
        sent = self.request_headers()
        self.assertNotIn("If-none-match", sent)
        self.assertNotIn("If-modified-since", sent)
        self.assert_cached(self.body, empty_meta)
        self.assertIsInstance(result, Candidate)
        self.assertIsNotNone(result.commit_cache)
        result.commit_cache()
        self.assert_cached(updated_body, {**empty_meta, "sha256": hashlib.sha256(updated_body).hexdigest()})

    def test_changed_header_with_same_body_refreshes_metadata_without_new_candidate(self):
        changed = "Wed, 28 Oct 2026 12:00:00 GMT"
        self.urlopen.side_effect = self.get_response({**self.headers, "Last-Modified": changed}, self.body)
        result = self.acquire()
        self.assertEqual(result, Unchanged())
        self.assert_methods("GET")
        sent = self.request_headers()
        self.assertEqual(sent.get("If-none-match"), self.headers["ETag"])
        self.assertEqual(sent.get("If-modified-since"), self.headers["Last-Modified"])
        self.assert_cached(self.body, self.initial_meta)
        self.assertIsNotNone(result.commit_cache)
        result.commit_cache()
        self.assert_cached(self.body, {**self.initial_meta, "last_modified": changed})

    def test_200_ok_ignoring_conditional_headers_with_identical_body_returns_unchanged(self):
        self.urlopen.side_effect = self.get_response(self.headers, self.body)
        result = self.acquire()
        self.assertEqual(result, Unchanged())
        self.assert_methods("GET")
        sent = self.request_headers()
        self.assertEqual(sent.get("If-none-match"), self.headers["ETag"])
        self.assertEqual(sent.get("If-modified-since"), self.headers["Last-Modified"])
        self.assertIsNotNone(result.commit_cache)
        result.commit_cache()
        self.assert_cached(self.body, self.initial_meta)

    def test_force_produces_candidate_and_omits_conditional_headers(self):
        self.urlopen.side_effect = self.get_response(self.headers, self.body)
        self.assertEqual(self.acquire(force=True), Candidate(self.body))
        self.assert_methods("GET")
        sent = self.request_headers()
        self.assertNotIn("If-none-match", sent)
        self.assertNotIn("If-modified-since", sent)

    def test_missing_input_triggers_unconditional_download_even_with_saved_validators(self):
        self.cache.unlink()
        self.urlopen.side_effect = self.get_response(self.headers, self.body)
        result = self.acquire()
        self.assertEqual(result, Candidate(self.body))
        self.assert_methods("GET")
        sent = self.request_headers()
        self.assertNotIn("If-none-match", sent)
        self.assertNotIn("If-modified-since", sent)
        self.assertFalse(self.cache.exists())
        self.assertIsInstance(result, Candidate)
        self.assertIsNotNone(result.commit_cache)
        result.commit_cache()
        self.assert_cached(self.body, self.initial_meta)

    def test_saved_url_mismatch_omits_conditional_headers(self):
        other_url_meta = {**self.initial_meta, "url": "https://example.invalid/old-schedules.json"}
        self.meta.write_text(json.dumps(other_url_meta), encoding="utf-8")
        updated_body = b'[{"asignatura": "Moved Subject", "codigo": "MOV"}]'
        self.urlopen.side_effect = self.get_response(self.headers, updated_body)
        result = self.acquire()
        self.assertEqual(result, Candidate(updated_body))
        self.assert_methods("GET")
        sent = self.request_headers()
        self.assertNotIn("If-none-match", sent)
        self.assertNotIn("If-modified-since", sent)

    def test_spurious_304_on_unconditional_get_returns_source_failure(self):
        # 1) URL mismatch -> unconditional GET -> 304 must fail rather than return Unchanged.
        other_url_meta = {**self.initial_meta, "url": "https://example.invalid/old-schedules.json"}
        self.meta.write_text(json.dumps(other_url_meta), encoding="utf-8")
        self.urlopen.side_effect = [self.not_modified()]
        url_result = self.acquire()
        self.assertIsInstance(url_result, SourceFailure)
        self.assertIn("304", url_result.diagnostic)
        self.assert_methods("GET")

        # 2) Empty validators -> unconditional GET -> 304 must also fail.
        self.urlopen.reset_mock()
        empty_meta = {**self.initial_meta, "etag": "", "last_modified": ""}
        self.meta.write_text(json.dumps(empty_meta), encoding="utf-8")
        self.urlopen.side_effect = [self.not_modified()]
        empty_result = self.acquire()
        self.assertIsInstance(empty_result, SourceFailure)
        self.assertIn("304", empty_result.diagnostic)
        self.assert_methods("GET")

    def test_get_http_403_retries_then_returns_source_failure(self):
        self.urlopen.side_effect = urllib.error.HTTPError(URL, 403, "Forbidden", {}, None)
        result = self.acquire()
        self.assertIsInstance(result, SourceFailure)
        self.assertIn("403", result.diagnostic)
        self.assert_methods("GET", "GET", "GET")
        self.assert_cached(self.body, self.initial_meta)

    def test_get_timeout_retries_then_returns_source_failure(self):
        self.urlopen.side_effect = urllib.error.URLError("Connection timed out")
        result = self.acquire()
        self.assertIsInstance(result, SourceFailure)
        self.assertIn("Connection timed out", result.diagnostic)
        self.assert_methods("GET", "GET", "GET")
        self.assert_cached(self.body, self.initial_meta)

    def test_download_failure_preserves_cache(self):
        self.urlopen.side_effect = [urllib.error.HTTPError(URL, 503, "Service Unavailable", {}, None)] * 3
        self.assertIsInstance(self.acquire(), SourceFailure)
        self.assert_methods("GET", "GET", "GET")
        self.assert_cached(self.body, self.initial_meta)

    def test_invalid_json_payload_preserves_cache(self):
        self.urlopen.side_effect = self.get_response({"ETag": '"new"'}, b"<html>Error</html>")
        self.assertIsInstance(self.acquire(), SourceFailure)
        self.assert_methods("GET")
        self.assert_cached(self.body, self.initial_meta)

    def test_valid_update_downloads_and_caches_file_and_headers(self):
        body = b'[{"asignatura": "New Subject", "codigo": "NEW"}]'
        self.urlopen.side_effect = self.get_response({**self.headers, "ETag": '"new"'}, body)
        result = self.acquire()
        self.assertEqual(result, Candidate(body))
        self.assert_methods("GET")
        # Cache stays untouched until explicitly committed after validation/publication.
        self.assert_cached(self.body, self.initial_meta)
        self.assertIsInstance(result, Candidate)
        self.assertIsNotNone(result.commit_cache)
        result.commit_cache()
        self.assert_cached(
            body,
            {
                **self.initial_meta,
                "etag": '"new"',
                "sha256": hashlib.sha256(body).hexdigest(),
            },
        )

    def test_unchanged_remote_304_reprocesses_cached_input_after_mapping_edit(self):
        self.cache.write_bytes((FIXTURE / "source.json").read_bytes())
        mappings_path = self.temp / "mappings.json"
        mappings = json.loads((FIXTURE / "mappings.json").read_text(encoding="utf-8"))
        mappings_path.write_text(json.dumps(mappings), encoding="utf-8")
        dist = self.temp / "dist"
        today = date(2026, 10, 15)
        adapter = EsiAdapter(self.temp, mappings_path, URL)
        spec = specification(today)
        seed = run_batch_pipeline(((spec, adapter),), dist, today, strict=True)
        self.assertEqual(seed.status, "ok")
        code = "Álgebra"
        updated = mappings["matters"][code] + " (2026)"
        mappings["matters"][code] = updated
        mappings_path.write_text(json.dumps(mappings), encoding="utf-8")
        self.urlopen.side_effect = [self.not_modified()]
        result = run_batch_pipeline(((spec, adapter),), dist, today, remote=True, strict=True)

        self.assert_methods("GET")
        self.assertEqual(result.status, "ok")
        self.assertIn("2C.json", result.written_files)
        self.assertIn(updated.encode(), (dist / "2C.json").read_bytes())

    def test_source_and_parse_failures_preserve_all_public_files_and_cache(self):
        dist = self.temp / "dist"
        today = date(2026, 10, 15)
        adapter = EsiAdapter(self.temp, FIXTURE / "mappings.json", URL)
        spec = specification(today)
        valid_source = (FIXTURE / "source.json").read_bytes()
        self.urlopen.side_effect = self.get_response({**self.headers, "ETag": '"seed"'}, valid_source)
        seed = run_batch_pipeline(((spec, adapter),), dist, today, remote=True, strict=True)
        self.assertEqual(seed.status, "ok")
        original_dist = {path.name: path.read_bytes() for path in dist.iterdir()}
        expected_meta = {
            **self.initial_meta,
            "etag": '"seed"',
            "sha256": hashlib.sha256(valid_source).hexdigest(),
        }
        self.assert_cached(valid_source, expected_meta)

        # 1) Network timeout fails at source stage and leaves dist + cache intact.
        self.urlopen.side_effect = urllib.error.URLError("Connection timed out")
        timeout_res = run_batch_pipeline(((spec, adapter),), dist, today, remote=True, strict=True)
        self.assertEqual(timeout_res.status, "failed")
        self.assertEqual(timeout_res.outcomes[0].stage, "source")
        self.assertEqual({path.name: path.read_bytes() for path in dist.iterdir()}, original_dist)
        self.assert_cached(valid_source, expected_meta)

        # 2) Unexpected JSON dict fails at source stage and leaves dist + cache intact.
        self.urlopen.side_effect = self.get_response({"ETag": '"bad-dict"'}, b'{"error": "unexpected shape"}')
        dict_res = run_batch_pipeline(((spec, adapter),), dist, today, remote=True, strict=True)
        self.assertEqual(dict_res.status, "failed")
        self.assertEqual(dict_res.outcomes[0].stage, "source")
        self.assertEqual({path.name: path.read_bytes() for path in dist.iterdir()}, original_dist)
        self.assert_cached(valid_source, expected_meta)

        # 3) Valid JSON array with unresolved strict mapping fails at parse stage without overwriting cache.
        bad_entries = json.loads(valid_source.decode("utf-8"))
        bad_entries[0]["asignatura"] = "ZZZ_UNMAPPED_999"
        self.urlopen.side_effect = self.get_response({"ETag": '"bad-mapping"'}, json.dumps(bad_entries).encode("utf-8"))
        parse_res = run_batch_pipeline(((spec, adapter),), dist, today, remote=True, strict=True)
        self.assertEqual(parse_res.status, "failed")
        self.assertEqual(parse_res.outcomes[0].stage, "parse")
        self.assertEqual({path.name: path.read_bytes() for path in dist.iterdir()}, original_dist)
        self.assert_cached(valid_source, expected_meta)

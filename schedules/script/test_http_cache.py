"""Unit tests for shared faculty adapter HTTP retry and cache helpers."""

import hashlib
import io
import json
import tempfile
import unittest
import urllib.error
from contextlib import redirect_stdout
from pathlib import Path
from unittest.mock import MagicMock, call, patch

from schedules.script.adapters import http_cache
from schedules.script.contract import Candidate, SourceFailure

URL = "https://example.invalid/feed"


class TestHttpCache(unittest.TestCase):
    def test_build_request_headers_uses_shared_user_agent(self):
        headers = http_cache.build_request_headers("application/json")
        self.assertEqual(headers["User-Agent"], http_cache.USER_AGENT)
        self.assertEqual(headers["Accept"], "application/json")

    def test_fetch_with_retry_retries_4xx_when_fail_fast_is_disabled(self):
        http_403 = urllib.error.HTTPError(URL, 403, "Forbidden", {}, None)
        with patch("urllib.request.urlopen", side_effect=http_403) as mock_open, patch("time.sleep") as mock_sleep:
            with self.assertRaises(urllib.error.HTTPError):
                http_cache.fetch_with_retry(
                    URL,
                    headers=http_cache.build_request_headers("*/*"),
                    method="HEAD",
                    timeout=10,
                    retries=3,
                    fail_fast_4xx=False,
                )
        self.assertEqual(mock_open.call_count, 3)
        self.assertEqual(mock_open.call_args_list[0].args[0].get_method(), "HEAD")
        self.assertEqual(mock_sleep.call_args_list, [call(1), call(2)])

    def test_fetch_with_retry_fails_fast_on_non_429_4xx_when_enabled(self):
        for status in (400, 403, 404):
            http_error = urllib.error.HTTPError(URL, status, "Client Error", {}, None)
            with (
                self.subTest(status=status),
                patch("urllib.request.urlopen", side_effect=http_error) as mock_open,
                patch("time.sleep") as mock_sleep,
            ):
                with self.assertRaises(urllib.error.HTTPError):
                    http_cache.fetch_with_retry(
                        URL,
                        headers=http_cache.build_request_headers("text/html"),
                        retries=3,
                        fail_fast_4xx=True,
                    )
                self.assertEqual(mock_open.call_count, 1)
                mock_sleep.assert_not_called()

    def test_fetch_with_retry_retries_429_5xx_and_oserror_when_fail_fast_enabled(self):
        ok_resp = MagicMock()
        http_429 = urllib.error.HTTPError(URL, 429, "Too Many Requests", {}, None)
        http_503 = urllib.error.HTTPError(URL, 503, "Service Unavailable", {}, None)
        with (
            patch("urllib.request.urlopen", side_effect=[http_429, http_503, ok_resp]) as mock_open,
            patch("time.sleep") as mock_sleep,
        ):
            result = http_cache.fetch_with_retry(
                URL,
                headers=http_cache.build_request_headers("text/html"),
                retries=3,
                fail_fast_4xx=True,
            )
        self.assertIs(result, ok_resp)
        self.assertEqual(mock_open.call_count, 3)
        self.assertEqual(mock_sleep.call_args_list, [call(1), call(2)])

    def test_fetch_with_retry_returns_304_immediately_without_retrying_or_sleeping(self):
        for fail_fast_4xx in (False, True):
            http_304 = urllib.error.HTTPError(URL, 304, "Not Modified", {}, None)
            with (
                self.subTest(fail_fast_4xx=fail_fast_4xx),
                patch("urllib.request.urlopen", side_effect=http_304) as mock_open,
                patch("time.sleep") as mock_sleep,
            ):
                with self.assertRaises(urllib.error.HTTPError) as ctx:
                    http_cache.fetch_with_retry(
                        URL,
                        headers=http_cache.build_request_headers("application/json"),
                        retries=3,
                        fail_fast_4xx=fail_fast_4xx,
                    )
                self.assertEqual(ctx.exception.code, 304)
                self.assertEqual(mock_open.call_count, 1)
                mock_sleep.assert_not_called()

    def test_fetch_with_retry_rejects_non_positive_retries(self):
        with self.assertRaises(ValueError):
            http_cache.fetch_with_retry(URL, headers={}, retries=0)

    def test_read_local_file_handles_valid_unsupported_and_missing_files(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            valid = root / "sample.JSON"
            valid.write_bytes(b"[1, 2, 3]")

            self.assertEqual(
                http_cache.read_local_file(valid, allowed_suffixes={".json"}, unsupported_message="bad"),
                Candidate(b"[1, 2, 3]"),
            )

            wrong_ext = root / "sample.txt"
            wrong_ext.write_text("hi", encoding="utf-8")
            self.assertEqual(
                http_cache.read_local_file(wrong_ext, allowed_suffixes={".json"}, unsupported_message="bad format"),
                SourceFailure("bad format"),
            )

            missing = root / "missing.json"
            result = http_cache.read_local_file(missing, allowed_suffixes={".json"}, unsupported_message="bad")
            self.assertIsInstance(result, SourceFailure)
            self.assertIn(f"Could not read {missing}:", result.diagnostic)

    def test_load_metadata_recovers_from_missing_corrupt_and_non_object_files(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            meta = root / "meta.json"

            # Missing file returns {} silently.
            buf = io.StringIO()
            with redirect_stdout(buf):
                self.assertEqual(http_cache.load_metadata(meta, label="TEST"), {})
            self.assertEqual(buf.getvalue(), "")

            # Valid JSON object is returned as-is.
            meta.write_text('{"url": "https://example.invalid", "sha256": "abc"}', encoding="utf-8")
            self.assertEqual(
                http_cache.load_metadata(meta, label="TEST"),
                {"url": "https://example.invalid", "sha256": "abc"},
            )

            # Corrupt JSON logs warning and falls back to {}.
            meta.write_text("{not valid json", encoding="utf-8")
            buf = io.StringIO()
            with redirect_stdout(buf):
                self.assertEqual(http_cache.load_metadata(meta, label="TEST"), {})
            self.assertIn("[TEST] Could not read", buf.getvalue())
            self.assertIn("Refreshing the source.", buf.getvalue())

            # Non-dict JSON logs warning and falls back to {}.
            meta.write_text("[1, 2, 3]", encoding="utf-8")
            buf = io.StringIO()
            with redirect_stdout(buf):
                self.assertEqual(http_cache.load_metadata(meta, label="TEST"), {})
            self.assertIn("Expected a JSON object", buf.getvalue())

    def test_sha256_format_metadata_and_deferred_cache_commits(self):
        payload = b"hello world"
        digest = http_cache.sha256_hex(payload)
        self.assertEqual(digest, hashlib.sha256(payload).hexdigest())

        meta_text = http_cache.format_metadata({"url": URL, "sha256": digest})
        self.assertTrue(meta_text.endswith("\n"))
        self.assertEqual(json.loads(meta_text), {"url": URL, "sha256": digest})

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            input_path = root / "nested" / "feed.json"
            meta_path = root / "meta_dir" / "meta.json"

            # Full cache commit is deferred until invoked.
            commit_full = http_cache.make_cache_committer(
                meta_path,
                meta_text,
                input_path=input_path,
                content=payload,
            )
            self.assertFalse(input_path.exists())
            self.assertFalse(meta_path.exists())
            commit_full()
            self.assertEqual(input_path.read_bytes(), payload)
            self.assertEqual(meta_path.read_text(encoding="utf-8"), meta_text)

            # Metadata-only commit updates only metadata without touching cached content.
            updated_meta = http_cache.format_metadata({"url": URL, "sha256": digest, "etag": '"v2"'})
            commit_meta_only = http_cache.make_cache_committer(meta_path, updated_meta)
            self.assertEqual(meta_path.read_text(encoding="utf-8"), meta_text)
            commit_meta_only()
            self.assertEqual(input_path.read_bytes(), payload)
            self.assertEqual(meta_path.read_text(encoding="utf-8"), updated_meta)

            # Mismatched input_path/content arguments fail fast.
            with self.assertRaises(ValueError):
                http_cache.make_cache_committer(meta_path, updated_meta, input_path=input_path)
            with self.assertRaises(ValueError):
                http_cache.make_cache_committer(meta_path, updated_meta, content=payload)


if __name__ == "__main__":
    unittest.main()

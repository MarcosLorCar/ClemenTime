"""Acquire and cache the ESI TV hall feed."""

import json
import time  # noqa: F401 - preserved for tests patching esi_source.time.sleep
import urllib.error
import urllib.request  # noqa: F401 - preserved for tests patching esi_source.urllib.request.urlopen
from collections.abc import Callable, Mapping
from pathlib import Path

from ...contract import Candidate, SourceFailure, Unchanged
from ..http_cache import (
    HTTP_ERRORS,
    build_request_headers,
    fetch_with_retry,
    format_metadata,
    load_metadata,
    make_cache_committer,
    read_local_file,
    sha256_hex,
)

REQUEST_HEADERS = build_request_headers("application/json, text/plain, */*")


def fetch(url: str, method: str, timeout: int, extra_headers: Mapping[str, str] | None = None):
    headers = {**REQUEST_HEADERS, **(extra_headers or {})}
    return fetch_with_retry(
        url,
        headers=headers,
        method=method,
        timeout=timeout,
        retries=3,
        fail_fast_4xx=False,
    )


def read_local(path: Path) -> Candidate[bytes] | SourceFailure:
    return read_local_file(
        path,
        allowed_suffixes={".json"},
        unsupported_message=f"Unsupported ESI input format: {path}. Expected a .json file.",
    )


def _require_nonempty_list(parsed: object) -> None:
    if not isinstance(parsed, list) or not parsed:
        raise ValueError("Expected a nonempty JSON array")


def require_exam_feed(parsed: object) -> None:
    if not isinstance(parsed, dict) or not isinstance(parsed.get("convocatorias"), list) or not parsed["convocatorias"]:
        raise ValueError("Expected a JSON object with a nonempty 'convocatorias' array")


def acquire(
    url: str,
    input_path: Path,
    metadata_path: Path,
    *,
    force: bool,
    validate: Callable[[object], None] = _require_nonempty_list,
    label: str = "ESI",
) -> Candidate[bytes] | Unchanged | SourceFailure:
    saved = load_metadata(metadata_path, label=label)
    input_exists = input_path.is_file()

    conditional_headers: dict[str, str] = {}
    if not force and input_exists and saved.get("url") == url:
        saved_etag = saved.get("etag")
        saved_last_modified = saved.get("last_modified")
        if isinstance(saved_etag, str) and saved_etag:
            conditional_headers["If-None-Match"] = saved_etag
        if isinstance(saved_last_modified, str) and saved_last_modified:
            conditional_headers["If-Modified-Since"] = saved_last_modified

    try:
        with fetch(url, "GET", timeout=30, extra_headers=conditional_headers) as response:
            etag = response.headers.get("ETag") or ""
            last_modified = response.headers.get("Last-Modified") or ""
            content = response.read()
    except urllib.error.HTTPError as error:
        if error.code == 304 and not force and input_exists:
            error.close()
            return Unchanged()
        error.close()
        return SourceFailure(f"Failed to download schedule from {url}: {error}")
    except HTTP_ERRORS as error:
        return SourceFailure(f"Failed to download schedule from {url}: {error}")

    try:
        validate(json.loads(content.decode("utf-8")))
    except ValueError as error:
        return SourceFailure(f"Downloaded payload from {url} is invalid JSON: {error}")

    headers = {"url": url, "last_modified": last_modified, "etag": etag}
    digest = sha256_hex(content)
    metadata_text = format_metadata({**headers, "sha256": digest})

    if force or not input_exists or digest != saved.get("sha256"):
        return Candidate(
            content,
            commit_cache=make_cache_committer(metadata_path, metadata_text, input_path=input_path, content=content),
        )

    return Unchanged(commit_cache=make_cache_committer(metadata_path, metadata_text))

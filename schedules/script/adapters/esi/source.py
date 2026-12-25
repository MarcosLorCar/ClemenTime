"""Acquire and cache the ESI TV hall feed."""

import json
import time  # noqa: F401 - preserved for tests patching esi_source.time.sleep
import urllib.request  # noqa: F401 - preserved for tests patching esi_source.urllib.request.urlopen
from collections.abc import Callable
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


def fetch(url: str, method: str, timeout: int):
    return fetch_with_retry(
        url,
        headers=REQUEST_HEADERS,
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
    etag = last_modified = ""
    try:
        with fetch(url, "HEAD", timeout=10) as response:
            etag = response.headers.get("ETag", "")
            last_modified = response.headers.get("Last-Modified", "")
    except HTTP_ERRORS as error:
        if not force:
            return SourceFailure(f"Failed to fetch HEAD from {url}: {error}")
        print(f"[{label}] HEAD request failed ({error}). Forcing a download.")

    saved = load_metadata(metadata_path, label=label)

    headers = {"url": url, "last_modified": last_modified, "etag": etag}
    input_exists = input_path.is_file()
    has_validator = bool(etag or last_modified)
    if not force and input_exists and has_validator and all(saved.get(key) == value for key, value in headers.items()):
        return Unchanged()

    try:
        with fetch(url, "GET", timeout=30) as response:
            content = response.read()
    except HTTP_ERRORS as error:
        return SourceFailure(f"Failed to download schedule from {url}: {error}")

    try:
        validate(json.loads(content.decode("utf-8")))
    except ValueError as error:
        return SourceFailure(f"Downloaded payload from {url} is invalid JSON: {error}")

    digest = sha256_hex(content)
    metadata_text = format_metadata({**headers, "sha256": digest})

    if force or not input_exists or digest != saved.get("sha256"):
        return Candidate(
            content,
            commit_cache=make_cache_committer(metadata_path, metadata_text, input_path=input_path, content=content),
        )

    return Unchanged(commit_cache=make_cache_committer(metadata_path, metadata_text))

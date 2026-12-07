"""Acquire and cache the ESI TV hall feed."""

import hashlib
import http.client
import json
import time
import urllib.request
from collections.abc import Callable
from pathlib import Path

from ...contract import Candidate, SourceFailure, Unchanged

REQUEST_HEADERS = {
    "User-Agent": "Mozilla/5.0 (compatible; ClemenTime-UpdateChecker/1.0; +https://github.com/MarcosLorCar/ClemenTime)",
    "Accept": "application/json, text/plain, */*",
}
HTTP_ERRORS = (OSError, http.client.HTTPException, ValueError)


def fetch(url: str, method: str, timeout: int):
    request = urllib.request.Request(url, headers=REQUEST_HEADERS, method=method)
    for attempt in range(3):
        try:
            return urllib.request.urlopen(request, timeout=timeout)
        except HTTP_ERRORS:
            if attempt == 2:
                raise
            time.sleep(attempt + 1)


def read_local(path: Path) -> Candidate[bytes] | SourceFailure:
    if path.suffix.lower() != ".json":
        return SourceFailure(f"Unsupported ESI input format: {path}. Expected a .json file.")
    try:
        return Candidate(path.read_bytes())
    except OSError as error:
        return SourceFailure(f"Could not read {path}: {error}")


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

    try:
        saved = json.loads(metadata_path.read_text(encoding="utf-8"))
        if not isinstance(saved, dict):
            raise ValueError("Expected a JSON object")
    except FileNotFoundError:
        saved = {}
    except (OSError, ValueError) as error:
        print(f"[{label}] Could not read {metadata_path}: {error}. Refreshing the source.")
        saved = {}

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

    digest = hashlib.sha256(content).hexdigest()
    metadata_text = json.dumps({**headers, "sha256": digest}, indent=2) + "\n"

    def commit_cache() -> None:
        input_path.parent.mkdir(parents=True, exist_ok=True)
        input_path.write_bytes(content)
        metadata_path.write_text(metadata_text, encoding="utf-8")

    if force or not input_exists or digest != saved.get("sha256"):
        return Candidate(content, commit_cache=commit_cache)

    try:
        metadata_path.parent.mkdir(parents=True, exist_ok=True)
        metadata_path.write_text(metadata_text, encoding="utf-8")
    except OSError as error:
        return SourceFailure(f"Could not cache {label} metadata: {error}")
    return Unchanged()

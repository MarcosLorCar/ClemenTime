"""Shared HTTP retry, local file reading, and metadata cache helpers for faculty adapters."""

import hashlib
import http.client
import json
import time
import urllib.error
import urllib.request
from collections.abc import Callable, Collection, Mapping
from pathlib import Path

from ..contract import Candidate, SourceFailure

USER_AGENT = "Mozilla/5.0 (compatible; ClemenTime-UpdateChecker/1.0; +https://github.com/MarcosLorCar/ClemenTime)"
HTTP_ERRORS = (OSError, http.client.HTTPException, ValueError)


def build_request_headers(accept: str) -> dict[str, str]:
    return {
        "User-Agent": USER_AGENT,
        "Accept": accept,
    }


def fetch_with_retry(
    url: str,
    *,
    headers: Mapping[str, str],
    method: str = "GET",
    timeout: int = 30,
    retries: int = 3,
    fail_fast_4xx: bool = False,
):
    if retries < 1:
        raise ValueError("retries must be at least 1")
    request = urllib.request.Request(url, headers=dict(headers), method=method)
    for attempt in range(retries):
        try:
            return urllib.request.urlopen(request, timeout=timeout)
        except urllib.error.HTTPError as error:
            if error.code == 304:
                raise
            if fail_fast_4xx and 400 <= error.code < 500 and error.code != 429:
                raise
            if attempt == retries - 1:
                raise
            time.sleep(attempt + 1)
        except HTTP_ERRORS:
            if attempt == retries - 1:
                raise
            time.sleep(attempt + 1)


def read_local_file(
    path: Path,
    *,
    allowed_suffixes: Collection[str],
    unsupported_message: str,
) -> Candidate[bytes] | SourceFailure:
    if path.suffix.lower() not in allowed_suffixes:
        return SourceFailure(unsupported_message)
    try:
        return Candidate(path.read_bytes())
    except OSError as error:
        return SourceFailure(f"Could not read {path}: {error}")


def load_metadata(metadata_path: Path, *, label: str) -> dict[str, object]:
    try:
        saved = json.loads(metadata_path.read_text(encoding="utf-8"))
        if not isinstance(saved, dict):
            raise ValueError("Expected a JSON object")
    except FileNotFoundError:
        return {}
    except (OSError, ValueError) as error:
        print(f"[{label}] Could not read {metadata_path}: {error}. Refreshing the source.")
        return {}
    return saved


def sha256_hex(content: bytes) -> str:
    return hashlib.sha256(content).hexdigest()


def format_metadata(metadata: Mapping[str, object]) -> str:
    return json.dumps(dict(metadata), indent=2) + "\n"


def make_cache_committer(
    metadata_path: Path,
    metadata_text: str,
    *,
    input_path: Path | None = None,
    content: bytes | None = None,
) -> Callable[[], None]:
    if (input_path is None) != (content is None):
        raise ValueError("input_path and content must both be provided or both be None")

    def commit() -> None:
        if input_path is not None and content is not None:
            input_path.parent.mkdir(parents=True, exist_ok=True)
            input_path.write_bytes(content)
        metadata_path.parent.mkdir(parents=True, exist_ok=True)
        metadata_path.write_text(metadata_text, encoding="utf-8")

    return commit

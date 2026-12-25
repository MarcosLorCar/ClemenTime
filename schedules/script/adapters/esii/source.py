"""Acquire and cache ESII Albacete HTML pages with WordPress chrome stripped."""

import hashlib
import http.client
import json
import time
import urllib.error
import urllib.request
from collections.abc import Callable
from pathlib import Path

from ...contract import Candidate, SourceFailure, Unchanged

REQUEST_HEADERS = {
    "User-Agent": "Mozilla/5.0 (compatible; ClemenTime-UpdateChecker/1.0; +https://github.com/MarcosLorCar/ClemenTime)",
    "Accept": "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
}
HTTP_ERRORS = (OSError, http.client.HTTPException, ValueError)


def decode_html(payload: bytes) -> str:
    """Accept HTML fragments, but reject full pages cut off between complete records."""
    document = payload.decode("utf-8")
    lower = document.lower()
    if "<body" in lower and "</body>" not in lower:
        raise ValueError("Incomplete ESII HTML document: missing closing body tag.")
    return document


def fetch(url: str, *, timeout: int = 30, retries: int = 3):
    request = urllib.request.Request(url, headers=REQUEST_HEADERS, method="GET")
    for attempt in range(retries):
        try:
            return urllib.request.urlopen(request, timeout=timeout)
        except urllib.error.HTTPError as error:
            if 400 <= error.code < 500 and error.code != 429:
                raise
            if attempt == retries - 1:
                raise
            time.sleep(attempt + 1)
        except HTTP_ERRORS:
            if attempt == retries - 1:
                raise
            time.sleep(attempt + 1)


def read_local(path: Path) -> Candidate[bytes] | SourceFailure:
    if path.suffix.lower() not in {".html", ".htm"}:
        return SourceFailure(f"Unsupported ESII input format: {path}. Expected an .html file.")
    try:
        return Candidate(path.read_bytes())
    except OSError as error:
        return SourceFailure(f"Could not read {path}: {error}")


def acquire(
    url: str,
    input_path: Path,
    metadata_path: Path,
    *,
    force: bool,
    extract_canonical: Callable[[bytes], bytes],
    label: str = "ESII",
) -> Candidate[bytes] | Unchanged | SourceFailure:
    try:
        with fetch(url, timeout=30) as response:
            raw_content = response.read()
    except HTTP_ERRORS as error:
        return SourceFailure(f"Failed to download {label} from {url}: {error}")

    if not raw_content.strip():
        return SourceFailure(f"Downloaded {label} payload from {url} is empty.")

    try:
        canonical = extract_canonical(raw_content)
    except ValueError as error:
        return SourceFailure(f"Downloaded {label} HTML from {url} could not be parsed: {error}")

    try:
        saved = json.loads(metadata_path.read_text(encoding="utf-8"))
        if not isinstance(saved, dict):
            raise ValueError("Expected a JSON object")
    except FileNotFoundError:
        saved = {}
    except (OSError, ValueError) as error:
        print(f"[{label}] Could not read {metadata_path}: {error}. Refreshing the source.")
        saved = {}

    digest = hashlib.sha256(canonical).hexdigest()
    metadata_text = json.dumps({"url": url, "sha256": digest}, indent=2) + "\n"
    input_exists = input_path.is_file()

    def commit_cache() -> None:
        input_path.parent.mkdir(parents=True, exist_ok=True)
        input_path.write_bytes(canonical)
        metadata_path.write_text(metadata_text, encoding="utf-8")

    if force or not input_exists or digest != saved.get("sha256") or saved.get("url") != url:
        return Candidate(canonical, commit_cache=commit_cache)

    return Unchanged()

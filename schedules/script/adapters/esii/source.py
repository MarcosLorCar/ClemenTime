"""Acquire and cache ESII Albacete HTML pages with WordPress chrome stripped."""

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

REQUEST_HEADERS = build_request_headers("text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")


def decode_html(payload: bytes) -> str:
    """Accept HTML fragments, but reject full pages cut off between complete records."""
    document = payload.decode("utf-8")
    lower = document.lower()
    if "<body" in lower and "</body>" not in lower:
        raise ValueError("Incomplete ESII HTML document: missing closing body tag.")
    return document


def fetch(url: str, *, timeout: int = 30, retries: int = 3):
    return fetch_with_retry(
        url,
        headers=REQUEST_HEADERS,
        method="GET",
        timeout=timeout,
        retries=retries,
        fail_fast_4xx=True,
    )


def read_local(path: Path) -> Candidate[bytes] | SourceFailure:
    return read_local_file(
        path,
        allowed_suffixes={".html", ".htm"},
        unsupported_message=f"Unsupported ESII input format: {path}. Expected an .html file.",
    )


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

    saved = load_metadata(metadata_path, label=label)

    digest = sha256_hex(canonical)
    metadata_text = format_metadata({"url": url, "sha256": digest})
    input_exists = input_path.is_file()

    if force or not input_exists or digest != saved.get("sha256") or saved.get("url") != url:
        return Candidate(
            canonical,
            commit_cache=make_cache_committer(metadata_path, metadata_text, input_path=input_path, content=canonical),
        )

    return Unchanged()

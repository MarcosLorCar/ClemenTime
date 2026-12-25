"""Parse and normalize ESII Albacete HTML schedule tables into ClemenTime sessions."""

import html
import json
import re
import unicodedata
from collections.abc import Mapping
from dataclasses import dataclass
from datetime import time
from html.parser import HTMLParser
from pathlib import Path
from urllib.parse import urlparse

from ...contract import FacultyKey, FacultySchedule, ParseFailure, Session
from .source import decode_html

_DAY_NAMES = {
    "lunes": 1,
    "martes": 2,
    "miercoles": 3,
    "jueves": 4,
    "viernes": 5,
    "sabado": 6,
    "domingo": 7,
}
_TIME_RE = re.compile(r"(\d{1,2}):(\d{2})")
_HEADER_YEAR_RE = re.compile(r"^\s*(\d+)\s*º\s*(.+)$")
_PERIOD_SUFFIX_RE = re.compile(
    r"\s*(?:-\s*[12]\s*Semestre.*|Primer\s+Cuatrimestre.*|Segundo\s+Cuatrimestre.*)$",
    re.IGNORECASE,
)
_GROUP_CODE_RE = re.compile(r"\(\s*\d+\s*\)")
_SPECIALIZATION_NAMES = {
    "COMPUTAC": "Computación",
    "COMPUTACION": "Computación",
    "ING. COMPUT": "Ing. Computadores",
    "ING. COMPUTADORES": "Ing. Computadores",
    "ING. SOFTWARE": "Ing. Software",
    "TEC. INFOR": "Tec. Información",
    "TEC. INFORM": "Tec. Información",
    "TEC. INFORMACION": "Tec. Información",
}
_STOPWORDS = {"DE", "DEL", "LA", "LAS", "EL", "LOS", "Y", "E", "EN", "A", "AL", "PARA", "POR"}


@dataclass(frozen=True)
class _CellEntry:
    slug: str
    name: str
    room: str


@dataclass(frozen=True)
class _ScheduleTable:
    header: str
    days: tuple[str, ...]
    rows: tuple[tuple[str, tuple[tuple[_CellEntry, ...], ...]], ...]


def _strip_accents(value: str) -> str:
    return "".join(ch for ch in unicodedata.normalize("NFD", value) if unicodedata.category(ch) != "Mn")


def _clean_space(value: str) -> str:
    return re.sub(r"\s+", " ", value.replace("\xa0", " ")).strip()


def extract_subject_slug(href: str) -> str | None:
    path = urlparse(href.strip()).path.strip("/")
    parts = [part for part in path.split("/") if part]
    if len(parts) >= 2 and parts[-2].lower() == "asignatura":
        return parts[-1].strip().lower()
    return None


def load_subject_mappings(mappings_path: Path) -> dict[str, str]:
    raw = json.loads(mappings_path.read_text(encoding="utf-8"))
    if not isinstance(raw, dict) or not isinstance(raw.get("subjects"), dict):
        raise ValueError(f"Expected a JSON object with a 'subjects' mapping in {mappings_path}.")
    subjects: dict[str, str] = {}
    seen_codes: dict[str, str] = {}
    for raw_slug, raw_code in raw["subjects"].items():
        slug = str(raw_slug).strip().lower()
        code = str(raw_code).strip()
        if not slug or not code:
            raise ValueError(f"Blank slug or code in {mappings_path}: {raw_slug!r} -> {raw_code!r}.")
        code_key = code.casefold()
        if code_key in seen_codes and seen_codes[code_key] != slug:
            raise ValueError(
                f"Duplicate ESII subject code {code!r} in {mappings_path}: {seen_codes[code_key]!r} vs {slug!r}."
            )
        seen_codes[code_key] = slug
        subjects[slug] = code
    return subjects


def _fallback_code(name: str) -> str:
    words = [word for word in re.findall(r"[A-Za-zÁÉÍÓÚÜÑáéíóúüñ0-9]+", name) if word.upper() not in _STOPWORDS]
    if not words:
        words = re.findall(r"[A-Za-z0-9]+", name) or ["SUB"]
    if len(words) == 1:
        return _strip_accents(words[0])[:4].upper()
    return "".join(_strip_accents(word)[0].upper() for word in words[:5])


def parse_header(header_text: str) -> tuple[str, str]:
    """Return (period_id, normalized_group) from an ESII table header."""
    cleaned = _clean_space(header_text)
    lowered = _strip_accents(cleaned).lower()
    if "primer cuatrimestre" in lowered or "1 semestre" in lowered:
        period = "1C"
    elif "segundo cuatrimestre" in lowered or "2 semestre" in lowered:
        period = "2C"
    else:
        raise ValueError(f"Could not determine academic period from ESII header: {cleaned!r}")

    year_match = _HEADER_YEAR_RE.match(cleaned)
    if not year_match:
        raise ValueError(f"Could not determine course year from ESII header: {cleaned!r}")
    year_label = f"{year_match.group(1)}º"
    bilingual = bool(re.search(r"bilingue", lowered))
    rest = _PERIOD_SUFFIX_RE.sub("", year_match.group(2)).strip(" -")
    rest = _GROUP_CODE_RE.sub("", rest)
    rest = _clean_space(rest)

    # Standalone 3º common subject table ("3º Aspectos Prof. Inf.") maps to year-level common bucket ("3º").
    if re.search(r"aspectos\s+prof", _strip_accents(rest), re.IGNORECASE):
        return period, year_label

    rest = re.sub(r"\(\s*biling[uü]e\s*\)", "", rest, flags=re.IGNORECASE)
    rest = re.sub(r"^GRUPO\s+", "", rest, flags=re.IGNORECASE)
    rest = _clean_space(rest)
    if not rest:
        return period, year_label

    spec_key = _strip_accents(rest).upper().rstrip(".")
    normalized = _SPECIALIZATION_NAMES.get(spec_key)
    if normalized is None:
        normalized = rest.rstrip(".")
    if bilingual:
        normalized = f"{normalized} (Bilingüe)"
    return period, f"{year_label} {normalized}"


def parse_time_range(raw_time: str) -> tuple[time, time]:
    matches = _TIME_RE.findall(raw_time)
    if len(matches) != 2:
        raise ValueError(f"Expected start and end times in ESII time cell, got {raw_time!r}")
    start_h, start_m = int(matches[0][0]), int(matches[0][1])
    end_h, end_m = int(matches[1][0]), int(matches[1][1])
    start = time(start_h, start_m)
    end = time(end_h, end_m)
    if end <= start:
        raise ValueError(f"ESII slot end time {end} is not after start time {start} ({raw_time!r})")
    return start, end


def parse_day(raw_day: str) -> int:
    key = _strip_accents(_clean_space(raw_day)).lower()
    if key not in _DAY_NAMES:
        raise ValueError(f"Unknown ESII day heading: {raw_day!r}")
    return _DAY_NAMES[key]


class _ScheduleHtmlParser(HTMLParser):
    """Extract paired cabeceraRoja headers and tableHorario grids (handling rowspan/colspan)."""

    def __init__(self) -> None:
        super().__init__(convert_charrefs=True)
        self.tables: list[_ScheduleTable] = []
        self._header_depth = 0
        self._header_parts: list[str] = []
        self._pending_header: str | None = None

        self._table_depth = 0
        self._in_tr = False
        self._in_cell = False
        self._cell_colspan = 1
        self._cell_rowspan = 1
        self._cell_tokens: list[tuple[str, str]] = []
        self._in_anchor = False
        self._anchor_href = ""
        self._anchor_parts: list[str] = []
        self._text_parts: list[str] = []

        self._current_grid: list[list[list[tuple[str, str]]]] = []
        self._current_row: list[tuple[list[tuple[str, str]], int, int]] = []

    def _flush_text(self) -> None:
        if self._text_parts:
            text = _clean_space("".join(self._text_parts))
            self._text_parts.clear()
            if text:
                self._cell_tokens.append(("text", text))

    def _expand_grid(
        self, raw_rows: list[list[tuple[list[tuple[str, str]], int, int]]]
    ) -> list[list[list[tuple[str, str]]]]:
        grid: list[list[list[tuple[str, str]]]] = []
        pending_spans: dict[int, list[tuple[int, list[tuple[str, str]]]]] = {}
        for raw_row in raw_rows:
            row: list[list[tuple[str, str]]] = []
            col = 0

            def consume_pending(target_row: list[list[tuple[str, str]]], start_col: int) -> int:
                current_col = start_col
                while current_col in pending_spans and pending_spans[current_col]:
                    remaining, tokens = pending_spans[current_col].pop(0)
                    if not pending_spans[current_col]:
                        del pending_spans[current_col]
                    target_row.append(tokens)
                    if remaining > 1:
                        pending_spans.setdefault(current_col, []).insert(0, (remaining - 1, tokens))
                    current_col += 1
                return current_col

            col = consume_pending(row, col)
            for tokens, colspan, rowspan in raw_row:
                col = consume_pending(row, col)
                for offset in range(colspan):
                    row.append(tokens)
                    if rowspan > 1:
                        pending_spans.setdefault(col + offset, []).append((rowspan - 1, tokens))
                col += colspan
            col = consume_pending(row, col)
            grid.append(row)
        return grid

    def _finalize_table(self) -> None:
        if not self._current_grid:
            raise ValueError("Empty ESII schedule table.")
        header = self._pending_header
        self._pending_header = None
        if not header:
            raise ValueError("Found a 'tableHorario' table without a preceding 'cabeceraRoja' header.")

        header_row = self._current_grid[0]
        if len(header_row) < 2:
            raise ValueError(f"Schedule table for {header!r} has too few columns.")
        day_labels = tuple(
            _clean_space(" ".join(val for kind, val in cell if kind == "text")) for cell in header_row[1:]
        )

        parsed_rows: list[tuple[str, tuple[tuple[_CellEntry, ...], ...]]] = []
        for row in self._current_grid[1:]:
            if len(row) != len(header_row):
                raise ValueError(f"Incomplete or misaligned ESII schedule row for {header!r}.")
            time_text = " ".join(val for kind, val in row[0] if kind == "text")
            if not _clean_space(time_text):
                if any(row[1:]):
                    raise ValueError(f"Missing ESII schedule time for {header!r}.")
                continue
            day_cells: list[tuple[_CellEntry, ...]] = []
            for cell_tokens in row[1:]:
                entries: list[_CellEntry] = []
                idx = 0
                while idx < len(cell_tokens):
                    kind, val = cell_tokens[idx]
                    if kind == "link":
                        href, subject_name = val.split("\x00", 1)
                        slug = extract_subject_slug(href)
                        room = ""
                        if idx + 1 < len(cell_tokens) and cell_tokens[idx + 1][0] == "text":
                            room = cell_tokens[idx + 1][1]
                            idx += 1
                        if not slug:
                            raise ValueError(f"Unrecognized ESII subject link in {header!r}: {href!r}")
                        entries.append(_CellEntry(slug=slug, name=_clean_space(subject_name), room=_clean_space(room)))
                    idx += 1
                day_cells.append(tuple(entries))
            parsed_rows.append((_clean_space(time_text), tuple(day_cells)))

        self.tables.append(_ScheduleTable(header=header, days=day_labels, rows=tuple(parsed_rows)))

    def close(self) -> None:
        super().close()
        if self._header_depth or self._pending_header or self._table_depth:
            raise ValueError("Incomplete ESII schedule header or table.")

    def handle_starttag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        attr_map = {k.lower(): (v or "") for k, v in attrs}
        classes = set(attr_map.get("class", "").split())

        if tag == "div":
            if self._header_depth > 0:
                self._header_depth += 1
            elif "cabeceraRoja" in classes:
                if self._pending_header:
                    raise ValueError(f"Missing ESII schedule table for {self._pending_header!r}.")
                self._header_depth = 1
                self._header_parts.clear()

        if tag == "table":
            if self._table_depth > 0:
                self._table_depth += 1
            elif "tableHorario" in classes:
                self._table_depth = 1
                self._current_grid = []
                self._raw_rows: list[list[tuple[list[tuple[str, str]], int, int]]] = []
                return

        if self._table_depth != 1:
            return

        if tag == "tr":
            self._in_tr = True
            self._current_row = []
        elif tag in {"td", "th"} and self._in_tr:
            self._in_cell = True
            self._cell_tokens = []
            self._text_parts = []
            self._cell_colspan = max(1, int(attr_map.get("colspan") or 1))
            self._cell_rowspan = max(1, int(attr_map.get("rowspan") or 1))
        elif self._in_cell and tag == "a":
            self._flush_text()
            self._in_anchor = True
            self._anchor_href = attr_map.get("href", "")
            self._anchor_parts = []
        elif self._in_cell and tag == "br":
            if self._in_anchor:
                self._anchor_parts.append(" ")
            else:
                self._flush_text()

    def handle_endtag(self, tag: str) -> None:
        if tag == "div" and self._header_depth > 0:
            self._header_depth -= 1
            if self._header_depth == 0:
                self._pending_header = _clean_space(" ".join(self._header_parts))
                self._header_parts.clear()

        if tag == "table" and self._table_depth > 0:
            self._table_depth -= 1
            if self._table_depth == 0:
                self._current_grid = self._expand_grid(self._raw_rows)
                self._finalize_table()
            return

        if self._table_depth != 1:
            return

        if tag == "a" and self._in_anchor:
            name = _clean_space("".join(self._anchor_parts))
            self._cell_tokens.append(("link", f"{self._anchor_href}\x00{name}"))
            self._in_anchor = False
            self._anchor_href = ""
            self._anchor_parts = []
        elif tag in {"td", "th"} and self._in_cell:
            self._flush_text()
            self._current_row.append((self._cell_tokens, self._cell_colspan, self._cell_rowspan))
            self._in_cell = False
        elif tag == "tr" and self._in_tr:
            self._in_tr = False
            if self._current_row:
                self._raw_rows.append(self._current_row)

    def handle_data(self, data: str) -> None:
        if self._header_depth > 0:
            self._header_parts.append(data)
        if self._table_depth == 1 and self._in_cell:
            if self._in_anchor:
                self._anchor_parts.append(data)
            else:
                self._text_parts.append(data)


def _parse_tables(payload: bytes) -> list[_ScheduleTable]:
    parser = _ScheduleHtmlParser()
    parser.feed(decode_html(payload))
    parser.close()
    if not parser.tables:
        raise ValueError("No ESII schedule tables ('cabeceraRoja' + 'tableHorario') found in HTML.")
    return parser.tables


def canonical_schedule_html(payload: bytes) -> bytes:
    """Extract only the schedule tables into a deterministic, WordPress-chrome-free HTML fragment."""
    tables = _parse_tables(payload)
    lines = ["<!DOCTYPE html>", '<html lang="es">', "<body>"]
    for table in tables:
        lines.append(f'<div class="cabeceraRoja">{html.escape(table.header)}</div>')
        lines.append('<table class="tableHorario">')
        day_cells = "".join(f"<td>{html.escape(day)}</td>" for day in table.days)
        lines.append(f"<tr><td></td>{day_cells}</tr>")
        for time_text, day_entries in table.rows:
            start, end = parse_time_range(time_text)
            time_cell = f"{start.strftime('%H:%M')}<br/>{end.strftime('%H:%M')}"
            cells_html = []
            for entries in day_entries:
                parts = []
                for entry in entries:
                    href = html.escape(f"/asignatura/{entry.slug}", quote=True)
                    name = html.escape(entry.name)
                    room = html.escape(entry.room)
                    parts.append(f'<a href="{href}">{name}</a><br/>{room}')
                cells_html.append(f"<td>{'<br/>'.join(parts)}</td>")
            lines.append(f"<tr><td>{time_cell}</td>{''.join(cells_html)}</tr>")
        lines.append("</table>")
    lines.append("</body>")
    lines.append("</html>")
    return ("\n".join(lines) + "\n").encode("utf-8")


def normalize_tables(
    tables: list[_ScheduleTable],
    subject_codes: Mapping[str, str],
    *,
    strict: bool,
) -> tuple[dict[str, tuple[Session, ...]], dict[str, str]]:
    """Convert parsed ESII HTML tables into period -> sessions plus unresolved slug -> name map."""
    by_period: dict[str, list[Session]] = {}
    seen_keys: dict[str, set[tuple]] = {}
    unresolved: dict[str, str] = {}

    for table in tables:
        period_id, group = parse_header(table.header)
        days = [parse_day(day) for day in table.days]
        period_sessions = by_period.setdefault(period_id, [])
        period_seen = seen_keys.setdefault(period_id, set())

        for time_text, day_entries in table.rows:
            start, end = parse_time_range(time_text)
            for day_num, entries in zip(days, day_entries, strict=True):
                for entry in entries:
                    code = subject_codes.get(entry.slug)
                    if code is None:
                        unresolved.setdefault(entry.slug, entry.name)
                        if strict:
                            continue
                        code = _fallback_code(entry.name)
                    dedup_key = (group, day_num, start, end, code, entry.room)
                    if dedup_key in period_seen:
                        continue
                    period_seen.add(dedup_key)
                    period_sessions.append(
                        Session(
                            subject_code=code,
                            subject_name=entry.name,
                            group=group,
                            day=day_num,
                            start=start,
                            end=end,
                            kind="Teoría",
                            room=entry.room,
                            professor="",
                            is_lab=False,
                            subgroup="",
                        )
                    )

    return {period_id: tuple(items) for period_id, items in by_period.items()}, unresolved


def normalize(payload: bytes, key: FacultyKey, mappings_path: Path, *, strict: bool) -> FacultySchedule | ParseFailure:
    try:
        tables = _parse_tables(payload)
        subject_codes = load_subject_mappings(mappings_path)
        sessions_by_period, unresolved = normalize_tables(tables, subject_codes, strict=strict)
    except (OSError, ValueError, TypeError, KeyError) as error:
        return ParseFailure(f"Could not interpret ESII schedule HTML: {error}")

    if strict and unresolved:
        details = "\n".join(f"    {slug}: {name}" for slug, name in sorted(unresolved.items()))
        return ParseFailure(f"Unresolved ESII subject mappings:\n{details}")

    if not any(sessions_by_period.values()):
        return ParseFailure("No schedule sessions were extracted from ESII HTML.")

    return FacultySchedule(key=key, sessions_by_period=sessions_by_period)

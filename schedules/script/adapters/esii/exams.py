"""Parse and normalize ESII Albacete exam cards (/examenes/) into the faculty-agnostic exam wire format."""

import html
import re
import unicodedata
from collections.abc import Mapping
from dataclasses import dataclass
from datetime import date
from html.parser import HTMLParser
from pathlib import Path

from ...contract import FacultyExams, FacultySchedule, FacultySpec, ParseFailure
from ...publication import json_bytes
from .normalize import extract_subject_slug, load_subject_mappings
from .source import decode_html

_DATE_DMY_RE = re.compile(r"^(\d{1,2})-(\d{1,2})-(\d{4})$")
_TIME_RE = re.compile(r"^(\d{1,2}):(\d{2})$")
_ORD_1C_MONTHS = {12, 1, 2}
_ORD_2C_MONTHS = {4, 5, 6}


@dataclass(frozen=True)
class _RawExamCard:
    call_kind: str  # "ord" | "extra"
    call_label: str  # "Ordinaria" | "Extraordinaria"
    slug: str
    subject: str
    raw_date: str
    raw_time: str
    raw_rooms: str


def _clean_space(value: str) -> str:
    return re.sub(r"\s+", " ", value.replace("\xa0", " ")).strip()


def _strip_accents(value: str) -> str:
    return "".join(ch for ch in unicodedata.normalize("NFD", value) if unicodedata.category(ch) != "Mn")


def _parse_dmy_date(raw: str) -> date:
    match = _DATE_DMY_RE.fullmatch(raw.strip())
    if not match:
        raise ValueError(f"Expected DD-MM-YYYY date, got {raw!r}")
    day_val, month_val, year_val = int(match[1]), int(match[2]), int(match[3])
    return date(year_val, month_val, day_val)


def _parse_time_hhmm(raw: str) -> str:
    match = _TIME_RE.fullmatch(raw.strip())
    if not match or int(match[1]) > 23 or int(match[2]) > 59:
        raise ValueError(f"Invalid exam time {raw!r}")
    return f"{int(match[1]):02d}:{match[2]}"


class _ExamsHtmlParser(HTMLParser):
    """Extract Ordinaria and Extraordinaria Elementor exam cards from /examenes/."""

    def __init__(self) -> None:
        super().__init__(convert_charrefs=True)
        self.cards: list[_RawExamCard] = []
        self._current_call: tuple[str, str] | None = None

        self._heading_tag: str | None = None
        self._heading_parts: list[str] = []

        self._card_depth = 0
        self._card_slug: str | None = None
        self._in_title = False
        self._title_parts: list[str] = []
        self._in_li = False
        self._li_parts: list[str] = []
        self._card_fields: dict[str, str] = {}

    def _maybe_update_call(self, text: str) -> None:
        norm = _strip_accents(_clean_space(text)).lower()
        if "convocatoria ordinaria" in norm and "extraordinaria" not in norm:
            self._current_call = ("ord", "Ordinaria")
        elif "convocatoria extraordinaria" in norm:
            self._current_call = ("extra", "Extraordinaria")

    def _finalize_card(self) -> None:
        if self._current_call is None:
            if self._card_slug and self._card_fields:
                raise ValueError("ESII exam card without a recognized sitting heading.")
            return
        if not self._card_slug:
            raise ValueError("ESII exam card without a recognized subject link.")
        subject = _clean_space("".join(self._title_parts))
        raw_date = self._card_fields.get("dia", "")
        raw_time = self._card_fields.get("hora", "")
        raw_rooms = self._card_fields.get("aulas", "")
        if not subject or not raw_date or not raw_time:
            raise ValueError(
                f"Incomplete ESII exam card for {self._card_slug!r}: "
                f"subject={subject!r}, dia={raw_date!r}, hora={raw_time!r}."
            )
        call_kind, call_label = self._current_call
        self.cards.append(
            _RawExamCard(
                call_kind=call_kind,
                call_label=call_label,
                slug=self._card_slug,
                subject=subject,
                raw_date=raw_date,
                raw_time=raw_time,
                raw_rooms=raw_rooms,
            )
        )

    def close(self) -> None:
        super().close()
        if self._card_depth:
            raise ValueError("Incomplete ESII exam card.")

    def handle_starttag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        attr_map = {k.lower(): (v or "") for k, v in attrs}
        classes = set(attr_map.get("class", "").split())

        if tag == "div":
            if self._card_depth > 0:
                self._card_depth += 1
            elif attr_map.get("data-elementor-type") == "loop-item" or "e-loop-item" in classes:
                self._card_depth = 1
                self._card_slug = None
                self._in_title = False
                self._title_parts = []
                self._in_li = False
                self._li_parts = []
                self._card_fields = {}
                return

        if self._card_depth == 0:
            if tag in {"h1", "h2", "h3", "h4", "button", "a", "span", "div"} and not self._heading_tag:
                if tag in {"h1", "h2", "h3", "h4"} or "elementor-tab-title" in classes:
                    self._heading_tag = tag
                    self._heading_parts = []
            return

        if tag == "a" and self._card_slug is None:
            slug = extract_subject_slug(attr_map.get("href", ""))
            if slug:
                self._card_slug = slug
        elif tag == "h3":
            self._in_title = True
            self._title_parts = []
        elif tag == "li":
            self._in_li = True
            self._li_parts = []

    def handle_endtag(self, tag: str) -> None:
        if self._card_depth > 0:
            if tag == "h3" and self._in_title:
                self._in_title = False
            elif tag == "li" and self._in_li:
                self._in_li = False
                item = _clean_space("".join(self._li_parts))
                if ":" in item:
                    label, value = item.split(":", 1)
                    key = _strip_accents(label.strip()).lower()
                    if key in {"dia", "hora", "centro"}:
                        self._card_fields[key] = value.strip()
                    elif key in {"aula", "aulas"}:
                        self._card_fields["aulas"] = value.strip()
            elif tag == "div":
                self._card_depth -= 1
                if self._card_depth == 0:
                    self._finalize_card()
            return

        if self._heading_tag == tag:
            self._maybe_update_call("".join(self._heading_parts))
            self._heading_tag = None
            self._heading_parts = []

    def handle_data(self, data: str) -> None:
        if self._card_depth > 0:
            if self._in_title:
                self._title_parts.append(data)
            elif self._in_li:
                self._li_parts.append(data)
        elif self._heading_tag is not None:
            self._heading_parts.append(data)


def _parse_exam_cards(payload: bytes) -> list[_RawExamCard]:
    parser = _ExamsHtmlParser()
    parser.feed(decode_html(payload))
    parser.close()
    if not parser.cards:
        raise ValueError("No ESII exam cards found under Convocatoria Ordinaria/Extraordinaria.")
    return parser.cards


def canonical_exams_html(payload: bytes) -> bytes:
    """Extract only the exam sections into a deterministic, WordPress-chrome-free HTML fragment."""
    cards = _parse_exam_cards(payload)
    lines = ["<!DOCTYPE html>", '<html lang="es">', "<body>"]
    for call_kind, heading in (("ord", "Convocatoria Ordinaria"), ("extra", "Convocatoria Extraordinaria")):
        group = [card for card in cards if card.call_kind == call_kind]
        if not group:
            continue
        lines.append(f"<h2>{heading}</h2>")
        for card in group:
            href = html.escape(f"https://esiiab.uclm.es/asignatura/{card.slug}/", quote=True)
            lines.append('<div data-elementor-type="loop-item" class="e-loop-item">')
            lines.append(f'  <a href="{href}">')
            lines.append(f"    <h3><span>{html.escape(card.subject)}</span></h3>")
            lines.append("    <ul>")
            lines.append(f"      <li>Día: {html.escape(card.raw_date)}</li>")
            lines.append(f"      <li>Hora: {html.escape(card.raw_time)}</li>")
            lines.append(f"      <li>Aulas: {html.escape(card.raw_rooms)}</li>")
            lines.append("    </ul>")
            lines.append("  </a>")
            lines.append("</div>")
    lines.append("</body>")
    lines.append("</html>")
    return ("\n".join(lines) + "\n").encode("utf-8")


def _infer_ordinaria_period(exam_date: date, period_ids: Mapping[int, str]) -> str:
    if exam_date.month in _ORD_1C_MONTHS and 1 in period_ids:
        return period_ids[1]
    if exam_date.month in _ORD_2C_MONTHS and 2 in period_ids:
        return period_ids[2]
    raise ValueError(f"Cannot infer 1C/2C period from Ordinaria exam date {exam_date.isoformat()!r}.")


def normalize_exams(
    payload: bytes,
    spec: FacultySpec,
    mappings_path: Path,
    *,
    schedule: FacultySchedule | None = None,
) -> FacultyExams | ParseFailure:
    try:
        cards = _parse_exam_cards(payload)
        subject_codes = load_subject_mappings(mappings_path)
    except (OSError, ValueError, TypeError, KeyError) as error:
        return ParseFailure(f"Invalid ESII exam feed: {error}")

    period_ids = {period.index: period.id for period in spec.periods}
    resolved_periods: dict[str, str] = {}
    if schedule is not None:
        for period_id, sessions in schedule.sessions_by_period.items():
            for session in sessions:
                resolved_periods.setdefault(session.subject_code, period_id)

    parsed_dates: list[tuple[_RawExamCard, date, str]] = []
    try:
        for card in cards:
            exam_date = _parse_dmy_date(card.raw_date)
            exam_time = _parse_time_hhmm(card.raw_time)
            parsed_dates.append((card, exam_date, exam_time))
            code = subject_codes.get(card.slug)
            if card.call_kind == "ord" and code and code not in resolved_periods:
                resolved_periods[code] = _infer_ordinaria_period(exam_date, period_ids)
    except ValueError as error:
        return ParseFailure(f"Invalid ESII exam entry: {error}")

    exams: list[dict] = []
    skipped: set[str] = set()
    seen_ids: set[str] = set()

    for card, exam_date, exam_time in parsed_dates:
        code = subject_codes.get(card.slug)
        if code is None:
            skipped.add(card.subject)
            continue
        period_id = resolved_periods.get(code)
        if period_id is None:
            return ParseFailure(
                f"Could not determine academic period for ESII exam {card.subject!r} ({card.slug!r}, {card.call_label})."
            )
        convocatoria_id = f"{card.call_kind}-{period_id.lower()}"
        exam_id = f"{convocatoria_id}:{code}"
        if exam_id in seen_ids:
            return ParseFailure(f"Duplicate exam {exam_id!r} in the ESII exam feed.")
        seen_ids.add(exam_id)
        exams.append(
            {
                "id": exam_id,
                "periodo": period_id,
                "convocatoria_id": convocatoria_id,
                "convocatoria": card.call_label,
                "codigo": code,
                "codigos": [code],
                "asignatura": card.subject,
                "fecha": exam_date.isoformat(),
                "hora": exam_time,
                "aulas": [room.strip() for room in card.raw_rooms.split(",") if room.strip()],
            }
        )

    if not exams:
        return ParseFailure("The ESII exam feed has no exams for subjects present in mappings.json.")
    exams.sort(key=lambda exam: (exam["fecha"], exam["hora"], exam["id"]))
    return FacultyExams(content=json_bytes(exams, trailing_newline=True), skipped_subjects=tuple(sorted(skipped)))

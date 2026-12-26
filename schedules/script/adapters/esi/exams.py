"""Normalize the ESI TV hall exam feed (examenes.json) into the faculty-agnostic exam wire format."""

import json
import re
from datetime import date
from pathlib import Path

from ...contract import FacultyExams, FacultySpec, ParseFailure
from ...publication import json_bytes
from .mapping import MappingResolver, _normalize_lookup

_TIME_RE = re.compile(r"(\d{1,2}):(\d{2})")
_PERIOD_ID_RE = re.compile(r"(\d)c$")
_PERIOD_WORDS = {"primer": 1, "segundo": 2, "tercer": 3, "cuarto": 4}


def _period_index(convocatoria: dict) -> int | None:
    match = _PERIOD_ID_RE.search(str(convocatoria.get("id", "")).strip().lower())
    if match:
        return int(match[1])
    first_word = str(convocatoria.get("cuatrimestre", "")).strip().lower().split(" ", 1)[0]
    return _PERIOD_WORDS.get(first_word)


def _subject_codes(mappings_path: Path) -> tuple[dict[str, list[str]], dict[str, str]]:
    """Return official-name -> raw codes (mapping order) and a normalized-name -> official-name fallback."""
    matters = MappingResolver(mappings_path).mappings.get("matters", {})
    codes_by_name: dict[str, list[str]] = {}
    for code, name in matters.items():
        codes_by_name.setdefault(name, []).append(code)
    names_by_lookup = {_normalize_lookup(name): name for name in codes_by_name}
    return codes_by_name, names_by_lookup


def normalize_exams(payload: bytes, spec: FacultySpec, mappings_path: Path) -> FacultyExams | ParseFailure:
    try:
        feed = json.loads(payload.decode("utf-8"))
        if not isinstance(feed, dict):
            raise TypeError("Exam feed root must be a JSON object")
        convocatorias = feed["convocatorias"]
        if not isinstance(convocatorias, list):
            raise TypeError("'convocatorias' must be a list")
    except (ValueError, KeyError, TypeError, AttributeError) as error:
        return ParseFailure(f"Invalid ESI exam feed: {error}")

    period_ids = {period.index: period.id for period in spec.periods}
    codes_by_name, names_by_lookup = _subject_codes(mappings_path)
    exams: list[dict] = []
    skipped: set[str] = set()
    seen_ids: set[str] = set()

    try:
        for convocatoria in convocatorias:
            if not isinstance(convocatoria, dict):
                raise TypeError("Each convocatoria entry must be a JSON object")
            convocatoria_id = str(convocatoria["id"]).strip()
            index = _period_index(convocatoria)
            if index is None or index not in period_ids:
                return ParseFailure(f"Exam call {convocatoria_id!r} does not map to a configured period.")
            label = str(convocatoria["convocatoria"]).strip()
            examenes = convocatoria["examenes"]
            if not isinstance(examenes, list):
                raise TypeError(f"'examenes' for {convocatoria_id!r} must be a list")
            for row in examenes:
                if not isinstance(row, dict):
                    raise TypeError(f"Exam entry in {convocatoria_id!r} must be a JSON object")
                subject = str(row["subject"]).strip()
                official = subject if subject in codes_by_name else names_by_lookup.get(_normalize_lookup(subject))
                if official is None:
                    skipped.add(subject)
                    continue
                time_match = _TIME_RE.fullmatch(str(row["time"]).strip())
                if not time_match or int(time_match[1]) > 23 or int(time_match[2]) > 59:
                    return ParseFailure(f"Invalid exam time {row['time']!r} for {subject!r}.")
                fecha = date.fromisoformat(str(row["date"]).strip()).isoformat()
                codes = codes_by_name[official]
                exam_id = f"{convocatoria_id}:{codes[0]}"
                if exam_id in seen_ids:
                    return ParseFailure(f"Duplicate exam {exam_id!r} in the ESI exam feed.")
                seen_ids.add(exam_id)
                exams.append(
                    {
                        "id": exam_id,
                        "periodo": period_ids[index],
                        "convocatoria_id": convocatoria_id,
                        "convocatoria": label,
                        "codigo": codes[0],
                        "codigos": list(codes),
                        "asignatura": official,
                        "fecha": fecha,
                        "hora": f"{int(time_match[1]):02d}:{time_match[2]}",
                        "aulas": [room.strip() for room in str(row.get("rooms") or "").split(",") if room.strip()],
                    }
                )
    except (KeyError, TypeError, ValueError, AttributeError) as error:
        return ParseFailure(f"Invalid ESI exam entry: {error!r}")

    if not exams:
        return ParseFailure("The ESI exam feed has no exams for subjects present in mappings.json.")
    exams.sort(key=lambda exam: (exam["fecha"], exam["hora"], exam["id"]))
    return FacultyExams(content=json_bytes(exams, trailing_newline=True), skipped_subjects=tuple(sorted(skipped)))

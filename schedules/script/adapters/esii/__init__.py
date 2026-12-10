"""Production adapter for ESII Albacete (Grado en Ingeniería Informática)."""

from dataclasses import dataclass, field
from datetime import date
from pathlib import Path

from ...config import FacultyConfig, load_faculty_config
from ...contract import (
    Candidate,
    FacultyExams,
    FacultyKey,
    FacultySchedule,
    FacultySpec,
    ParseFailure,
    SourceFailure,
    Unchanged,
)
from . import source
from .exams import canonical_exams_html, normalize_exams
from .normalize import canonical_schedule_html, extract_subject_periods, normalize

CONFIG_PATH = Path(__file__).with_name("config.json")
ESII_KEY = FacultyKey("uclm", "esii")


def load_config(today: date) -> FacultyConfig:
    return load_faculty_config(CONFIG_PATH, today)


def specification(today: date) -> FacultySpec:
    return load_config(today).spec


def _default_source_url() -> str:
    return load_config(date.today()).source_url


@dataclass(frozen=True)
class EsiiAdapter:
    input_dir: Path
    mappings_path: Path = Path(__file__).with_name("mappings.json")
    url: str = field(default_factory=_default_source_url)
    key: FacultyKey = ESII_KEY
    exams_url: str | None = None

    @property
    def cached_input(self) -> Path:
        return self.input_dir / "horarios.html"

    @property
    def cached_meta(self) -> Path:
        return self.input_dir / "horarios_meta.json"

    @property
    def cached_exams(self) -> Path:
        return self.input_dir / "examenes.html"

    @property
    def cached_exams_meta(self) -> Path:
        return self.input_dir / "examenes_meta.json"

    @property
    def exams_enabled(self) -> bool:
        return self.exams_url is not None

    def acquire(self, *, force: bool) -> Candidate[bytes] | Unchanged | SourceFailure:
        return source.acquire(
            self.url,
            self.cached_input,
            self.cached_meta,
            force=force,
            extract_canonical=canonical_schedule_html,
            label="ESII schedules",
        )

    def read_local(self, fixture: Path | None) -> Candidate[bytes] | SourceFailure:
        return source.read_local(fixture if fixture is not None else self.cached_input)

    def normalize(self, payload: bytes, *, strict: bool) -> FacultySchedule | ParseFailure:
        return normalize(payload, self.key, self.mappings_path, strict=strict)

    def acquire_exams(self, *, force: bool) -> Candidate[bytes] | Unchanged | SourceFailure:
        if self.exams_url is None:
            return SourceFailure("No exams_source_url is configured for ESII.")
        return source.acquire(
            self.exams_url,
            self.cached_exams,
            self.cached_exams_meta,
            force=force,
            extract_canonical=canonical_exams_html,
            label="ESII exams",
        )

    def read_local_exams(self) -> Candidate[bytes] | SourceFailure:
        return source.read_local(self.cached_exams)

    def normalize_exams(self, payload: bytes, spec: FacultySpec) -> FacultyExams | ParseFailure:
        periods_by_slug = None
        if self.cached_input.is_file():
            try:
                periods_by_slug = extract_subject_periods(self.cached_input.read_bytes())
            except (OSError, ValueError):
                periods_by_slug = None
        return normalize_exams(payload, spec, self.mappings_path, periods_by_slug=periods_by_slug)

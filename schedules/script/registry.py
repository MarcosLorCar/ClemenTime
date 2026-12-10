"""Explicit registration of production schedule adapters."""

from datetime import date
from pathlib import Path
from typing import Any

from .adapters import esi, esii
from .contract import FacultyAdapter, FacultyKey, FacultySpec


def registered_faculties(schedules: Path, today: date) -> dict[FacultyKey, tuple[FacultySpec, FacultyAdapter[Any]]]:
    esi_config = esi.load_config(today)
    esi_adapter = esi.EsiAdapter(
        schedules / "input",
        url=esi_config.source_url,
        key=esi_config.spec.key,
        exams_url=esi_config.exams_source_url,
    )
    esii_config = esii.load_config(today)
    esii_adapter = esii.EsiiAdapter(
        schedules / "input" / "esii",
        url=esii_config.source_url,
        key=esii_config.spec.key,
        exams_url=esii_config.exams_source_url,
    )
    return {
        esi_config.spec.key: (esi_config.spec, esi_adapter),
        esii_config.spec.key: (esii_config.spec, esii_adapter),
    }

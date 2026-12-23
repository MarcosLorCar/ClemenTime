#!/usr/bin/env python3
"""
workflow_report.py

Stdlib-only CLI helper for inspecting JSON reports produced by
`process_schedules.py --report <path>` (`BatchResult.to_report_dict`).

Used by GitHub Actions schedule workflows to:
  - evaluate whether any faculty schedules changed (`has-schedule-changes`), and
  - print partial-failure diagnostics to stderr and exit non-zero (`report-failures`).
"""

import argparse
import json
import sys
from collections.abc import Mapping, Sequence
from pathlib import Path
from typing import Any, TextIO

DEFAULT_FAILURE_HEADER = "One or more faculties failed:"


def load_report(report_path: str | Path) -> dict[str, Any]:
    """Load and validate a JSON report object produced by `process_schedules.py`."""
    path = Path(report_path)
    with path.open(encoding="utf-8") as handle:
        data = json.load(handle)
    if not isinstance(data, dict):
        raise ValueError(f"Expected JSON object in report {path}, got {type(data).__name__}.")
    return data


def has_schedule_changes(report: Mapping[str, Any]) -> bool:
    """Return True when the report lists one or more changed schedule faculties."""
    changed = report.get("changed_schedule_faculties")
    return isinstance(changed, list) and len(changed) > 0


def failed_faculties(report: Mapping[str, Any]) -> list[dict[str, Any]]:
    """Return all faculty outcome entries whose status is `'failed'`."""
    faculties = report.get("faculties")
    if not isinstance(faculties, list):
        return []
    return [item for item in faculties if isinstance(item, dict) and item.get("status") == "failed"]


def format_failure_lines(report: Mapping[str, Any], header: str = DEFAULT_FAILURE_HEADER) -> list[str]:
    """Format the failure header and one diagnostic bullet per failed faculty."""
    lines = [header]
    for item in failed_faculties(report):
        faculty = item.get("faculty")
        stage = item.get("stage")
        diagnostic = item.get("diagnostic")
        lines.append(f"  - {faculty} ({stage}): {diagnostic}")
    return lines


def report_failures(
    report: Mapping[str, Any],
    header: str = DEFAULT_FAILURE_HEADER,
    *,
    stream: TextIO | None = None,
) -> int:
    """Write failure diagnostics to stderr (or `stream`) and return exit code 1."""
    output = sys.stderr if stream is None else stream
    for line in format_failure_lines(report, header):
        print(line, file=output)
    return 1


def _build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        description="Inspect JSON reports produced by process_schedules.py for CI workflows.",
    )
    subparsers = parser.add_subparsers(dest="command", required=True)

    changes_parser = subparsers.add_parser(
        "has-schedule-changes",
        help="Print 'true' if changed_schedule_faculties is non-empty, otherwise 'false'.",
    )
    changes_parser.add_argument("report_path", help="Path to the JSON report file.")

    failures_parser = subparsers.add_parser(
        "report-failures",
        help="Print failed faculty diagnostics to stderr and exit with code 1.",
    )
    failures_parser.add_argument("report_path", help="Path to the JSON report file.")
    failures_parser.add_argument(
        "--header",
        default=DEFAULT_FAILURE_HEADER,
        help="Header line printed to stderr before failed faculty entries.",
    )

    return parser


def main(argv: Sequence[str] | None = None) -> int:
    parser = _build_parser()
    args = parser.parse_args(argv)

    try:
        report = load_report(args.report_path)
    except (OSError, json.JSONDecodeError, ValueError) as exc:
        print(f"[Error] Failed to load report {args.report_path}: {exc}", file=sys.stderr)
        return 1

    if args.command == "has-schedule-changes":
        print("true" if has_schedule_changes(report) else "false")
        return 0

    if args.command == "report-failures":
        return report_failures(report, header=args.header)

    parser.error(f"Unknown command: {args.command}")
    return 2


if __name__ == "__main__":
    raise SystemExit(main())

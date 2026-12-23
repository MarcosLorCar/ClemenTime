#!/usr/bin/env python3
"""Unit tests for workflow_report.py covering change detection, failure reporting, and error handling."""

import contextlib
import io
import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

import schedules.script.workflow_report as workflow_report

SCRIPT_PATH = Path(__file__).resolve().parent / "workflow_report.py"


class TestWorkflowReport(unittest.TestCase):
    def setUp(self):
        self.temp_dir = tempfile.TemporaryDirectory()
        self.root = Path(self.temp_dir.name)

    def tearDown(self):
        self.temp_dir.cleanup()

    def _write_report(self, name: str, payload: object) -> Path:
        path = self.root / name
        path.write_text(json.dumps(payload), encoding="utf-8")
        return path

    def test_has_schedule_changes_true_and_false(self):
        self.assertTrue(workflow_report.has_schedule_changes({"changed_schedule_faculties": ["uclm/esi"]}))
        self.assertFalse(workflow_report.has_schedule_changes({"changed_schedule_faculties": []}))
        self.assertFalse(workflow_report.has_schedule_changes({}))
        self.assertFalse(workflow_report.has_schedule_changes({"changed_schedule_faculties": None}))
        self.assertFalse(workflow_report.has_schedule_changes({"changed_schedule_faculties": "uclm/esi"}))

    def test_main_has_schedule_changes_prints_true_and_false(self):
        populated = self._write_report("changed.json", {"changed_schedule_faculties": ["uclm/esi", "uclm/esii"]})
        empty = self._write_report("unchanged.json", {"changed_schedule_faculties": []})

        stdout = io.StringIO()
        with contextlib.redirect_stdout(stdout):
            rc = workflow_report.main(["has-schedule-changes", str(populated)])
        self.assertEqual(rc, 0)
        self.assertEqual(stdout.getvalue().strip(), "true")

        stdout = io.StringIO()
        with contextlib.redirect_stdout(stdout):
            rc = workflow_report.main(["has-schedule-changes", str(empty)])
        self.assertEqual(rc, 0)
        self.assertEqual(stdout.getvalue().strip(), "false")

    def test_report_failures_prints_only_failed_and_handles_missing_keys(self):
        report_path = self._write_report(
            "partial.json",
            {
                "mode": "index-only",
                "status": "partial",
                "changed_schedule_faculties": ["uclm/esi"],
                "faculties": [
                    {"faculty": "uclm/esi", "status": "published", "stage": None, "diagnostic": None},
                    {
                        "faculty": "uclm/esii",
                        "status": "failed",
                        "stage": "normalize",
                        "diagnostic": "Malformed HTML table",
                    },
                    {"faculty": "uclm/fcs", "status": "failed"},
                    {"status": "failed", "stage": "source"},
                    "not-a-dict",
                ],
            },
        )
        header = "One or more faculties failed index validation while valid faculties were indexed:"
        stderr = io.StringIO()
        with contextlib.redirect_stderr(stderr):
            rc = workflow_report.main(["report-failures", str(report_path), "--header", header])

        self.assertEqual(rc, 1)
        self.assertEqual(
            stderr.getvalue().splitlines(),
            [
                header,
                "  - uclm/esii (normalize): Malformed HTML table",
                "  - uclm/fcs (None): None",
                "  - None (source): None",
            ],
        )

    def test_report_failures_with_zero_failed_entries_still_prints_header_and_exits_1(self):
        report_path = self._write_report(
            "no-failed-entries.json",
            {
                "mode": "sync",
                "status": "partial",
                "changed_schedule_faculties": [],
                "faculties": [
                    {"faculty": "uclm/esi", "status": "unchanged"},
                ],
            },
        )
        header = "One or more faculties failed during sync while valid faculties were published:"
        stderr = io.StringIO()
        with contextlib.redirect_stderr(stderr):
            rc = workflow_report.main(["report-failures", str(report_path), "--header", header])

        self.assertEqual(rc, 1)
        self.assertEqual(stderr.getvalue().splitlines(), [header])

    def test_invalid_or_missing_report_returns_nonzero_with_error_message(self):
        missing_path = self.root / "does-not-exist.json"
        stderr = io.StringIO()
        with contextlib.redirect_stderr(stderr):
            rc = workflow_report.main(["has-schedule-changes", str(missing_path)])
        self.assertEqual(rc, 1)
        self.assertIn("Failed to load report", stderr.getvalue())

        bad_json_path = self.root / "bad.json"
        bad_json_path.write_text("{not valid json", encoding="utf-8")
        stderr = io.StringIO()
        with contextlib.redirect_stderr(stderr):
            rc = workflow_report.main(["report-failures", str(bad_json_path)])
        self.assertEqual(rc, 1)
        self.assertIn("Failed to load report", stderr.getvalue())

        list_json_path = self._write_report("list.json", ["not", "an", "object"])
        stderr = io.StringIO()
        with contextlib.redirect_stderr(stderr):
            rc = workflow_report.main(["has-schedule-changes", str(list_json_path)])
        self.assertEqual(rc, 1)
        self.assertIn("Expected JSON object", stderr.getvalue())

    def test_cli_subprocess_invocation_matches_workflow_usage(self):
        report_path = self._write_report(
            "cli.json",
            {
                "changed_schedule_faculties": ["uclm/esi"],
                "faculties": [
                    {
                        "faculty": "uclm/esii",
                        "status": "failed",
                        "stage": "source",
                        "diagnostic": "HTTP 503",
                    }
                ],
            },
        )

        changes_proc = subprocess.run(
            [sys.executable, "-u", str(SCRIPT_PATH), "has-schedule-changes", str(report_path)],
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(changes_proc.returncode, 0)
        self.assertEqual(changes_proc.stdout.strip(), "true")
        self.assertEqual(changes_proc.stderr, "")

        header = "One or more faculties failed index validation while valid faculties were indexed:"
        failures_proc = subprocess.run(
            [sys.executable, "-u", str(SCRIPT_PATH), "report-failures", str(report_path), "--header", header],
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(failures_proc.returncode, 1)
        self.assertEqual(failures_proc.stdout, "")
        self.assertEqual(
            failures_proc.stderr.splitlines(),
            [
                header,
                "  - uclm/esii (source): HTTP 503",
            ],
        )


if __name__ == "__main__":
    unittest.main()

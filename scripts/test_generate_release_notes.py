#!/usr/bin/env python3
"""
Unit tests for generate_release_notes.py covering prompt repository instructions,
GitHub link normalization, compare footer generation, and Google Play character limits.
"""

from __future__ import annotations

import unittest
from unittest.mock import patch

import scripts.generate_release_notes as release_notes


class TestNormalizeGithubLinks(unittest.TestCase):
    def test_rewrites_wrong_owner_pull_issue_commit_and_compare_links(self):
        markdown = (
            "### ✨ Features\n"
            "- Added widget ([#128](https://github.com/ClemenTime/ClemenTime/pull/128))\n"
            "- Case variant (https://GITHUB.COM/clementime/clementime/pull/129)\n"
            "- Issue link (http://www.github.com/OtherOwner/ClemenTime/issues/42)\n"
            "- Commit link (https://github.com/ClemenTime/ClemenTime/commit/1263718)\n"
            "- Compare link (https://github.com/ClemenTime/ClemenTime/compare/v1.6.2...v1.6.3-rc.1)\n"
        )
        normalized = release_notes.normalize_github_links(markdown)
        self.assertIn(f"([#128]({release_notes.GITHUB_REPO_URL}/pull/128))", normalized)
        self.assertIn(f"({release_notes.GITHUB_REPO_URL}/pull/129)", normalized)
        self.assertIn(f"({release_notes.GITHUB_REPO_URL}/issues/42)", normalized)
        self.assertIn(f"({release_notes.GITHUB_REPO_URL}/commit/1263718)", normalized)
        self.assertIn(f"({release_notes.GITHUB_REPO_URL}/compare/v1.6.2...v1.6.3-rc.1)", normalized)
        self.assertNotIn("ClemenTime/ClemenTime", normalized)
        self.assertNotIn("OtherOwner/ClemenTime", normalized)

    def test_preserves_valid_repo_links_bare_refs_and_external_urls(self):
        markdown = (
            "### 🐛 Bug Fixes\n"
            f"- Fixed crash ([#{130}]({release_notes.GITHUB_REPO_URL}/pull/130)) and bare #131\n"
            "- Upstream Kotlin fix (https://github.com/JetBrains/kotlin/pull/999)\n"
            "- Sibling repo (https://github.com/ClemenTime/ClemenTime-docs/issues/7)\n"
            "- Android docs (https://developer.android.com/jetpack/compose)\n"
            f"\n**Full Changelog**: {release_notes.GITHUB_REPO_URL}/compare/v1.6.2...v1.6.3\n"
        )
        normalized = release_notes.normalize_github_links(markdown)
        self.assertEqual(normalized, markdown)
        self.assertNotIn("/pull/pull/", normalized)

    def test_normalization_is_idempotent_and_handles_trailing_slash_repo_url(self):
        markdown = "See https://github.com/ClemenTime/ClemenTime/pull/150/files"
        once = release_notes.normalize_github_links(markdown, repo_url=f"{release_notes.GITHUB_REPO_URL}/")
        twice = release_notes.normalize_github_links(once)
        expected = f"See {release_notes.GITHUB_REPO_URL}/pull/150/files"
        self.assertEqual(once, expected)
        self.assertEqual(twice, expected)


class TestSynthesizeChangelog(unittest.TestCase):
    def setUp(self):
        self.sample_commits = [
            {
                "hash": "abc1234",
                "subject": "feat: add timetable export (#128)",
                "author": "Marcos",
                "body": "",
            }
        ]

    @patch("scripts.generate_release_notes.call_gemini")
    def test_prompt_includes_repo_slug_and_pr_url_guidance_and_normalizes_fast_model_output(self, mock_call_gemini):
        mock_call_gemini.return_value = {
            "github_markdown": "### ✨ Features\n- Export ([#128](https://github.com/ClemenTime/ClemenTime/pull/128))",
            "google_play_es": "• Exportación de horarios.",
            "google_play_en": "• Timetable export.",
        }

        result = release_notes.synthesize_changelog(
            commits=self.sample_commits,
            from_tag="v1.6.2",
            to_ref="v1.6.3-rc.1",
            api_key="fake-key",
            api_key_alt=None,
            model="gemini-flash-latest",
        )

        self.assertTrue(mock_call_gemini.called)
        prompt = mock_call_gemini.call_args[0][0]
        self.assertIn("MarcosLorCar/ClemenTime", prompt)
        self.assertIn(release_notes.GITHUB_REPO_URL, prompt)
        self.assertIn(f"{release_notes.GITHUB_REPO_URL}/pull/<number>", prompt)
        self.assertIn("#<number>", prompt)

        self.assertIn(f"([#128]({release_notes.GITHUB_REPO_URL}/pull/128))", result["github_markdown"])
        self.assertNotIn("ClemenTime/ClemenTime", result["github_markdown"])
        self.assertIn(
            f"**Full Changelog**: {release_notes.GITHUB_REPO_URL}/compare/v1.6.2...v1.6.3-rc.1",
            result["github_markdown"],
        )

    @patch("scripts.generate_release_notes.discover_gemini_models", return_value=["gemini-2.5-flash"])
    @patch("scripts.generate_release_notes.call_gemini")
    def test_normalizes_fallback_model_output(self, mock_call_gemini, _mock_discover):
        # First two calls fail (DEFAULT_ROLLING_MODELS), third succeeds (discovered fallback model)
        mock_call_gemini.side_effect = [
            None,
            None,
            {
                "github_markdown": "### 🐛 Bug Fixes\n- Fix https://github.com/ClemenTime/ClemenTime/pull/140",
                "google_play_es": "• Corrección de errores.",
                "google_play_en": "• Bug fixes.",
            },
        ]

        result = release_notes.synthesize_changelog(
            commits=self.sample_commits,
            from_tag="v1.6.2",
            to_ref="v1.6.3",
            api_key="fake-key",
            api_key_alt=None,
            model="",
        )

        self.assertIn(f"{release_notes.GITHUB_REPO_URL}/pull/140", result["github_markdown"])
        self.assertNotIn("ClemenTime/ClemenTime", result["github_markdown"])
        self.assertIn(
            f"**Full Changelog**: {release_notes.GITHUB_REPO_URL}/compare/v1.6.2...v1.6.3",
            result["github_markdown"],
        )

    def test_fallback_without_api_key_normalizes_links_and_appends_compare(self):
        commits = [
            {
                "hash": "def5678",
                "subject": "fix: resolve https://github.com/ClemenTime/ClemenTime/pull/155",
                "author": "Marcos",
                "body": "",
            }
        ]
        result = release_notes.synthesize_changelog(
            commits=commits,
            from_tag="v1.6.2",
            to_ref="v1.6.3",
            api_key=None,
            api_key_alt=None,
            model="",
        )
        self.assertIn(f"{release_notes.GITHUB_REPO_URL}/pull/155", result["github_markdown"])
        self.assertNotIn("ClemenTime/ClemenTime", result["github_markdown"])
        self.assertIn(
            f"**Full Changelog**: {release_notes.GITHUB_REPO_URL}/compare/v1.6.2...v1.6.3",
            result["github_markdown"],
        )

    @patch("scripts.generate_release_notes.discover_gemini_models")
    @patch("scripts.generate_release_notes.call_gemini")
    def test_fast_model_success_skips_dynamic_discovery_and_enforces_play_limits(self, mock_call_gemini, mock_discover):
        mock_call_gemini.return_value = {
            "github_markdown": "### ✨ Features\n- Fast path",
            "google_play_es": "• " + "a" * 600,
            "google_play_en": "• " + "b" * 600,
        }

        result = release_notes.synthesize_changelog(
            commits=self.sample_commits,
            from_tag="v1.6.2",
            to_ref="v1.6.3",
            api_key="fake-key",
            api_key_alt=None,
            model="gemini-flash-latest",
        )

        mock_discover.assert_not_called()
        self.assertEqual(mock_call_gemini.call_count, 1)
        self.assertLessEqual(len(result["google_play_es"]), release_notes.PLAY_STORE_MAX_CHARS)
        self.assertLessEqual(len(result["google_play_en"]), release_notes.PLAY_STORE_MAX_CHARS)

    @patch(
        "scripts.generate_release_notes.discover_gemini_models",
        return_value=["gemini-flash-latest", "gemini-2.5-flash", ""],
    )
    @patch("scripts.generate_release_notes.call_gemini")
    def test_deduplicates_models_per_key_and_resets_seen_models_for_backup_key(self, mock_call_gemini, mock_discover):
        def fake_call(_prompt, api_key, model_name):
            if api_key == "backup-key" and model_name == "gemini-flash-latest":
                return {
                    "github_markdown": "### ✨ Features\n- Backup key succeeded",
                    "google_play_es": "• Mejoras generales.",
                    "google_play_en": "• General improvements.",
                }
            return None

        mock_call_gemini.side_effect = fake_call

        result = release_notes.synthesize_changelog(
            commits=self.sample_commits,
            from_tag="v1.6.2",
            to_ref="v1.6.3",
            api_key="primary-key",
            api_key_alt="backup-key",
            model="gemini-flash-latest",
        )

        attempted = [(call.args[1], call.args[2]) for call in mock_call_gemini.call_args_list]
        self.assertEqual(
            attempted,
            [
                ("primary-key", "gemini-flash-latest"),
                ("primary-key", "gemini-flash-lite-latest"),
                ("primary-key", "gemini-2.5-flash"),
                ("primary-key", "gemini-3.6-flash"),
                ("primary-key", "gemini-3.5-flash-lite"),
                ("backup-key", "gemini-flash-latest"),
            ],
        )
        mock_discover.assert_called_once_with("primary-key")
        self.assertIn("Backup key succeeded", result["github_markdown"])

    @patch("scripts.generate_release_notes.discover_gemini_models", return_value=["gemini-2.5-flash"])
    @patch("scripts.generate_release_notes.call_gemini")
    def test_exhausted_models_falls_back_to_rule_based_notes_with_normalization(self, mock_call_gemini, mock_discover):
        # Return an incomplete payload first, then None for all remaining attempts
        mock_call_gemini.side_effect = [{"github_markdown": "incomplete"}] + [None] * 10
        commits = [
            {
                "hash": "abc9999",
                "subject": "fix: patch https://github.com/ClemenTime/ClemenTime/pull/160",
                "author": "Marcos",
                "body": "",
            }
        ]

        result = release_notes.synthesize_changelog(
            commits=commits,
            from_tag="v1.6.2",
            to_ref="v1.6.3",
            api_key="primary-key",
            api_key_alt=None,
            model="",
        )

        mock_discover.assert_called_once_with("primary-key")
        self.assertIn(f"{release_notes.GITHUB_REPO_URL}/pull/160", result["github_markdown"])
        self.assertNotIn("ClemenTime/ClemenTime", result["github_markdown"])
        self.assertIn(
            f"**Full Changelog**: {release_notes.GITHUB_REPO_URL}/compare/v1.6.2...v1.6.3",
            result["github_markdown"],
        )


class TestAppendCompareLink(unittest.TestCase):
    def test_appends_compare_link_when_tags_provided(self):
        md = "## Release\n\n- Something"
        out = release_notes.append_compare_link(md, "v1.6.2", "v1.6.3")
        self.assertEqual(
            out,
            f"## Release\n\n- Something\n\n**Full Changelog**: {release_notes.GITHUB_REPO_URL}/compare/v1.6.2...v1.6.3",
        )

    def test_skips_when_missing_base_tag_or_head_or_existing_compare(self):
        md = "## Release\n\n- Something"
        self.assertEqual(release_notes.append_compare_link(md, None, "v1.6.3"), md)
        self.assertEqual(release_notes.append_compare_link(md, "v1.6.2", "HEAD"), md)

        with_compare = f"{md}\n\n**Full Changelog**: {release_notes.GITHUB_REPO_URL}/compare/v1.6.1...v1.6.3"
        self.assertEqual(release_notes.append_compare_link(with_compare, "v1.6.2", "v1.6.3"), with_compare)


class TestEnforceCharLimit(unittest.TestCase):
    def test_returns_stripped_text_when_within_limit(self):
        self.assertEqual(release_notes.enforce_char_limit("  • Short note  ", max_chars=50), "• Short note")

    def test_truncates_at_line_boundary_when_multiline_exceeds_limit(self):
        text = "• First bullet\n• Second bullet\n• Third bullet that pushes over limit"
        out = release_notes.enforce_char_limit(text, max_chars=35)
        self.assertEqual(out, "• First bullet\n• Second bullet")
        self.assertLessEqual(len(out), 35)

    def test_slices_with_ellipsis_when_single_line_exceeds_limit(self):
        text = "• " + "a" * 60
        out = release_notes.enforce_char_limit(text, max_chars=20)
        self.assertEqual(len(out), 20)
        self.assertTrue(out.endswith("..."))


if __name__ == "__main__":
    unittest.main()

"""Tests for owner_approval.py. Run with: python3 -m unittest discover -s tools/agents"""

import contextlib
import io
import os
import tempfile
import unittest
import unittest.mock
import urllib.error
from pathlib import Path

import owner_approval
import pr_checks
from owner_approval import decide, load_patterns, needing_approval

ROOT = Path(__file__).resolve().parents[2]


def changed(*names):
    return [{"filename": name} for name in names]


class PatternTest(unittest.TestCase):
    def test_the_checks_themselves_need_approval(self):
        patterns = load_patterns()
        for path in (".github/workflows/ci.yml", ".github/dependabot.yml", "tools/gate.ps1",
                     "tools/agents/owner-approval-files.txt", "tools/agents/owner_approval.py",
                     "tools/security/check_no_secret_files.py",
                     "app/src/test/java/org/aptura/player/core/invariants/MergedManifestInvariantsTest.kt"):
            self.assertEqual(needing_approval([path], patterns), [path], path)

    def test_ordinary_work_does_not(self):
        patterns = load_patterns()
        for path in ("app/src/main/java/org/aptura/player/ui/player/PlayerScreen.kt", "docs/TESTING.md",
                     "README.md", "app/src/main/res/values/strings.xml", "mytools/x.py", "docs/tools/x.md",
                     "app/src/test/java/org/aptura/player/ui/player/PlayerSpeedRailTest.kt"):
            self.assertEqual(needing_approval([path], patterns), [], path)

    def test_an_empty_list_is_an_error_not_a_free_pass(self):
        with tempfile.TemporaryDirectory() as folder:
            empty = Path(folder, "owner-approval-files.txt")
            empty.write_text("# nothing\n\n", encoding="utf-8")
            with self.assertRaises(ValueError):
                load_patterns(empty)


class DecideTest(unittest.TestCase):
    def decide_with(self, pages):
        with unittest.mock.patch.object(pr_checks, "_pages", pages):
            return decide("o/r", 7, None)

    def test_a_workflow_change_needs_approval_and_names_the_file(self):
        needed, why = self.decide_with(lambda url, token, limit=10: changed("app/a.kt", ".github/workflows/ci.yml"))
        self.assertTrue(needed)
        self.assertIn(".github/workflows/ci.yml", why)

    def test_ordinary_changes_do_not(self):
        needed, _ = self.decide_with(lambda url, token, limit=10: changed("app/a.kt", "docs/b.md"))
        self.assertFalse(needed)

    def test_moving_a_check_away_counts_by_its_old_path(self):
        moved = [{"filename": "attic/ci.yml", "previous_filename": ".github/workflows/ci.yml"}]
        needed, _ = self.decide_with(lambda url, token, limit=10: moved)
        self.assertTrue(needed)

    def test_when_github_cannot_be_read_approval_is_needed(self):
        def broken(url, token, limit=10):
            raise urllib.error.HTTPError(url, 503, "Service Unavailable", {}, None)

        for failure in (broken, lambda url, token, limit=10: [{"no": "filename"}]):
            needed, why = self.decide_with(failure)
            self.assertTrue(needed)
            self.assertIn("could not be read", why)

    def test_a_missing_pattern_file_asks_for_approval(self):
        with unittest.mock.patch.object(owner_approval, "PATTERNS", Path("nowhere/owner-approval-files.txt")):
            needed, _ = self.decide_with(lambda url, token, limit=10: changed("app/a.kt"))
        self.assertTrue(needed)

    def test_more_files_than_github_lists_needs_approval(self):
        many = changed(*[f"app/f{n}.kt" for n in range(owner_approval.MOST_FILES)])
        needed, _ = self.decide_with(lambda url, token, limit=10: many)
        self.assertTrue(needed)


class MainTest(unittest.TestCase):
    def run_main(self, files):
        with tempfile.TemporaryDirectory() as folder:
            output = Path(folder, "out")
            env = {"GITHUB_OUTPUT": str(output), "GITHUB_REPOSITORY": "o/r"}
            with unittest.mock.patch.object(pr_checks, "_pages", lambda url, token, limit=10: files), \
                    unittest.mock.patch.dict(os.environ, env, clear=True), \
                    unittest.mock.patch("sys.argv", ["owner_approval.py", "--pr", "7"]), \
                    contextlib.redirect_stdout(io.StringIO()):
                code = owner_approval.main()
            return code, output.read_text(encoding="utf-8")

    def test_the_answer_reaches_the_workflow(self):
        self.assertEqual(self.run_main(changed("tools/gate.ps1")), (0, "needed=true\n"))
        self.assertEqual(self.run_main(changed("app/a.kt")), (0, "needed=false\n"))


class WorkflowTest(unittest.TestCase):
    """The workflow is the gate, so its safety properties are pinned here."""

    text = (ROOT / ".github/workflows/owner-approval.yml").read_text(encoding="utf-8")

    def test_it_runs_from_the_base_branch_and_never_checks_out_the_pull_request(self):
        self.assertIn("pull_request_target:", self.text)
        self.assertNotIn("pull_request:", self.text.replace("pull_request_target:", ""))
        self.assertNotIn("head.sha", self.text)
        self.assertNotIn("head.ref", self.text)
        self.assertNotIn("refs/pull", self.text)

    def test_the_wait_uses_the_environment_and_the_verdict_always_reports(self):
        self.assertIn("environment: owner-approval", self.text)
        self.assertIn("if: always()", self.text)

    def test_a_change_of_base_branch_is_checked_again_and_no_event_skips_the_jobs(self):
        self.assertRegex(self.text, r"types: \[[^\]]*\bedited\b")
        # A job skipped by `if` counts as a passed check. Only the wait may be conditional, and the verdict rejects
        # a skipped wait unless nothing needed approval.
        conditions = [line.strip() for line in self.text.splitlines() if line.strip().startswith("if:")]
        self.assertEqual(conditions, ["if: needs.sensitive-files.outputs.needed == 'true'", "if: always()"])

    def test_agents_md_names_the_rule_and_every_pattern(self):
        agents = (ROOT / "AGENTS.md").read_text(encoding="utf-8")
        self.assertIn("owner-approval", agents)
        for pattern in load_patterns():
            self.assertIn(pattern.rstrip("*"), agents, pattern)


if __name__ == "__main__":
    unittest.main()

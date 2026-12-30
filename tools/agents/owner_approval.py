#!/usr/bin/env python3
"""Says whether a pull request changes a file that needs the owner's approval (tools/agents/owner-approval-files.txt).

Run by .github/workflows/owner-approval.yml from the base branch, never from the pull request, so a pull request
cannot edit its own gate away. It reads only the list of changed files. When it cannot tell, it answers "needed": a
gate that passes on an error is no gate. Standard library only.

    GITHUB_TOKEN=... python3 tools/agents/owner_approval.py --repo TejuBoricha/Aptura --pr 4
"""

from __future__ import annotations

import argparse
import fnmatch
import json
import os
import urllib.error
from pathlib import Path

import pr_checks

PATTERNS = Path(__file__).with_name("owner-approval-files.txt")
# GitHub lists at most 3,000 files of a pull request. At that size nobody can say what is in it.
MOST_FILES = 3000


def load_patterns(path: Path = PATTERNS) -> list[str]:
    patterns = pr_checks.load_hot_patterns(path)
    if not patterns:
        raise ValueError(f"{path.name} lists no files, which would switch the owner's approval off")
    return patterns


def needing_approval(paths: list[str], patterns: list[str]) -> list[str]:
    return sorted({path for path in paths if any(fnmatch.fnmatchcase(path, pattern) for pattern in patterns)})


def changed_paths(repo: str, number: int, token: str | None) -> list[str]:
    paths: list[str] = []
    for changed in pr_checks._pages(f"{pr_checks.API}/repos/{repo}/pulls/{number}/files", token, limit=30):
        paths.append(changed["filename"])
        if changed.get("previous_filename"):  # Moving a workflow away changes the old path too.
            paths.append(changed["previous_filename"])
    return paths


def decide(repo: str, number: int, token: str | None) -> tuple[bool, str]:
    """(approval needed, why). Every failure to find out counts as needed."""
    try:
        paths = changed_paths(repo, number, token)
        found = needing_approval(paths, load_patterns(PATTERNS))
    except (urllib.error.URLError, TimeoutError, OSError, ValueError, KeyError) as error:
        return True, f"The changed files could not be read ({error}), so the owner's approval is asked for."
    if len(paths) >= MOST_FILES:
        return True, "This pull request changes more files than GitHub lists, so the owner's approval is asked for."
    if found:
        shown = ", ".join(found[:10]) + (" and more" if len(found) > 10 else "")
        return True, f"Needs the owner's approval because it changes: {shown}."
    return False, "No file here needs the owner's approval."


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--repo", default=os.environ.get("GITHUB_REPOSITORY"))
    parser.add_argument("--pr", type=int)
    args = parser.parse_args()
    number = args.pr
    if number is None and os.environ.get("GITHUB_EVENT_PATH"):
        with open(os.environ["GITHUB_EVENT_PATH"], encoding="utf-8") as handle:
            number = json.load(handle).get("pull_request", {}).get("number")
    if not (args.repo and number):
        print("::error::Need --repo and --pr, or a pull request event.")
        return 2
    needed, why = decide(args.repo, number, os.environ.get("GITHUB_TOKEN") or os.environ.get("GH_TOKEN"))
    print(f"::{'warning' if needed else 'notice'}::{why}")
    for target in ("GITHUB_OUTPUT", "GITHUB_STEP_SUMMARY"):
        if os.environ.get(target):
            with open(os.environ[target], "a", encoding="utf-8") as handle:
                handle.write(f"needed={'true' if needed else 'false'}\n" if target == "GITHUB_OUTPUT" else f"{why}\n")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

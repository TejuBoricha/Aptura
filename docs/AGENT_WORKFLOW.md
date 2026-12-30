# Agent Workflow

Lightweight engineering workflow for Aptura. Hard product and verification rules live in [AGENTS.md](../AGENTS.md).

## 1. Pick up a task

- Work from an explicit request in your session or an issue labelled `agent-ready`.
- Claim `agent-ready` issues with label `claimed:<tool>` and comment `claim: <tool> (<model>)`.
- Check open PRs (`gh pr list`) before editing any file in `tools/agents/hot-files.txt`.

## 2. Branch, commits, and PRs

- Branch name: `agent/<tool>/<issue>-<slug>`. Never commit directly to `main`.
- End every AI-assisted commit with `Assisted-by: <Tool> (<model>)` (and `Refs: #<issue>` when linked to an issue). Human-written commits end with `Human-authored: yes`.
- Open a PR using [the PR template](../.github/pull_request_template.md). Keep `## Handoff` current while a PR is draft or in progress; set `Next: none` once ready.
- Before pushing after changing build tasks, CI workflows, permissions, or state docs, run `rg` across `docs/` and `.agents/` to keep cross-references consistent in one pass.

## 3. Automatic checks (`tools/agents/pr_checks.py`)

CI (`verify`) and `.github/workflows/agent-checks.yml` automatically block PRs that:

- contain commits without `Assisted-by:` / `Human-authored: yes` attribution (Dependabot/bot commits are exempt);
- modify a file in `tools/agents/hot-files.txt` that an older open PR already touches;
- duplicate an older open PR working on the same issue.

Test locally at any time with:

```powershell
python -m unittest discover -s tools/agents
```

## 4. Verification & merge

- Run `.\tools\gate.ps1` before every push.
- Prove failure paths as well as happy paths on checks, invariants, and error handling (`"Prove it fails when it should"`).
- Security, privacy invariants, and Room migrations are gated by automated checks (`MergedManifestInvariantsTest`, `DependencyInvariantsTest`, `PlatformInvariantsTest`, `verifyReleaseApk`, `verifyReleaseBundle`, `ApturaDatabaseSchemaValidationTest`, `check_no_secret_files.py`); run a second-model review only if explicitly requested by the owner.
- Once `verify`, `connected` and `owner-approval` pass on the current head, rebase-merge with `--match-head-commit` and delete the branch.

## 5. Owner approval for changes to the checks

Agents merge on green checks, so a PR that changes the checks themselves needs one more pair of eyes. It is the only
place where the owner has to act on a PR.

- **Which PRs:** those that change a path in `tools/agents/owner-approval-files.txt`: `.github/`, `tools/` and the
  invariant tests in `app/src/test/java/org/aptura/player/core/invariants/`. Other tests and `app/build.gradle.kts`
  (with `verifyReleaseApk`) are not held.
- **What happens:** `.github/workflows/owner-approval.yml` runs `tools/agents/owner_approval.py` from `main`, never
  from the PR. For such a PR the job `wait-for-owner` pauses in the `owner-approval` environment and the required
  `owner-approval` check stays pending. For every other PR the check passes in a few seconds.
- **What the owner does:** open the PR, press **Review deployments** on the waiting check, tick `owner-approval` and
  approve. The GitHub phone app offers the same. A later push to the PR asks again, and so does an edit of its title,
  description or base branch.
- **What an agent does:** say once which PR waits and why, then wait. Never approve it, and never change the
  environment or the ruleset.
- **Setup, once, in the repository settings:** Environments, `owner-approval`, required reviewers: the owner, with
  "Prevent self-review" off (every agent opens PRs from the owner's account, so with it on nobody could approve). In
  the ruleset of `main`, `owner-approval` is a required status check.
- **What it does not do:** it guards against mistakes, not against someone signed in as the owner, and not against a
  PR that adds its own job named `owner-approval` to another workflow. If the changed files cannot be read, it asks
  for approval instead of passing. A PR that was open before the check became required shows no result until its
  next push.

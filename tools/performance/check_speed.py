#!/usr/bin/env python3
"""Compare a run of :macrobenchmark with the limits and with the last recorded run (launch audit IMP-08).

    python3 tools/performance/check_speed.py RESULTS --kind phone|emulator [--record NAME]

RESULTS is a benchmarkData.json, or a folder that holds one (Gradle writes them under
macrobenchmark/build/outputs/connected_android_test_additional_output/).

budgets.json holds a limit per measurement: going over it fails. recorded.json holds the numbers of the last recorded
run of the same kind: being more than 10% slower is flagged. --record NAME writes this run there, for a release.
An emulator's numbers say nothing about a phone, so the two kinds are never compared with each other.

Exit code 0: within the limits, nothing slower. 1: over a limit or more than 10% slower. 2: could not judge (no results,
or a measurement with a limit is missing). A run that measured nothing must not pass.
"""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
SLOWER = 0.10
OK, TOO_SLOW, CANNOT_JUDGE = 0, 1, 2
# Lower is better for every one of these. Counts of frames and the like are not speed.
KEPT = ("Ms",)


def measurements(data: dict) -> dict[str, float]:
    """{"coldStart/timeToInitialDisplayMs/median": 612.3, ...} from one benchmarkData.json."""
    found: dict[str, float] = {}
    for benchmark in data.get("benchmarks", []):
        for group in ("metrics", "sampledMetrics"):
            for metric, values in benchmark.get(group, {}).items():
                if not metric.endswith(KEPT):
                    continue
                for statistic in ("median", "P50", "P90"):
                    if statistic in values:
                        found[f"{benchmark['name']}/{metric}/{statistic}"] = float(values[statistic])
    return found


def judge(now: dict[str, float], limits: dict[str, float], before: dict[str, float]) -> tuple[int, list[str]]:
    if not now:
        return CANNOT_JUDGE, ["no measurement in the results"]
    missing = sorted((set(limits) | set(before)) - set(now))
    if missing:
        return CANNOT_JUDGE, [f"not measured: {key}" for key in missing]
    problems = [f"over the limit: {key} is {now[key]:.1f}, the limit is {limit}" for key, limit in sorted(limits.items()) if now[key] > limit]
    for key, old in sorted(before.items()):
        if old > 0 and now[key] > old * (1 + SLOWER):
            problems.append(f"slower than recorded: {key} was {old:.1f}, is {now[key]:.1f} (+{(now[key] / old - 1) * 100:.0f}%)")
    return (TOO_SLOW, problems) if problems else (OK, [])


def read_results(path: Path) -> dict[str, float]:
    files = [path] if path.is_file() else sorted(path.rglob("*benchmarkData.json"))
    found: dict[str, float] = {}
    for file in files:
        found.update(measurements(json.loads(file.read_text(encoding="utf-8"))))
    return found


def main(argv: list[str] | None = None, folder: Path = HERE) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("results", type=Path)
    parser.add_argument("--kind", choices=("phone", "emulator"), required=True)
    parser.add_argument("--record", metavar="NAME")
    args = parser.parse_args(argv)
    try:
        now = read_results(args.results)
        limits = json.loads((folder / "budgets.json").read_text(encoding="utf-8"))[args.kind]
        recorded = json.loads((folder / "recorded.json").read_text(encoding="utf-8"))
        before = recorded.get(args.kind, {}).get("measurements", {})
    except (OSError, ValueError, KeyError, TypeError) as error:
        print(f"could not read the numbers: {error!r}")
        return CANNOT_JUDGE

    for key, value in sorted(now.items()):
        print(f"{key}: {value:.1f}" + (f" (recorded {before[key]:.1f})" if key in before else ""))
    code, problems = judge(now, limits, before)
    for problem in problems:
        print(f"!! {problem}")
    if not before:
        print(f"nothing recorded yet for {args.kind}, so only the limits were checked")
    if args.record and code != CANNOT_JUDGE:
        recorded[args.kind] = {"run": args.record, "measurements": dict(sorted(now.items()))}
        (folder / "recorded.json").write_text(json.dumps(recorded, indent=2) + "\n", encoding="utf-8")
        print(f"recorded as {args.record}")
    return code


if __name__ == "__main__":
    sys.exit(main())

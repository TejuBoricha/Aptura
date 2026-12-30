"""The check must fail when it should: over a limit, 10% slower, and when nothing was measured."""

import contextlib
import io
import json
import tempfile
import unittest
from pathlib import Path

import check_speed as speed

COLD = "coldStart/timeToInitialDisplayMs/median"


def data(cold: float) -> dict:
    return {
        "benchmarks": [
            {"name": "coldStart", "metrics": {"timeToInitialDisplayMs": {"minimum": 1, "median": cold}, "frameCount": {"median": 9}}},
            {"name": "scrollLibrary", "sampledMetrics": {"frameDurationCpuMs": {"P50": 5.0, "P90": 9.0, "P99": 40.0}}},
        ]
    }


class Judge(unittest.TestCase):
    def test_reads_times_and_leaves_counts_out(self):
        self.assertEqual(
            {COLD: 600.0, "scrollLibrary/frameDurationCpuMs/P50": 5.0, "scrollLibrary/frameDurationCpuMs/P90": 9.0},
            speed.measurements(data(600)),
        )

    def test_within_the_limit_and_not_slower_passes(self):
        self.assertEqual((speed.OK, []), speed.judge({COLD: 660}, {COLD: 1000}, {COLD: 600}))

    def test_over_the_limit_fails(self):
        self.assertEqual(speed.TOO_SLOW, speed.judge({COLD: 1001}, {COLD: 1000}, {})[0])

    def test_more_than_ten_percent_slower_fails(self):
        code, problems = speed.judge({COLD: 661}, {COLD: 1000}, {COLD: 600})
        self.assertEqual(speed.TOO_SLOW, code)
        self.assertIn("+10%", problems[0])

    def test_nothing_measured_is_not_a_pass(self):
        self.assertEqual(speed.CANNOT_JUDGE, speed.judge({}, {}, {})[0])
        self.assertEqual(speed.CANNOT_JUDGE, speed.judge({"other": 1}, {COLD: 1000}, {})[0])
        self.assertEqual(speed.CANNOT_JUDGE, speed.judge({"other": 1}, {}, {COLD: 600})[0])


class Command(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.folder = Path(temporary.name)
        (self.folder / "budgets.json").write_text(json.dumps({"phone": {COLD: 1000}, "emulator": {}}))
        (self.folder / "recorded.json").write_text("{}")

    def run_with(self, cold: float, *more: str) -> int:
        results = self.folder / "out" / "x-benchmarkData.json"
        results.parent.mkdir(exist_ok=True)
        results.write_text(json.dumps(data(cold)))
        with contextlib.redirect_stdout(io.StringIO()):
            return speed.main([str(results.parent), "--kind", "phone", *more], self.folder)

    def test_a_recorded_run_is_what_the_next_one_is_compared_with(self):
        self.assertEqual(speed.OK, self.run_with(600, "--record", "1.0.0"))
        self.assertEqual(speed.OK, self.run_with(650))
        self.assertEqual(speed.TOO_SLOW, self.run_with(700))

    def test_an_empty_folder_or_a_broken_file_is_not_a_pass(self):
        with contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(speed.CANNOT_JUDGE, speed.main([str(self.folder / "none"), "--kind", "phone"], self.folder))
            broken = self.folder / "benchmarkData.json"
            broken.write_text("{")
            self.assertEqual(speed.CANNOT_JUDGE, speed.main([str(broken), "--kind", "phone"], self.folder))

    def test_the_committed_files_can_be_read(self):
        budgets = json.loads((speed.HERE / "budgets.json").read_text())
        self.assertEqual({"phone", "emulator"}, set(budgets))
        json.loads((speed.HERE / "recorded.json").read_text())


if __name__ == "__main__":
    unittest.main()

# SPDX-License-Identifier: GPL-3.0-or-later

import os
import subprocess
import tempfile
import unittest
from pathlib import Path


SCRIPT = Path(__file__).with_name("app-drag.sh")
HOST_LOG = """gpu-host: the display: 999 frames to the app in 1.00 s (...)
gpu-host: the display: 60 frames to the app in 1.00 s (...)
gpu-host: the display: 180 frames to the app in 2.00 s (...)
"""
START = "8333333\n1 1000000000 1\n2 9223372036854775807 1\n"
END = """16666667
1 1000000000 1
3 1020000000 -1
2 1010000000 1
2 1010000000 1
4 1040000000 1
5 1070000000 1
6 9223372036854775807 1
"""

# Run the actual adb shell payload on the host with deterministic Android tools.
MOCK = """#!/bin/sh
set -eu
phase=start
[ ! -f "$DRAG_FIXTURE/swipes" ] || phase=end
case $(basename "$0") in
    adb)
        [ "$1 $2 $3 $4" = "shell -T sh -s" ]
        shift 2
        exec "$@"
        ;;
    wm)
        [ "$1" = "size" ]
        echo 'Physical size: 1000x2000'
        ;;
    dumpsys)
        case "$*" in
            battery) cat "$DRAG_FIXTURE/battery-$phase" ;;
            'SurfaceFlinger --list') cat "$DRAG_FIXTURE/layers" ;;
            'SurfaceFlinger --latency iDroid panel#7') cat "$DRAG_FIXTURE/latency-$phase" ;;
            window) cat "$DRAG_FIXTURE/window" ;;
            *) exit 9 ;;
        esac
        ;;
    run-as)
        [ "$1" = dev.idroid.panel ]
        [ -f "$DRAG_FIXTURE/host" ]
        case "$2 $3 $4 $5" in
            'stat -c %s files/gpu-host.log') echo 456 ;;
            'tail -c +457 files/gpu-host.log') cat "$DRAG_FIXTURE/host" ;;
            *) exit 9 ;;
        esac
        ;;
    input)
        [ "$1" = swipe ]
        echo "$2 $3 $4 $5 $6" >> "$DRAG_FIXTURE/swipes"
        ;;
esac
"""


class AppDragTest(unittest.TestCase):
    def run_drag(self, *args, host=HOST_LOG, start=START, end=END,
                 layers="other layer\niDroid panel#7\n", end_temp="  temperature: 407\n",
                 window="mCurrentFocus=Window{42 dev.idroid.panel/.MainActivity}\n"):
        with tempfile.TemporaryDirectory() as tmp:
            fixture = Path(tmp)
            mock = fixture / "mock"
            mock.write_text(MOCK)
            mock.chmod(0o755)
            for tool in ("adb", "wm", "dumpsys", "run-as", "input"):
                (fixture / tool).symlink_to(mock)
            for name, contents in {
                "host": host, "latency-start": start, "latency-end": end, "layers": layers,
                "window": window, "battery-start": "  temperature: 385\n", "battery-end": end_temp,
            }.items():
                if contents is not None:
                    (fixture / name).write_text(contents)
            env = dict(os.environ, DRAG_FIXTURE=tmp, PATH=f"{tmp}{os.pathsep}{os.environ['PATH']}")
            result = subprocess.run(["bash", str(SCRIPT), *args], env=env, capture_output=True,
                                    text=True, timeout=10)
            swipes = fixture / "swipes"
            return result, swipes.read_text().splitlines() if swipes.exists() else []

    def test_reports_two_independent_rates_and_changed_conditions(self):
        result, swipes = self.run_drag()
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(swipes, ["820 1160 180 1160 850", "180 1160 820 1160 850"] * 6)
        self.assertIn("Battery temperature at start: 38.5 C", result.stdout)
        self.assertIn("Battery temperature at end: 40.7 C", result.stdout)
        self.assertIn("reported refresh at start: 120.00 Hz (8.333 ms)", result.stdout)
        self.assertIn("reported refresh at end: 60.00 Hz (16.667 ms)", result.stdout)
        self.assertIn("Refresh changed between snapshots", result.stdout)
        self.assertIn("240 frames in 3.00 s, 80.0 FPS delivered to the app", result.stdout)
        self.assertIn("last 3 gaps: 50.0 FPS presented, median 20.0 ms, p95 30.0 ms", result.stdout)

    def test_presentations_remain_available_without_a_debuggable_app(self):
        result, swipes = self.run_drag("widgets", host=None, end_temp="")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(swipes, ["180 1160 820 1160 850", "820 1160 180 1160 850"] * 6)
        self.assertIn("GPU host delivery rate unavailable", result.stdout)
        self.assertIn("Battery temperature at end: unavailable", result.stdout)
        self.assertIn("SurfaceFlinger last 3 gaps", result.stdout)

    def test_host_measurement_survives_missing_panel(self):
        result, _ = self.run_drag(layers="")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("reported refresh at start: unavailable", result.stdout)
        self.assertIn("reported refresh at end: unavailable", result.stdout)
        self.assertIn("presentation rate unavailable (no valid starting timestamps)", result.stdout)
        self.assertIn("80.0 FPS delivered to the app", result.stdout)

    def test_missing_baseline_never_counts_existing_presentations(self):
        result, _ = self.run_drag(start="Error: no snapshot\n", host=None)
        self.assertEqual(result.returncode, 1)
        self.assertIn("presentation rate unavailable (no valid starting timestamps)", result.stdout)
        self.assertNotIn("SurfaceFlinger last", result.stdout)

    def test_empty_and_unsignalled_slots_do_not_supply_a_baseline(self):
        start = "8333333\n0 0 0\n1 9223372036854775807 1\n2 18446744073709551615 2\n"
        result, _ = self.run_drag(start=start, host=None)
        self.assertEqual(result.returncode, 1)
        self.assertIn("reported refresh at start: 120.00 Hz", result.stdout)
        self.assertIn("presentation rate unavailable (no valid starting timestamps)", result.stdout)
        self.assertNotIn("SurfaceFlinger last", result.stdout)

    def test_stale_timestamps_and_bad_log_interval_do_not_make_a_rate(self):
        result, _ = self.run_drag(end=START, host=HOST_LOG.replace("2.00", "0.00"))
        self.assertEqual(result.returncode, 1)
        self.assertIn("presentation rate unavailable (too few new timestamps)", result.stdout)
        self.assertIn("GPU host delivery rate unavailable", result.stdout)
        self.assertNotIn("Refresh changed", result.stdout)

    def test_losing_focus_is_still_an_error(self):
        result, swipes = self.run_drag(window="mCurrentFocus=com.other.app/.MainActivity\n")
        self.assertEqual(result.returncode, 1)
        self.assertIn("iDroid lost focus", result.stderr)
        self.assertEqual(swipes, [])

    def test_invalid_target_is_rejected_without_adb(self):
        result, swipes = self.run_drag("unknown")
        self.assertEqual(result.returncode, 2)
        self.assertIn("[home|widgets]", result.stderr)
        self.assertEqual(swipes, [])


if __name__ == "__main__":
    unittest.main()

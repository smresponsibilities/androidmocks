"""The hosted guest must restore its original IME preference even on gate failure."""
import os
import subprocess
import tempfile
import unittest
from pathlib import Path


class StudioGuestKeyboardTest(unittest.TestCase):
    def run_guest(self, prior: str, suite_result: int, reject_change: bool = False):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            state = root / "state"
            state.write_text(prior)
            fake = root / "adb"
            fake.write_text(
                """#!/usr/bin/env bash
set -eu
[[ "$1 $2 $3 $4 $6 $7" == "-s emulator-5554 shell settings secure show_ime_with_hard_keyboard" ]]
case "$5" in
  get) cat "$STATE"; printf '\r\n' ;;
  put) if [[ "$8" == 1 && "$REJECT_CHANGE" == true ]]; then exit 1; fi
       printf '%s' "$8" > "$STATE" ;;
  delete) printf 'null' > "$STATE" ;;
  *) exit 3 ;;
esac
"""
            )
            fake.chmod(0o755)
            receipt = root / "receipt"
            env = dict(os.environ, PATH=f"{root}:{os.environ['PATH']}", STATE=str(state),
                       RECEIPT=str(receipt), SUITE_RESULT=str(suite_result),
                       REJECT_CHANGE=str(reject_change).lower())
            result = subprocess.run(
                ["bash", "-c", """
source scripts/studio_guest_keyboard.sh
suite() { [[ $(cat "$STATE") == 1 ]] || return 42; echo "suite ran"; return "$SUITE_RESULT"; }
with_studio_guest_keyboard emulator-5554 "$RECEIPT" suite
"""],
                env=env, text=True, capture_output=True, check=False,
            )
            return result.returncode, result.stdout, state.read_text(), receipt.read_text()

    def test_restores_both_inherited_and_explicit_settings(self):
        for prior in ("null", "0", "1"):
            with self.subTest(prior=prior):
                self.assertEqual((0, "suite ran\n", prior, f"before={prior}\nduring=1\nrestored={prior}\n"),
                                 self.run_guest(prior, 0))

    def test_suites_fail_honestly_and_unconfigured_guest_never_runs_the_suite(self):
        self.assertEqual((7, "suite ran\n", "0", "before=0\nduring=1\nrestored=0\n"), self.run_guest("0", 7))
        self.assertEqual((1, "", "0", "before=0\nrestored=0\n"), self.run_guest("0", 0, reject_change=True))

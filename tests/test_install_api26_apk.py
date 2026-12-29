import os
from pathlib import Path
import subprocess
import tempfile
import unittest


class OreoInstallTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.repo = Path(__file__).resolve().parents[1]
        self.root = Path(folder.name)
        self.trace = self.root / "trace.txt"
        self.apk = self.root / "exact candidate.apk"
        self.apk.write_bytes(b"disposable fixture")
        self.evidence = self.root / "evidence.txt"
        adb = self.root / "adb"
        adb.write_text(
            """#!/usr/bin/env bash
set -euo pipefail
printf 'adb' >> "$TRACE"
printf '|%s' "$@" >> "$TRACE"
printf '\n' >> "$TRACE"
shift 2
case "$1 $2" in
  'shell getprop') printf '%s\r\n' "${GUEST_API:-26}" ;;
  'install --no-streaming')
    case "${FAULT:-}" in
      timeout) exit 124 ;;
      denial) printf 'Failure [INSTALL_FAILED_INVALID_APK]\n'; exit 1 ;;
      no-ack) echo 'Performing Push Install' ;;
      double) printf 'Success\nSuccess\n' ;;
      mixed) printf 'Success\nFailure [INVALID]\n' ;;
      *) printf 'Performing Push Install\nSuccess\r\n' ;;
    esac ;;
  'shell pm')
    case "${FAULT:-}" in
      no-path) true ;;
      split) printf 'package:/data/app/sample/base.apk\npackage:/data/app/sample/split.apk\n' ;;
      *) printf 'package:/data/app/%s-staged/base.apk\r\n' "$4" ;;
    esac ;;
  *) exit 77 ;;
esac
"""
        )
        adb.chmod(0o755)
        timeout = self.root / "timeout"
        timeout.write_text(
            """#!/usr/bin/env bash
set -euo pipefail
printf 'timeout|%s|%s|%s\n' "$1" "$2" "$3" >> "$TRACE"
shift 3
exec "$@"
"""
        )
        timeout.chmod(0o755)

    def run_gate(self, role="app", serial="emulator-5554", **faults):
        return subprocess.run(
            ["bash", "scripts/install_api26_apk.sh", serial, str(self.apk), role, str(self.evidence)],
            cwd=self.repo,
            env={**os.environ, "PATH": f"{self.root}:{os.environ['PATH']}", "TRACE": str(self.trace), **faults},
            text=True, capture_output=True, timeout=8,
        )

    def test_oreo_uses_one_explicit_push_install_and_checks_the_package(self):
        for role, package in [("app", "com.androidmocks.app"), ("instrumentation", "com.androidmocks.app.test")]:
            with self.subTest(role=role):
                self.trace.unlink(missing_ok=True)
                result = self.run_gate(role)
                self.assertEqual(0, result.returncode, result.stdout + result.stderr)
                lines = self.trace.read_text().splitlines()
                self.assertIn("timeout|-k|5s|120s", lines)
                install = [line for line in lines if "|install|" in line]
                optional = "|-t" if role == "instrumentation" else ""
                self.assertEqual([f"adb|-s|emulator-5554|install|--no-streaming{optional}|{self.apk}"], install)
                self.assertIn(f"adb|-s|emulator-5554|shell|pm|path|{package}", lines)
                self.assertIn(f"installedPackageVerified={package}", self.evidence.read_text())

    def test_archived_silent_124_is_not_success_or_retried_and_names_the_failed_stage(self):
        result = self.run_gate(FAULT="timeout")
        self.assertEqual(124, result.returncode)
        logs = self.evidence.read_text()
        self.assertIn("installMode=push installBudgetSeconds=120", logs)
        self.assertIn("adb push-install failed (exit 124)", logs)
        self.assertNotIn("installedPackageVerified=", logs)
        trace = self.trace.read_text()
        self.assertEqual(1, trace.count("|install|"))
        self.assertNotIn("|pm|path|", trace)

    def test_failure_missing_duplicate_or_contradictory_ack_and_wrong_readback_fail_closed(self):
        for fault in ("denial", "no-ack", "double", "mixed", "no-path", "split"):
            with self.subTest(fault=fault):
                self.assertNotEqual(0, self.run_gate(FAULT=fault).returncode)
                self.assertNotIn("installedPackageVerified=", self.evidence.read_text())

    def test_non_emulator_or_other_guest_cannot_reach_install(self):
        self.assertNotEqual(0, self.run_gate(serial="physical-device").returncode)
        self.assertFalse(self.trace.exists())
        self.assertNotEqual(0, self.run_gate(GUEST_API="36").returncode)
        self.assertNotIn("|install|", self.trace.read_text())


if __name__ == "__main__":
    unittest.main()

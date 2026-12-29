import os
from pathlib import Path
import subprocess
import tempfile
import unittest


ROOT = Path(__file__).resolve().parents[1]
VERIFY = ROOT / "scripts/verify_emulator_page_size.sh"
SCOPE = ROOT / "scripts/studio_page_size_scope.sh"
LINKER = "bionic.linker.16kb.app_compat.enabled"
PACKAGE_MANAGER = "pm.16kb.app_compat.disabled"
FAKE_ADB = """#!/usr/bin/env python3
import os
from pathlib import Path
import sys

args = sys.argv[1:]
with Path(os.environ["COMMAND_LOG"]).open("a") as stream:
    stream.write(" ".join(args) + "\\n")
assert args[:3] == ["-s", "emulator-5554", "shell"], args
match args[3:]:
    case ["getconf", "PAGE_SIZE"]:
        print(os.environ["PAGE_SIZE"] + "\\r")
    case ["getprop", "ro.boot.qemu"]:
        print(os.environ["IS_EMULATOR"])
    case ["cat", "/proc/meminfo"]:
        print(os.environ["MEMINFO"])
    case ["getprop", "bionic.linker.16kb.app_compat.enabled"]:
        print(os.environ["LINKER"])
    case ["getprop", "pm.16kb.app_compat.disabled"]:
        print(os.environ["PACKAGE_MANAGER"])
    case ["setprop", key, value]:
        assert (key, value) in {
            ("bionic.linker.16kb.app_compat.enabled", "false"),
            ("pm.16kb.app_compat.disabled", "true"),
        }
        if key == os.environ["DENIED"]:
            sys.exit(7)
    case _:
        raise AssertionError(args)
"""


class GuestPageSizeTests(unittest.TestCase):
    def check_guest(self, expected="16384", serial="emulator-5554", ram_mib="4096", **overrides):
        with tempfile.TemporaryDirectory() as tmp:
            directory = Path(tmp)
            adb = directory / "adb"
            adb.write_text(FAKE_ADB)
            adb.chmod(0o755)
            log = directory / "commands"
            env = {
                **os.environ,
                "PATH": f"{directory}:{os.environ['PATH']}",
                "COMMAND_LOG": str(log),
                "PAGE_SIZE": "16384",
                "IS_EMULATOR": "1",
                "MEMINFO": "MemTotal:        4075520 kB\nMemFree:          983072 kB",
                "LINKER": "false",
                "PACKAGE_MANAGER": "true",
                "DENIED": "",
                **overrides,
            }
            result = subprocess.run(
                ["bash", VERIFY, serial, expected, ram_mib],
                env=env, text=True, capture_output=True, timeout=5,
            )
            return result, log.read_text().splitlines() if log.exists() else []

    def test_16k_disables_and_rereads_before_admitting_guest(self):
        result, calls = self.check_guest()
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual([line.split("shell ", 1)[1] for line in calls], [
            "getconf PAGE_SIZE", "getprop ro.boot.qemu", "cat /proc/meminfo",
            f"setprop {LINKER} false", f"setprop {PACKAGE_MANAGER} true",
            f"getprop {LINKER}", f"getprop {PACKAGE_MANAGER}",
        ])
        self.assertIn("actualPageSizeBytes=16384", result.stdout)
        self.assertIn("allocatedGuestRamMiB=4096", result.stdout)
        self.assertIn("actualGuestMemTotalKiB=4075520", result.stdout)
        self.assertIn("linkerCompatibility=false", result.stdout)
        self.assertIn("packageManagerCompatibilityDisabled=true", result.stdout)

    def test_4k_is_pure_read_and_is_not_an_admissible_16k_substitute(self):
        result, calls = self.check_guest(expected="4096", PAGE_SIZE="4096")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(calls, ["-s emulator-5554 shell getconf PAGE_SIZE"])
        result, calls = self.check_guest(PAGE_SIZE="4096")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("Wrong guest page size", result.stderr)
        self.assertEqual(len(calls), 1)

    def test_never_mutates_nondisposable_or_unrecognized_device(self):
        result, calls = self.check_guest(serial="physical-adb-device")
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual(calls, [])
        result, calls = self.check_guest(IS_EMULATOR="0")
        self.assertNotEqual(result.returncode, 0)
        self.assertFalse(any("setprop" in call for call in calls))

    def test_backcompat_readback_or_write_failure_is_never_a_pass(self):
        for overrides in (
            {"LINKER": "true"}, {"LINKER": ""},
            {"PACKAGE_MANAGER": "false"}, {"PACKAGE_MANAGER": ""},
            {"DENIED": LINKER}, {"DENIED": PACKAGE_MANAGER},
        ):
            with self.subTest(**overrides):
                result, _ = self.check_guest(**overrides)
                self.assertNotEqual(result.returncode, 0)

    def test_unrecognized_page_size_never_connects(self):
        result, calls = self.check_guest(expected="8192")
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual(calls, [])

    def test_actual_guest_ram_must_match_4gib_budget_before_any_write(self):
        for options in (
            {"ram_mib": "2560"},
            {"MEMINFO": "MemTotal: 2532300 kB"},
            {"MEMINFO": "MemTotal: 3670015 kB"},
            {"MEMINFO": "MemTotal: 4194305 kB"},
            {"MEMINFO": "MemTotal: 4075520 bytes"},
            {"MEMINFO": "MemTotal: 4075520 kB\nMemTotal: 4075520 kB"},
            {"MEMINFO": "MemFree: 983072 kB"},
        ):
            with self.subTest(**options):
                result, calls = self.check_guest(**options)
                self.assertNotEqual(result.returncode, 0)
                self.assertFalse(any("setprop" in call for call in calls))
        for accepted in (3670016, 4194304):
            result, _ = self.check_guest(MEMINFO=f"MemTotal: {accepted} kB")
            self.assertEqual(result.returncode, 0, result.stderr)


class StudioPushScopeTests(unittest.TestCase):
    def git(self, *args):
        return subprocess.check_output(
            ["git", *args], cwd=self.repo, text=True, stderr=subprocess.PIPE,
        ).strip()

    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.repo = Path(temporary.name)
        self.git("init", "-q")
        self.git("config", "user.name", "Test")
        self.git("config", "user.email", "test@example.invalid")
        self.base = self.edit_and_commit("README.md", "baseline")

    def edit_and_commit(self, path, value):
        file = self.repo / path
        file.parent.mkdir(parents=True, exist_ok=True)
        file.write_text(value)
        self.git("add", path)
        self.git("commit", "-qm", "fixture")
        return self.git("rev-parse", "HEAD")

    def scope(self, previous):
        return subprocess.check_output(
            ["bash", SCOPE, previous], cwd=self.repo, text=True, stderr=subprocess.PIPE,
            timeout=10,
        ).strip()

    def test_docs_only_does_not_duplicate_the_normal_guest(self):
        self.edit_and_commit("README.md", "pure documentation")
        self.assertEqual(self.scope(self.base), "page_size=false")

    def test_entire_push_is_compared_including_earlier_native_edit(self):
        native = self.edit_and_commit("app/src/main/AndroidManifest.xml", "<fixture/>")
        self.edit_and_commit("README.md", "tip is only documentation")
        self.assertEqual(self.scope(native), "page_size=false")
        self.assertEqual(self.scope(self.base), "page_size=true")

    def test_workflow_and_unavailable_baselines_do_not_skip_test(self):
        self.edit_and_commit(".github/workflows/android.yml", "name: fixture")
        self.assertEqual(self.scope(self.base), "page_size=true")
        for unavailable in ("", "0" * 40, "1" * 40, "--option"):
            with self.subTest(previous=unavailable):
                self.assertEqual(self.scope(unavailable), "page_size=true")

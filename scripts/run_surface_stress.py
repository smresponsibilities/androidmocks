"""Explicit emulator-only runner for staged surface stress, preserving partial evidence."""
import argparse
import json
import re
import subprocess
import time
from pathlib import Path

from scripts.fixture_smoke import crashes
from scripts.verify_surface_stress import CYCLES, verify

PACKAGE = "com.androidmocks.app"
TEST_CLASS = PACKAGE + ".SurfaceLifecycleStressTest"
RUNNER = PACKAGE + ".test/androidx.test.runner.AndroidJUnitRunner"


def expected_samples():
    return [f"{kind}-{cycle}.txt" for cycle in range(1, CYCLES + 1)
            for kind in ("meta", "fd", "meminfo", "timing")] + ["completed.txt"]


def instrumentation_ok(log, returncode):
    return (returncode == 0
            and re.search(r"(?m)^OK \(1 test\)\s*$", log) is not None
            and re.search(r"(?m)^INSTRUMENTATION_CODE: -1\s*$", log) is not None
            and "FAILURES!!!" not in log)


def export_samples(directory, read, budget_seconds=180):
    directory.mkdir()
    deadline = time.monotonic() + budget_seconds
    errors = []
    for name in expected_samples():
        remaining = deadline - time.monotonic()
        if remaining <= 0:
            errors.append(f"Export budget exhausted before {name}")
            break
        try:
            data = read(name, min(8, remaining))
            if not data:
                raise ValueError("empty sample")
            (directory / name).write_bytes(data)
        except (OSError, ValueError, subprocess.SubprocessError) as exc:
            errors.append(f"{name}: {type(exc).__name__}")
    return errors


def adb(serial, args, timeout=15, check=True, **kwargs):
    return subprocess.run(["adb", "-s", serial, *args], timeout=timeout,
                          check=check, **kwargs)


def run(serial, output):
    if not re.fullmatch(r"emulator-[0-9]+", serial):
        raise ValueError("Explicit emulator serial required")
    output.mkdir(parents=True, exist_ok=False)

    def command(args, timeout=15):
        return adb(serial, args, timeout=timeout, stdout=subprocess.PIPE).stdout

    if command(["shell", "getprop", "ro.kernel.qemu"]).strip() != b"1":
        raise ValueError("Not an Android emulator")
    if command(["shell", "getprop", "sys.boot_completed"]).strip() != b"1":
        raise ValueError("Emulator not booted")
    for name, prop in (("fingerprint", "ro.build.fingerprint"), ("api", "ro.build.version.sdk")):
        value = command(["shell", "getprop", prop])
        if not value.strip():
            raise ValueError("Missing emulator property: " + prop)
        (output / (name + ".txt")).write_bytes(value)
    before = output / "crashes-before.txt"
    before.write_bytes(command(["logcat", "-b", "crash", "-d", "-v", "brief"]))
    crashes(before)
    adb(serial, ["shell", "run-as", PACKAGE, "rm", "-rf", "cache/surface-stress"])
    logpath = output / "instrumentation.txt"
    result = {"instrumentation_returncode": None, "errors": []}
    try:
        with logpath.open("wb") as stream:
            try:
                process = adb(serial, ["shell", "am", "instrument", "-w", "-r", "-e",
                                       "class", TEST_CLASS, RUNNER],
                              timeout=660, check=False, stdout=stream, stderr=subprocess.STDOUT)
                result["instrumentation_returncode"] = process.returncode
            except subprocess.TimeoutExpired:
                result["errors"].append("Instrumentation timeout")
                # Stop the timed-out target only on this dedicated emulator before exporting its cache.
                try:
                    adb(serial, ["shell", "am", "force-stop", PACKAGE], timeout=10)
                except (OSError, subprocess.SubprocessError):
                    result["errors"].append("Could not stop timed-out target")
    finally:
        def read(name, timeout):
            return command(["exec-out", "run-as", PACKAGE, "cat", "cache/surface-stress/" + name], timeout)
        result["errors"].extend(export_samples(output / "telemetry", read))
        try:
            after = output / "crashes-after.txt"
            after.write_bytes(command(["logcat", "-b", "crash", "-d", "-v", "brief"]))
            crashes(after)
        except (OSError, ValueError, subprocess.SubprocessError) as exc:
            result["errors"].append("Crash audit failed: " + type(exc).__name__)
        log = logpath.read_text(errors="replace") if logpath.exists() else ""
        if not instrumentation_ok(log, result["instrumentation_returncode"]):
            result["errors"].append("Instrumentation did not certify one completed test")
        if not result["errors"]:
            try:
                report = verify(output / "telemetry")
                (output / "surface-stress-report.json").write_text(
                    json.dumps(report, indent=2, allow_nan=False) + "\n")
                result["diagnostic_status"] = report["status"]
                if report["status"] != "within-proposed-limits":
                    result["errors"].append("Resource gate: " + report["status"])
            except (OSError, ValueError) as exc:
                result["errors"].append("Telemetry validation failed: " + str(exc))
        (output / "runner-status.json").write_text(json.dumps(result, indent=2) + "\n")
    return 1 if result["errors"] else 0


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--pilot-reviewed", action="store_true",
                        help="Explicitly acknowledge both short-pilot artifacts reviewed and residual growth resolved")
    args = parser.parse_args()
    if not args.pilot_reviewed:
        parser.error("Stress remains opt-in; review the short-pilot resource gate first")
    return run(args.serial, args.output)


if __name__ == "__main__":
    raise SystemExit(main())

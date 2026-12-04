"""Compare two verified diagnostic ZIPs without extracting arbitrary archive paths."""
import argparse
import hashlib
import json
import re
import tempfile
from collections import Counter
from pathlib import Path
from zipfile import ZipFile

from scripts.analyze_fd_classes import PHASES, analyze, compare

MAX_MEMBER_BYTES = 2 * 1024 * 1024
SHA256 = re.compile(r"[a-f0-9]{64}")


def load_archive(path, expected_sha):
    if not SHA256.fullmatch(expected_sha):
        raise ValueError("Expected a lowercase SHA-256 digest")
    with path.open("rb") as stream:
        actual = hashlib.file_digest(stream, "sha256").hexdigest()
        if actual != expected_sha:
            raise ValueError("Artifact SHA-256 mismatch")
        stream.seek(0)
        with ZipFile(stream) as archive, tempfile.TemporaryDirectory() as temp:
            counts = Counter(archive.namelist())

            def member(name):
                if counts[name] != 1:
                    raise ValueError(f"Expected exactly one archive member: {name}")
                info = archive.getinfo(name)
                if info.is_dir() or info.file_size > MAX_MEMBER_BYTES:
                    raise ValueError(f"Invalid evidence member: {name}")
                return archive.read(info).decode("utf-8")

            def required_text(name):
                value = member(name).strip()
                if not value:
                    raise ValueError(f"Empty evidence member: {name}")
                return value

            fixture = required_text("fixture-debug.txt")
            match = re.search(r"fixture SHA-256 ([a-f0-9]{64})$", fixture)
            if not match:
                raise ValueError("Missing fixture SHA-256")
            instrumentation = required_text("pixelcopy-instrumentation.txt")
            tests = sorted(set(re.findall(r"(?m)^INSTRUMENTATION_STATUS: test=(\w+)\s*$", instrumentation)))
            if len(tests) != 6 or not re.search(r"(?m)^OK \(6 tests\)\s*$", instrumentation):
                raise ValueError("Expected all six named instrumentation tests")
            if not re.search(r"(?m)^INSTRUMENTATION_CODE: -1\s*$", instrumentation):
                raise ValueError("Missing successful instrumentation result code")
            environment = {
                "fingerprint": required_text("fingerprint.txt"),
                "gpu_mode": required_text("gpu-mode.txt"),
                "emulator_version": required_text("emulator-version.txt").splitlines()[0],
                "host_packages": sorted(required_text("host-packages.txt").splitlines()),
                "fixture_sha256": match[1],
                "tests": tests,
            }
            directory = Path(temp)
            for cycle in range(1, 7):
                names = [f"meta-{cycle}.txt"]
                names += [f"{prefix}{kind}-{cycle}.txt"
                          for prefix in PHASES.values() for kind in ("fd", "meminfo")]
                for name in names:
                    (directory / name).write_text(member("telemetry/" + name), encoding="utf-8")
            return {"sha256": actual, "environment": environment, "fd_analysis": analyze(directory)}


def compare_archives(before, after, before_sha, after_sha):
    if before_sha == after_sha:
        raise ValueError("Baseline and candidate artifacts must be distinct")
    baseline = load_archive(before, before_sha)
    candidate = load_archive(after, after_sha)
    differences = [key for key, value in baseline["environment"].items()
                   if candidate["environment"][key] != value]
    if differences:
        raise ValueError("Comparison environment differs: " + ", ".join(differences))
    return {
        "scope": "matched recorded environment; descriptive six-cycle pilot, not leak certification",
        "baseline": baseline,
        "candidate": candidate,
        "comparison": compare(baseline["fd_analysis"], candidate["fd_analysis"]),
        "limitations": [
            "Verify source commits, selected dependency versions and identical workload externally.",
            "Host CPU, scheduling, driver internals and trial order are not controlled by this check.",
            "Missing GPU metrics, physical devices and full stress gates remain separate."
        ],
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("before", type=Path)
    parser.add_argument("after", type=Path)
    parser.add_argument("--before-sha256", required=True)
    parser.add_argument("--after-sha256", required=True)
    args = parser.parse_args()
    print(json.dumps(compare_archives(args.before, args.after, args.before_sha256, args.after_sha256),
                     indent=2, allow_nan=False))


if __name__ == "__main__":
    main()

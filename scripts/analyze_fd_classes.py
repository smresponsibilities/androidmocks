"""Describe FD class trends for the three-phase lifecycle pilot; never certify leaks."""
import argparse
import json
from pathlib import Path

from scripts.collect_fixture_telemetry import read_metadata
from scripts.parse_meminfo_slope import parse_meminfo, trend

CLASSES = ("sync_file", "other_anon_inode", "socket", "pipe", "device", "memfd", "file", "other", "vanished")
PHASES = {"collector": "control-", "activity": "activity-", "fixture": ""}


def read_histogram(path):
    counts = {}
    for line in path.read_text(encoding="utf-8").splitlines():
        parts = line.split(",")
        if len(parts) != 2:
            raise ValueError(f"Malformed descriptor row: {path}")
        label, count = parts
        if (label not in CLASSES or label in counts
                or not count.isascii() or not count.isdecimal() or int(count) <= 0):
            raise ValueError(f"Invalid descriptor class or count: {path}")
        counts[label] = int(count)
    if not counts or not any(key != "vanished" for key in counts):
        raise ValueError(f"No observed descriptors: {path}")
    return {key: counts.get(key, 0) for key in CLASSES}


def analyze(directory, start=2, end=6):
    if start < 1 or end - start < 4:
        raise ValueError("At least five post-warmup samples required")
    cycles = list(range(1, end + 1))
    metadata = [read_metadata(directory / f"meta-{cycle}.txt", cycle) for cycle in cycles]
    pids = {row["pid"] for row in metadata}
    if len(pids) != 1:
        raise ValueError("Mixed fixture process IDs")
    pid = pids.pop()
    reports = {}
    for phase, prefix in PHASES.items():
        samples = []
        for cycle in cycles:
            counts = read_histogram(directory / f"{prefix}fd-{cycle}.txt")
            raw = (directory / f"{prefix}meminfo-{cycle}.txt").read_text(encoding="utf-8")
            parse_meminfo(raw, pid)  # Fail if control or fixture observation refers to another PID.
            counts["observed_total"] = sum(counts[key] for key in CLASSES if key != "vanished")
            samples.append(counts)
        window = samples[start - 1:]
        reports[phase] = {
            "samples": samples,
            "metrics": {key: trend(cycles[start - 1:], [row[key] for row in window])
                        for key in (*CLASSES, "observed_total")},
        }
    differences = {}
    for key in (*CLASSES, "observed_total"):
        slopes = {phase: data["metrics"][key]["slope_per_cycle"] for phase, data in reports.items()}
        differences[key] = {"fixture_minus_activity": slopes["fixture"] - slopes["activity"],
                            "activity_minus_collector": slopes["activity"] - slopes["collector"]}
    return {"scope": "descriptive sequential controls, not causal attribution or leak clearance",
            "pid": pid, "cycles": cycles, "trend_start": start, "phases": reports,
            "slope_differences_per_cycle": differences,
            "limitations": ["vanished descriptors excluded from observed_total",
                            "sequential phases may have order effects",
                            "Activity control is not a matched SurfaceView",
                            "histogram and scalar FD counts are separate snapshots"]}


def compare(before, after):
    if (before["cycles"], before["trend_start"]) != (after["cycles"], after["trend_start"]):
        raise ValueError("Different observation windows")
    # PIDs need not match across separate installations. API/device matching is caller responsibility.
    return {"scope": "descriptive after-minus-before fitted slopes; match API/device externally",
            "phase_slope_changes": {
                phase: {key: after["phases"][phase]["metrics"][key]["slope_per_cycle"]
                        - before["phases"][phase]["metrics"][key]["slope_per_cycle"]
                        for key in (*CLASSES, "observed_total")}
                for phase in PHASES},
            "control_adjusted_change": {
                key: after["slope_differences_per_cycle"][key]["fixture_minus_activity"]
                - before["slope_differences_per_cycle"][key]["fixture_minus_activity"]
                for key in (*CLASSES, "observed_total")}}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path)
    parser.add_argument("--before", type=Path, help="Optional matching API baseline telemetry directory")
    parser.add_argument("--start", type=int, default=2)
    parser.add_argument("--end", type=int, default=6)
    args = parser.parse_args()
    result = analyze(args.directory, args.start, args.end)
    if args.before:
        result["comparison"] = compare(analyze(args.before, args.start, args.end), result)
    report = json.dumps(result, indent=2, allow_nan=False) + "\n"
    (args.directory / "fd-class-trends.json").write_text(report, encoding="utf-8")
    print(report, end="")


if __name__ == "__main__":
    main()

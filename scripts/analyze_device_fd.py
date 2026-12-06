"""Analyze only whitelisted device descriptor subtypes and four sequential controls."""
import argparse
import json
import re
from pathlib import Path

from scripts.analyze_fd_classes import read_histogram
from scripts.collect_fixture_telemetry import read_metadata
from scripts.parse_meminfo_slope import parse_meminfo, trend

SUBTYPES = ("standard_device", "binder", "ashmem", "dma_allocator", "gpu_device",
            "emulator_pipe", "emulator_address_space", "emulator_sync", "emulator_port",
            "graphics_device", "sync_device", "other_device")
PHASES = {"collector": "control-", "activity": "activity-", "surface": "surface-", "fixture": ""}


def device_counts(path, expected):
    values = {}
    for line in path.read_text(encoding="utf-8").splitlines():
        parts = line.split(",")
        if len(parts) != 2:
            raise ValueError("Malformed device histogram")
        key, value = parts
        if (key not in SUBTYPES or key in values or not value.isascii()
                or not value.isdecimal() or int(value) <= 0):
            raise ValueError("Invalid device subtype/count")
        values[key] = int(value)
    if sum(values.values()) != expected:
        raise ValueError("Device subtype sum differs from same-snapshot parent class")
    return {key: values.get(key, 0) for key in SUBTYPES}


def unknown_counts(path, expected):
    values = {}
    for line in path.read_text(encoding="utf-8").splitlines():
        parts = line.split(",")
        if len(parts) != 2:
            raise ValueError("Malformed anonymous group")
        key, value = parts
        if (not re.fullmatch(r"group_[1-9][0-9]*", key) or key in values
                or not value.isascii() or not value.isdecimal() or int(value) <= 0):
            raise ValueError("Invalid anonymous group")
        values[key] = int(value)
    if sum(values.values()) != expected:
        raise ValueError("Unknown group sum differs from subtype count")
    return values


def analyze(directory):
    pids = {read_metadata(directory / f"meta-{cycle}.txt", cycle)["pid"] for cycle in range(1, 7)}
    if len(pids) != 1:
        raise ValueError("Mixed process identities")
    pid = pids.pop()
    phases, unknown_phases = {}, {}
    for phase, prefix in PHASES.items():
        rows, unknown_rows = [], []
        for cycle in range(1, 7):
            hist = read_histogram(directory / f"{prefix}fd-{cycle}.txt")
            counts = device_counts(directory / f"{prefix}device-fd-{cycle}.txt", hist["device"])
            parse_meminfo((directory / f"{prefix}meminfo-{cycle}.txt").read_text(), pid)
            unknown_rows.append(unknown_counts(directory / f"{prefix}unknown-fd-{cycle}.txt", counts["other_device"]))
            counts["total_device"] = hist["device"]
            rows.append(counts)
        unknown_phases[phase] = unknown_rows
        phases[phase] = {"samples": rows, "trends": {
            key: trend(list(range(2, 7)), [row[key] for row in rows[1:]])
            for key in (*SUBTYPES, "total_device")}}
    tail = []
    for seconds in (5, 15, 30):
        hist = read_histogram(directory / f"tail-fd-{seconds}.txt")
        counts = device_counts(directory / f"tail-device-fd-{seconds}.txt", hist["device"])
        unknown = unknown_counts(directory / f"tail-unknown-fd-{seconds}.txt", counts["other_device"])
        parse_meminfo((directory / f"tail-meminfo-{seconds}.txt").read_text(), pid)
        raw = (directory / f"tail-time-{seconds}.txt").read_text().strip().split(",")
        if len(raw) != 3 or any(not v.isascii() or not v.isdecimal() for v in raw):
            raise ValueError("Invalid tail timing")
        requested, actual_ms, observed_pid = map(int, raw)
        if requested != seconds or actual_ms < seconds * 1000 or observed_pid != pid:
            raise ValueError("Tail timing or process mismatch")
        tail.append({"seconds": seconds, "elapsed_ms": actual_ms, "device": counts,
                     "unknown_groups": unknown, "total_fd": sum(v for k, v in hist.items() if k != "vanished")})
    keys = sorted({k for rows in unknown_phases.values() for row in rows for k in row})
    unknown_trends = {phase: {key: trend(list(range(2, 7)), [row.get(key, 0) for row in rows[1:]])
                              for key in keys} for phase, rows in unknown_phases.items()}
    return {"tail": tail, "unknown_groups": unknown_phases, "unknown_group_trends": unknown_trends,
            "scope": "sequential controls; Canvas SurfaceView is not an identical Filament buffer queue",
            "pid": pid, "phases": phases,
            "fixture_minus_surface_slopes": {
                key: phases["fixture"]["trends"][key]["slope_per_cycle"]
                - phases["surface"]["trends"][key]["slope_per_cycle"]
                for key in (*SUBTYPES, "total_device")}}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path)
    args = parser.parse_args()
    report = json.dumps(analyze(args.directory), indent=2, allow_nan=False) + "\n"
    (args.directory / "device-fd-trends.json").write_text(report)
    print(report, end="")


if __name__ == "__main__":
    main()

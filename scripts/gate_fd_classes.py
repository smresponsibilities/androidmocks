"""Evaluate class-specific lifecycle FD gates without exempting aggregate growth."""
import argparse
import json
from pathlib import Path

from scripts.analyze_fd_classes import read_histogram
from scripts.analyze_device_fd import analyze as analyze_devices
from scripts.parse_meminfo_slope import trend

# These are observed classes, not proof of which component owns a descriptor.
APP_CANDIDATES = ("file", "pipe", "socket", "memfd", "other_anon_inode", "other")
GPU_CANDIDATES = ("sync_file", "dma_allocator", "gpu_device")
EMULATOR_CANDIDATES = ("emulator_pipe", "emulator_address_space", "emulator_sync", "emulator_port")


def evaluate(samples, tail):
    if len(samples) < 5:
        raise ValueError("Five post-warmup observations required")
    keys = APP_CANDIDATES + GPU_CANDIDATES + EMULATOR_CANDIDATES
    if any(any(type(row.get(k)) is not int or row[k] < 0 for k in keys)
           for row in [*samples, tail]):
        raise ValueError("Incomplete or invalid classified FD observation")
    metrics, failures, unresolved = {}, [], []
    for key in keys:
        values = [row[key] for row in samples]
        result = trend(list(range(len(samples))), values)
        result["tail_delta"] = tail[key] - values[0]
        metrics[key] = result
        if key in APP_CANDIDATES:
            if result["slope_per_cycle"] > 0.2 + 1e-9 or result["tail_delta"] > 1:
                failures.append(key)
        elif key in GPU_CANDIDATES:
            if result["slope_per_cycle"] > 0.2 + 1e-9 and result["tail_delta"] > 0:
                failures.append(key)
        elif result["slope_per_cycle"] > 0.2 + 1e-9 or result["tail_delta"] > 1:
            unresolved.append(key)
    return {"metrics": metrics, "class_gate_failures": failures,
            "unresolved_emulator_classes": unresolved,
            "status": "failed" if failures else "unresolved-emulator-growth" if unresolved else "within-class-limits",
            "scope": "Class gate only; emulator transport attribution and aggregate/physical acceptance remain independent"}


def analyze(directory):
    device = analyze_devices(directory)  # validates all controls, timestamps and same PID
    rows = []
    for cycle in range(2, 7):
        raw = read_histogram(directory / f"fd-{cycle}.txt")
        rows.append({**raw, **device["phases"]["fixture"]["samples"][cycle-1]})
    tail = {**read_histogram(directory / "tail-fd-30.txt"), **device["tail"][-1]["device"]}
    return evaluate(rows, tail)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path)
    args = parser.parse_args()
    report = analyze(args.directory)
    print(json.dumps(report, indent=2, allow_nan=False))
    return 1 if report["class_gate_failures"] else 0


if __name__ == "__main__":
    raise SystemExit(main())

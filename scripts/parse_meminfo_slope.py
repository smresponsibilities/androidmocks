#!/usr/bin/env python3
"""Offline resource trend analysis; no hardware certification from synthetic samples."""
import argparse
import csv
import json
import re
from pathlib import Path
from statistics import mean

FIELDS = ("native_pss_kb", "egl_kb", "gl_kb", "gfx_kb", "graphics_summary_kb", "total_pss_kb")
COLUMNS = ("cycle", "pid", "fd_count", "entity_count", "native_heap_bytes", *FIELDS)
ROWS = {
    "Native Heap": "native_pss_kb",
    "EGL mtrack": "egl_kb",
    "GL mtrack": "gl_kb",
    "Gfx dev": "gfx_kb",
    "TOTAL": "total_pss_kb",
}


def parse_meminfo(text, expected_pid):
    """First PSS column only; summary Graphics is separate, never added to mtrack."""
    headers = re.findall(r"(?m)^\s*\*\* MEMINFO in pid (\d+) \[[^\n]+\] \*\*\s*$", text)
    if headers != [str(expected_pid)]:
        raise ValueError("Expected exactly one matching meminfo process")
    result = dict.fromkeys(FIELDS)
    in_table = False
    in_summary = False
    for line in text.splitlines():
        if re.match(r"^\s*Pss\s+", line):
            in_table = True
        if in_table:
            match = re.fullmatch(r"\s*(Native Heap|EGL mtrack|GL mtrack|Gfx dev|TOTAL)\s+(\d+)(?:\s+[\d,()\-]+)*\s*", line)
            if match:
                key = ROWS[match[1]]
                if result[key] is not None:
                    raise ValueError("Duplicate PSS row: " + key)
                result[key] = int(match[2])
                if key == "total_pss_kb":
                    in_table = False
        if line.strip() == "App Summary":
            in_summary = True
        if in_summary and re.match(r"^\s*TOTAL(?: PSS)?:", line):
            in_summary = False
        match = re.fullmatch(r"\s*Graphics:\s+(\d+)(?:\s+\d+)?\s*", line) if in_summary else None
        if match:
            if result["graphics_summary_kb"] is not None:
                raise ValueError("Duplicate Graphics summary")
            result["graphics_summary_kb"] = int(match[1])
    if result["total_pss_kb"] is None or result["native_pss_kb"] is None:
        raise ValueError("Missing detailed PSS table")
    return result


def trend(cycles, values):
    if len(cycles) != len(values) or len(cycles) < 3:
        raise ValueError("At least three aligned checkpoints required")
    x, y = mean(cycles), mean(values)
    variance = sum((c-x)**2 for c in cycles)
    if not variance:
        raise ValueError("Cycle variance must be positive")
    slope = sum((c-x)*(v-y) for c, v in zip(cycles, values)) / variance
    return {"first": values[0], "last": values[-1], "delta": values[-1]-values[0],
            "slope_per_cycle": slope, "fitted_growth": slope*(cycles[-1]-cycles[0]),
            "peak": max(values), "minimum": min(values)}


def analyze(samples, warmup=10, end=100, fd_limit=2, graphics_limit_kb=2048):
    if warmup < 0 or end <= warmup or fd_limit < 0 or graphics_limit_kb < 0:
        raise ValueError("Invalid diagnostic thresholds")
    if any(set(row) != set(COLUMNS) for row in samples):
        raise ValueError("Unexpected telemetry schema")
    for row in samples:
        for key, val in row.items():
            if val is None and key in FIELDS:
                continue
            if type(val) is not int or val < 0:
                raise ValueError(f"Invalid sample: {key}={val}")
        if row["pid"] == 0:
            raise ValueError("PID must be positive")
    cycles = [row["cycle"] for row in samples]
    if cycles != sorted(set(cycles)):
        raise ValueError("Duplicate or unordered cycles")
    if len({r["pid"] for r in samples}) != 1:
        raise ValueError("PID changed: process restart invalidates trend")
    rows = [row for row in samples if warmup <= row["cycle"] <= end]
    x = [row["cycle"] for row in rows]
    if len(x) < 5 or x[0] != warmup or x[-1] != end:
        raise ValueError("Incomplete post-warmup observation window")
    metrics, failures, unknown = {}, [], []
    for field in COLUMNS[2:]:
        values = [row[field] for row in rows]
        if any(value is None for value in values):
            metrics[field] = {"status": "unavailable", "missing_cycles": [
                row["cycle"] for row in rows if row[field] is None]}
            unknown.append(field)
            continue
        stats = trend(x, values)
        metrics[field] = stats
        limit = None
        if field == "fd_count":
            limit = fd_limit
        elif field == "entity_count":
            if any(v != values[0] for v in values):
                failures.append("Entity count changed at teardown checkpoints")
        elif field in ("egl_kb", "gl_kb", "gfx_kb", "graphics_summary_kb"):
            limit = graphics_limit_kb
        if limit is not None and max(stats["delta"], stats["fitted_growth"]) > limit:
            failures.append(f"{field}: growth exceeds diagnostic threshold {limit}")
    # Heap and PSS are recorded, not silently treated as zero or accepted as proof.
    status = "suspected-growth" if failures else "inconclusive" if unknown else "within-proposed-limits"
    return {"status": status, "scope": "diagnostic trend only; thresholds require device calibration",
            "pid": rows[0]["pid"], "cycles": x, "metrics": metrics, "failures": failures,
            "unavailable": unknown, "thresholds": {"fd_delta_or_fit": fd_limit,
            "graphics_kb_delta_or_fit": graphics_limit_kb}}


def read_csv(path):
    with path.open(newline="", encoding="utf-8") as source:
        reader = csv.DictReader(source)
        if tuple(reader.fieldnames or []) != COLUMNS:
            raise ValueError("Unexpected CSV header")
        rows = []
        for row in reader:
            if None in row or any(v is None for v in row.values()):
                raise ValueError("Malformed CSV row")
            rows.append({k: None if v == "" else int(v) for k, v in row.items()})
        return rows


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("csv", type=Path)
    parser.add_argument("--warmup", type=int, default=10)
    parser.add_argument("--end", type=int, default=100)
    parser.add_argument("--fd-limit", type=int, default=2)
    parser.add_argument("--graphics-limit-kb", type=int, default=2048)
    args = parser.parse_args()
    report = analyze(read_csv(args.csv), args.warmup, args.end, args.fd_limit, args.graphics_limit_kb)
    print(json.dumps(report, indent=2, allow_nan=False))
    return 0 if report["status"] == "within-proposed-limits" else 1


if __name__ == "__main__":
    raise SystemExit(main())

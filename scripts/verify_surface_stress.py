"""Validate all 100 surface stress samples and report diagnostic resource trends."""
import argparse
import json
from pathlib import Path

from scripts.analyze_fd_classes import CLASSES, read_histogram
from scripts.collect_fixture_telemetry import collect
from scripts.parse_meminfo_slope import analyze, parse_meminfo, trend

CYCLES = 100
WARMUP = 10


def verify(directory):
    rows = collect(directory, CYCLES, parse_meminfo)
    pid = rows[0]["pid"]
    if (directory / "completed.txt").read_text().strip() != f"{CYCLES},{pid}":
        raise ValueError("Missing or inconsistent completion marker")
    if len({row["entity_count"] for row in rows}) != 1:
        raise ValueError("Entity baseline changed during teardown")
    histograms, timings = [], []
    for cycle in range(1, CYCLES + 1):
        counts = read_histogram(directory / f"fd-{cycle}.txt")
        counts["observed_total"] = sum(counts[k] for k in CLASSES if k != "vanished")
        histograms.append(counts)
        fields = (directory / f"timing-{cycle}.txt").read_text().strip().split(",")
        if len(fields) != 2 or any(not v.isascii() or not v.isdecimal() for v in fields):
            raise ValueError(f"Malformed timing at cycle {cycle}")
        actual, elapsed = map(int, fields)
        if actual != cycle or elapsed <= 0 or elapsed > 600_000:
            raise ValueError(f"Invalid cycle timing at cycle {cycle}")
        timings.append(elapsed)
    if sum(timings) > 660_000:
        raise ValueError("Surface stress exceeded bounded aggregate cycle time")
    window = histograms[WARMUP - 1:]
    cycles = list(range(WARMUP, CYCLES + 1))
    result = analyze(rows, warmup=WARMUP, end=CYCLES)
    result.update({
        "completed_cycles": CYCLES,
        "cycle_times_ms": timings,
        "fd_classes": {key: trend(cycles, [row[key] for row in window])
                       for key in (*CLASSES, "observed_total")},
        "scope": "surface recreation diagnostic; not independent asset reload or physical certification",
    })
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path)
    args = parser.parse_args()
    report = verify(args.directory)
    output = json.dumps(report, indent=2, allow_nan=False) + "\n"
    (args.directory / "surface-stress-report.json").write_text(output)
    print(output, end="")
    # Collection success does not mean leak clearance. Missing metrics remain inconclusive.
    return 0 if report["status"] == "within-proposed-limits" else 1


if __name__ == "__main__":
    raise SystemExit(main())

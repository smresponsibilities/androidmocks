"""Compare native stage FD slopes against its own same-process control."""
import argparse
import json
from pathlib import Path

from scripts.analyze_device_fd import SUBTYPES, device_counts, unknown_counts
from scripts.analyze_fd_classes import read_histogram
from scripts.parse_meminfo_slope import parse_meminfo, trend


def analyze(directory, stage):
    if stage not in ("engine", "swapchain"):
        raise ValueError("Unknown native stage")
    fields = (directory / "completed.txt").read_text().strip().split(",")
    if len(fields) != 3 or fields[0] != stage or not fields[1].isdigit() or int(fields[1]) <= 0 or fields[2] != "6":
        raise ValueError("Invalid native-stage completion marker")
    pid = int(fields[1])
    phases = {}
    for phase in ("control", "stage"):
        rows = []
        for cycle in range(1, 7):
            stem = f"{phase}-"
            hist = read_histogram(directory / f"{stem}fd-{cycle}.txt")
            devices = device_counts(directory / f"{stem}device-fd-{cycle}.txt", hist["device"])
            unknown_counts(directory / f"{stem}unknown-fd-{cycle}.txt", devices["other_device"])
            parse_meminfo((directory / f"{stem}meminfo-{cycle}.txt").read_text(), pid)
            rows.append({**devices, "observed_total": sum(v for k, v in hist.items() if k != "vanished")})
        phases[phase] = {"samples": rows, "trends": {
            k: trend(list(range(2, 7)), [row[k] for row in rows[1:]])
            for k in (*SUBTYPES, "observed_total")}}
    return {"stage": stage, "pid": pid, "phases": phases,
            "stage_minus_control_slopes": {
                k: phases["stage"]["trends"][k]["slope_per_cycle"]
                - phases["control"]["trends"][k]["slope_per_cycle"]
                for k in (*SUBTYPES, "observed_total")},
            "scope": "descriptive native stage isolation, no rendered frame or asset in either native stage; not leak clearance"}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path)
    parser.add_argument("stage", choices=("engine", "swapchain"))
    args = parser.parse_args()
    report = json.dumps(analyze(args.directory, args.stage), indent=2, allow_nan=False) + "\n"
    (args.directory / "report.json").write_text(report)
    print(report, end="")


if __name__ == "__main__":
    main()

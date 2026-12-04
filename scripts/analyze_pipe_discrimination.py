"""Validate complete, fixed-label pipe/thread samples. Descriptive, not causal certification."""
import argparse
import csv
import json
from pathlib import Path
from scripts.parse_meminfo_slope import trend

MODES = {"engine": 6, "egl_reused": 10, "egl_joined": 10, "egl_release": 10, "engine_plateau": 25}
PIPES = ("pipe_goldfish", "pipe_goldfish_dprctd", "pipe_qemu")
TASKS = ("filament_driver", "shader_compiler", "hwui", "binder", "probe_worker", "other", "vanished")
FIELDS = ("cycle", "phase", "pid", "elapsed_ms", "total_fd", "emulator_pipe", *PIPES, "task_count", *TASKS)


def analyze(directory, mode):
    n = MODES[mode]
    marker = (directory / "completed.txt").read_text().strip().split(",")
    if len(marker) != 3 or marker[0] != mode or not marker[1].isascii() or not marker[1].isdecimal() or int(marker[1]) <= 0 or marker[2] != str(n):
        raise ValueError("Invalid completion marker")
    pid = int(marker[1])
    rows = []
    with (directory / "samples.csv").open(newline="") as stream:
        reader = csv.reader(stream)
        if tuple(next(reader, [])) != FIELDS:
            raise ValueError("Unexpected telemetry header")
        for i, fields in enumerate(reader):
            if len(fields) != len(FIELDS):
                raise ValueError("Malformed sample")
            row = dict(zip(FIELDS, fields))
            expected = "baseline" if i == 0 else "tail" if i == n + 1 else "cycle"
            if i > n + 1 or row["phase"] != expected:
                raise ValueError("Invalid sample phase")
            for key in FIELDS:
                if key == "phase":
                    continue
                value = row[key]
                if not value.isascii() or not value.isdecimal():
                    raise ValueError("Invalid numeric sample")
                row[key] = int(value)
            if row["cycle"] != i or row["pid"] != pid:
                raise ValueError("Sample cycle or PID mismatch")
            if sum(row[k] for k in PIPES) != row["emulator_pipe"] or row["emulator_pipe"] > row["total_fd"]:
                raise ValueError("Pipe aggregate mismatch")
            if sum(row[k] for k in TASKS) != row["task_count"] or row["task_count"] < 1:
                raise ValueError("Task aggregate mismatch")
            if rows and row["elapsed_ms"] < rows[-1]["elapsed_ms"]:
                raise ValueError("Nonmonotonic sample time")
            if rows and row["total_fd"] > rows[0]["total_fd"] + 40:
                raise ValueError("FD safety ceiling exceeded")
            rows.append(row)
    if len(rows) != n + 2:
        raise ValueError("Incomplete observations")
    if rows[n]["elapsed_ms"] >= 60_000 or rows[-1]["elapsed_ms"] - rows[n]["elapsed_ms"] < 5_000:
        raise ValueError("Invalid probe or tail timing")
    keys = ("total_fd", "emulator_pipe", *PIPES, "task_count", *TASKS)
    return {"mode": mode, "pid": pid, "samples": rows,
            "trends": {k: trend(list(range(2, n+1)), [r[k] for r in rows[2:n+1]]) for k in keys},
            "scope": "separate processes; finite windows; task names heuristic; no host service identity or leak clearance"}


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("directory", type=Path)
    p.add_argument("mode", choices=MODES)
    args = p.parse_args()
    report = json.dumps(analyze(args.directory, args.mode), indent=2, allow_nan=False) + "\n"
    (args.directory / "report.json").write_text(report)
    print(report, end="")


if __name__ == "__main__":
    main()

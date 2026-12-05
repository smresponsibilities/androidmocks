"""Strict EGL operation-stage evidence validator; no causal claims from node labels alone."""
import argparse
import csv
import json
from pathlib import Path
from scripts.analyze_pipe_discrimination import FIELDS, PIPES, TASKS
from scripts.parse_meminfo_slope import trend

PHASES = {
    "display": ("before", "initialized", "terminated", "settled"),
    "pbuffer_held": ("before", "pbuffer_created", "pbuffer_destroyed", "settled"),
    "context": ("before", "initialized", "configured", "context_created", "context_destroyed", "terminated", "settled"),
    "pbuffer": ("before", "initialized", "configured", "pbuffer_created", "pbuffer_destroyed", "terminated", "settled"),
    "full": ("before", "initialized", "configured", "context_created", "pbuffer_created", "current", "unbound",
             "pbuffer_destroyed", "context_destroyed", "terminated", "settled"),
}


def analyze(directory, mode):
    marker = (directory / "completed.txt").read_text().strip().split(",")
    if len(marker) != 3 or marker[0] != mode or not marker[1].isascii() or not marker[1].isdecimal() or int(marker[1]) <= 0 or marker[2] != "6":
        raise ValueError("Invalid completion marker")
    pid = int(marker[1])
    expected = [(0, "baseline")]
    if mode == "pbuffer_held":
        expected.extend([(0, "held_initialized"), (0, "held_configured")])
    expected.extend((c, p) for c in range(1, 7) for p in PHASES[mode])
    if mode == "pbuffer_held":
        expected.append((7, "held_terminated"))
    expected.append((7, "tail"))
    rows = []
    with (directory / "samples.csv").open(newline="") as stream:
        reader = csv.reader(stream)
        if tuple(next(reader, [])) != FIELDS:
            raise ValueError("Invalid header")
        for i, fields in enumerate(reader):
            if i >= len(expected) or len(fields) != len(FIELDS):
                raise ValueError("Unexpected sample")
            row = dict(zip(FIELDS, fields))
            for k in FIELDS:
                if k != "phase":
                    if not row[k].isascii() or not row[k].isdecimal():
                        raise ValueError("Invalid numeric field")
                    row[k] = int(row[k])
            if (row["cycle"], row["phase"]) != expected[i] or row["pid"] != pid:
                raise ValueError("Stage sequence or PID mismatch")
            if sum(row[k] for k in PIPES) != row["emulator_pipe"] or row["emulator_pipe"] > row["total_fd"]:
                raise ValueError("Pipe sum mismatch")
            if sum(row[k] for k in TASKS) != row["task_count"] or row["task_count"] < 1:
                raise ValueError("Task sum mismatch")
            if rows and (row["elapsed_ms"] < rows[-1]["elapsed_ms"] or row["total_fd"] > rows[0]["total_fd"] + 40):
                raise ValueError("Time or safety limit")
            rows.append(row)
    if len(rows) != len(expected) or rows[-2]["elapsed_ms"] >= 60_000 or rows[-1]["elapsed_ms"] - rows[-2]["elapsed_ms"] < 5000:
        raise ValueError("Incomplete or untimely probe")
    settled = [r for r in rows if r["phase"] == "settled"]
    return {"mode": mode, "pid": pid, "samples": rows,
            "settled_trends": {k: trend(list(range(2, 7)), [r[k] for r in settled[1:]])
                               for k in ("emulator_pipe", *PIPES, "total_fd", "task_count")},
            "scope": "separate processes; mid-cycle snapshots perturb timing; no service identity or physical clearance"}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path)
    parser.add_argument("mode", choices=PHASES)
    args = parser.parse_args()
    report = json.dumps(analyze(args.directory, args.mode), indent=2, allow_nan=False) + "\n"
    (args.directory / "report.json").write_text(report)
    print(report, end="")


if __name__ == "__main__":
    main()

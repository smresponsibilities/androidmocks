"""Join same-process instrumentation samples and raw dumpsys reports."""
import argparse
import csv
import json
from pathlib import Path


def read_metadata(path, expected_cycle):
    fields = path.read_text(encoding="utf-8").strip().split(",")
    if len(fields) != 6 or any(not field.isascii() or not field.isdecimal() for field in fields):
        raise ValueError(f"Invalid metadata: {path}")
    cycle, pid, fd, entities, heap, active_entities = map(int, fields)
    if cycle != expected_cycle or pid <= 0 or fd <= 0 or active_entities <= entities:
        raise ValueError(f"Invalid cycle, process, FD or entity observation: {path}")
    return dict(cycle=cycle, pid=pid, fd_count=fd, entity_count=entities, native_heap_bytes=heap)


def collect(directory, end, parse_meminfo):
    samples = []
    for cycle in range(1, end + 1):
        row = read_metadata(directory / f"meta-{cycle}.txt", cycle)
        raw = (directory / f"meminfo-{cycle}.txt").read_text(encoding="utf-8")
        samples.append({**row, **parse_meminfo(raw, row["pid"])})
    if len({row["pid"] for row in samples}) != 1:
        raise ValueError("Process restarted during collection")
    return samples


def main():
    from scripts.parse_meminfo_slope import COLUMNS, analyze, parse_meminfo

    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path)
    parser.add_argument("--end", type=int, default=6)
    parser.add_argument("--warmup", type=int, default=2)
    args = parser.parse_args()
    if args.warmup < 1 or args.end - args.warmup < 4:
        parser.error("At least five post-warmup checkpoints required")
    samples = collect(args.directory, args.end, parse_meminfo)
    with (args.directory / "samples.csv").open("w", newline="", encoding="utf-8") as stream:
        writer = csv.DictWriter(stream, fieldnames=COLUMNS)
        writer.writeheader()
        writer.writerows(samples)
    report = analyze(samples, warmup=args.warmup, end=args.end)
    (args.directory / "trend.json").write_text(json.dumps(report, indent=2, allow_nan=False) + "\n", encoding="utf-8")
    print(json.dumps(report, indent=2, allow_nan=False))
    # Pilot collection is a structural gate, not device-specific leak clearance.
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

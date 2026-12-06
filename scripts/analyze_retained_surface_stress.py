"""Check exact 100 surface cycles and report conservative resource trends.
Missing graphics mtrack is not zero. Thresholds are provisional emulator screens.
"""
import csv
import json
from pathlib import Path
import sys
from statistics import median

def trend(values):
    n = len(values)
    center = (n - 1) / 2
    mean = sum(values) / n
    slope = sum((i-center)*(v-mean) for i,v in enumerate(values)) / sum((i-center)**2 for i in range(n))
    return {"first": values[0], "last": values[-1], "slope_per_cycle": slope,
            "late_minus_early_median": median(values[-20:]) - median(values[:20])}

def verify(rows, completion):
    keys = ("cycle","pid","elapsed_ms","fd","pipe","entities","native_heap_bytes","pss_kib","engine_opens","attachments","frames")
    parsed = [dict(r, **{k:int(r[k]) for k in keys}) for r in rows]
    if len(parsed) != 103 or [r["cycle"] for r in parsed] != list(range(-1,102)):
        raise ValueError("Missing or reordered cycle")
    if [r["phase"] for r in parsed] != ["before","baseline"] + ["cycle"]*100 + ["tail"]:
        raise ValueError("Invalid phase sequence")
    pid = parsed[0]["pid"]
    if completion.strip() != f"{pid},100" or any(r["pid"] != pid for r in parsed):
        raise ValueError("PID or completion mismatch")
    if any(r[k] < 0 for r in parsed for k in keys if k != "cycle") or any(r["pipe"] > r["fd"] for r in parsed):
        raise ValueError("Invalid counters")
    if any(b["elapsed_ms"] < a["elapsed_ms"] for a,b in zip(parsed,parsed[1:])):
        raise ValueError("Nonmonotonic timestamps")
    before, baseline, tail = parsed[0], parsed[1], parsed[-1]
    if before["engine_opens"] or before["attachments"] or before["frames"]:
        raise ValueError("Invalid before state")
    for a,b in zip(parsed[1:-2],parsed[2:-1]):
        if b["frames"] <= a["frames"]:
            raise ValueError("No new frame")
    if any(r["engine_opens"] != 1 or r["attachments"] != r["cycle"]+1
           or r["entities"] != baseline["entities"] for r in parsed[1:-1]):
        raise ValueError("Engine, attachment or entity invariant failed")
    if tail["engine_opens"] != 1 or tail["attachments"] != 101 or tail["frames"] != parsed[-2]["frames"] or tail["entities"] != before["entities"]:
        raise ValueError("Final teardown invariant failed")
    if any(r["fd"] > baseline["fd"]+40 for r in parsed[1:-1]) or tail["fd"] > before["fd"]+40:
        raise ValueError("FD safety ceiling")
    warm = parsed[12:-1]  # cycles 11..100; exclude first ten
    metrics = {k: trend([r[k] for r in warm]) for k in ("fd","pipe","entities","native_heap_bytes","pss_kib")}
    limits = {"fd": (0.05, 3), "pipe": (0.05, 3), "native_heap_bytes": (65536, 4*1024*1024), "pss_kib": (256, 16*1024)}
    flagged = [k for k,(s,d) in limits.items() if metrics[k]["slope_per_cycle"] > s or metrics[k]["late_minus_early_median"] > d]
    return {"metrics": metrics, "flagged": flagged, "tail": tail, "before": before,
            "graphics_mtrack": "inspect raw meminfo; unavailable is not zero",
            "scope":"Emulator screening only; thresholds are provisional, not proof of no leak."}

def main():
    directory = Path(sys.argv[1])
    with (directory/"samples.csv").open() as f:
        report = verify(list(csv.DictReader(f)), (directory/"completed.txt").read_text())
    required = ["before--1", "baseline-0", "tail-101"] + [f"cycle-{n}" for n in range(10,101,10)]
    for n in required:
        if not (directory/f"meminfo-{n}.txt").read_text().strip():
            raise ValueError("Missing meminfo: "+n)
    (directory/"summary.json").write_text(json.dumps(report,indent=2)+"\n")
    print(json.dumps(report,indent=2))
    if report["flagged"]:
        raise SystemExit("Suspected resource growth: "+str(report["flagged"]))

if __name__ == "__main__":
    main()

"""Validate actual retained-engine asset lifecycle and conservative memory trends."""
import csv
import json
from pathlib import Path
import sys
from scripts.analyze_retained_surface_stress import trend

def verify(rows, completion):
    keys = ("cycle","pid","elapsed_ms","fd","pipe","entities","native_heap_bytes","pss_kib","loaded_entities")
    rows = [dict(r, **{k:int(r[k]) for k in keys}) for r in rows]
    if len(rows) != 53 or [r["cycle"] for r in rows] != list(range(-1,52)):
        raise ValueError("Missing or reordered cycles")
    if [r["phase"] for r in rows] != ["before","baseline"]+["cycle"]*50+["tail"]:
        raise ValueError("Phase mismatch")
    pid=rows[0]["pid"]
    if completion.strip() != f"{pid},50" or any(r["pid"] != pid for r in rows):
        raise ValueError("PID or completion mismatch")
    if any(r[k]<0 for r in rows for k in keys if k!="cycle") or any(r["pipe"]>r["fd"] for r in rows):
        raise ValueError("Invalid counters")
    if any(b["elapsed_ms"]<a["elapsed_ms"] for a,b in zip(rows,rows[1:])):
        raise ValueError("Nonmonotonic clock")
    before,baseline,tail=rows[0],rows[1],rows[-1]
    if any(r["loaded_entities"]<=0 or r["entities"]!=baseline["entities"] or r["fd"]>baseline["fd"]+40 for r in rows[2:-1]):
        raise ValueError("Asset lifecycle or FD gate failed")
    if any(r["loaded_entities"] for r in (before,baseline,tail)) or tail["entities"]!=before["entities"] or tail["fd"]>before["fd"]+40:
        raise ValueError("Teardown invariant failed")
    warm=rows[12:-1]
    metrics={k:trend([r[k] for r in warm]) for k in ("fd","pipe","native_heap_bytes","pss_kib")}
    limits={"fd":(0.05,3),"pipe":(0.05,3),"native_heap_bytes":(65536,4*1024*1024),"pss_kib":(256,16*1024)}
    flagged=[k for k,(s,d) in limits.items() if metrics[k]["slope_per_cycle"]>s or metrics[k]["late_minus_early_median"]>d]
    return {"metrics":metrics,"flagged":flagged,"before":before,"tail":tail,
            "scope":"GLB upload/destroy, not rendering, screen texture replacement or GPU leak certification"}

def main():
    directory=Path(sys.argv[1])
    with (directory/"samples.csv").open() as f:
        report=verify(list(csv.DictReader(f)),(directory/"completed.txt").read_text())
    for n in ["before--1","baseline-0","tail-51"]+[f"cycle-{n}" for n in range(10,51,10)]:
        if not (directory/f"meminfo-{n}.txt").read_text().strip():
            raise ValueError("Missing meminfo: "+n)
    (directory/"summary.json").write_text(json.dumps(report,indent=2)+"\n")
    print(json.dumps(report,indent=2))
    if report["flagged"]:
        raise SystemExit("Suspected resource growth: "+str(report["flagged"]))

if __name__=="__main__":
    main()

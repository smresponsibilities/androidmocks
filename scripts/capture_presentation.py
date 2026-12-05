"""Collect bounded app-owned SurfaceFlinger observations around the original screencap.

No frame-latch gating: actual pixels remain the rendering gate. Host monotonic times
bracket ADB operations; guest frame timestamps are a different clock domain.
"""
import argparse
import json
import re
import shlex
import subprocess
import time
from pathlib import Path

MAX_TIME = 9223372036854775807
OWNED = re.compile(r"(?<![A-Za-z0-9_.])com\.androidmocks\.app/")


def candidates(raw):
    return sorted(set(line.strip() for line in raw.splitlines()
                      if "SurfaceView" in line and "FixtureActivity" in line and OWNED.search(line)
                      and 0 < len(line.strip()) <= 512 and line.isprintable()))


# These are the two actual layer layouts captured on API26 and API36.
ACTIVITY = r"com\.androidmocks\.app/(?:com\.androidmocks\.app\.)?\.?FixtureActivity"
LEGACY = re.compile(r"SurfaceView - " + ACTIVITY + r"#[0-9]+")
MODERN = re.compile(r"RequestedLayerState\{(?P<name>[0-9a-f]+ SurfaceView\[" + ACTIVITY
                    + r"\](?P<blast>\(BLAST\))?#(?P<id>[0-9]+)) parentId=(?P<parent>[0-9]+)(?: [^{}]*)?\}")


def select_layer(layers):
    """Recognize only a unique legacy surface or an identified BLAST child."""
    foreground = [s for s in layers if not s.startswith(("Background for - ", "RequestedLayerState{Background for "))]
    if len(foreground) == 1 and LEGACY.fullmatch(foreground[0]):
        return {"name": foreground[0], "kind": "legacy_surface"}
    if len(foreground) != 2:
        return None
    matches = [MODERN.fullmatch(s) for s in foreground]
    if any(m is None for m in matches):
        return None
    parents = [m for m in matches if not m["blast"]]
    children = [m for m in matches if m["blast"]]
    if len(parents) != 1 or len(children) != 1:
        return None
    parent, child = parents[0], children[0]
    if child["parent"] != parent["id"] or child["id"] == parent["id"]:
        return None
    parent_base = parent["name"].rsplit("#", 1)[0]
    child_base = child["name"].rsplit("#", 1)[0].removesuffix("(BLAST)")
    if child_base != parent_base:
        return None
    return {"name": child["name"], "kind": "blast_child", "parent_id": int(parent["id"])}


def latency(raw):
    lines = [line.strip() for line in raw.splitlines() if line.strip()]
    if not lines or not re.fullmatch(r"[0-9]+", lines[0]):
        return {"status": "unavailable", "reason": "missing_refresh_period"}
    period = int(lines[0])
    if not 0 < period < MAX_TIME:
        return {"status": "unavailable", "reason": "invalid_refresh_period"}
    rows, pending, zero = [], 0, 0
    for line in lines[1:]:
        parts = line.split()
        if len(parts) != 3 or any(not re.fullmatch(r"[0-9]+", p) for p in parts):
            return {"status": "unavailable", "reason": "unexpected_latency_format"}
        desired, actual, ready = map(int, parts)
        if any(v >= MAX_TIME for v in (desired, actual, ready)):
            pending += 1
        elif min(desired, actual, ready) == 0:
            zero += 1
        else:
            rows.append({"desired_ns": desired, "actual_ns": actual, "ready_ns": ready,
                         "actual_minus_ready_ns": actual-ready})
    return {"status": "observed" if rows else "unavailable", "refresh_period_ns": period,
            "pending_rows": pending, "zero_rows": zero, "rows": rows}


def adb(serial, command, limit):
    start = time.monotonic_ns()
    try:
        result = subprocess.run(["adb", "-s", serial, "shell", command],
                                capture_output=True, text=True, errors="replace", timeout=limit)
        return {"host_start_ns": start, "host_end_ns": time.monotonic_ns(),
                "returncode": result.returncode}, result.stdout
    except subprocess.TimeoutExpired:
        return {"host_start_ns": start, "host_end_ns": time.monotonic_ns(),
                "returncode": None, "reason": "timeout"}, ""
    except OSError:
        return {"host_start_ns": start, "host_end_ns": time.monotonic_ns(),
                "returncode": None, "reason": "adb_unavailable"}, ""


def observe(serial):
    meta, raw = adb(serial, "dumpsys SurfaceFlinger --list", 3)
    layers = candidates(raw) if meta["returncode"] == 0 else []
    result = {"list_call": meta, "candidates": layers}
    selected = select_layer(layers)
    if selected is None:
        return {**result, "status": "unavailable", "reason": "missing_or_ambiguous_layer"}
    result["selected_layer"] = selected
    query, raw = adb(serial, "dumpsys SurfaceFlinger --latency " + shlex.quote(selected["name"]), 3)
    return {**result, "latency_call": query,
            **(latency(raw) if query["returncode"] == 0 else
               {"status": "unavailable", "reason": "latency_command_failed"})}


def capture(serial, output):
    if not re.fullmatch(r"emulator-[0-9]+", serial):
        raise ValueError("Diagnostic requires isolated emulator serial")
    before = observe(serial)
    call, _ = adb(serial, "screencap -p /sdcard/mocks-fixture.png", 45)
    after = observe(serial)
    result = {"before": before, "capture": call, "after": after,
              "scope": "diagnostic only; queries can perturb timing; host and guest clocks are not aligned"}
    output.write_text(json.dumps(result, indent=2) + "\n")
    # Unknown latency is not an error, but screenshot failure must remain failure.
    return 0 if call["returncode"] == 0 else 1


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("serial")
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    raise SystemExit(capture(args.serial, args.output))

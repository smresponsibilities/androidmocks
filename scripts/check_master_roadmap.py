"""Validate stable master-roadmap IDs, dependencies and evidence (stdlib only)."""
import json
import re
from pathlib import Path

def validate(data):
    tickets = data["tickets"]
    ids = [t["id"] for t in tickets]
    if len(ids) != len(set(ids)) or not ids:
        raise ValueError("duplicate or empty IDs")
    for t in tickets:
        if not re.fullmatch(r"(M0|B(?:0[1-9]|1[0-5])|EXTRA|QA|SEC|REL|UX)-T\d{2}(-S\d{2})?", t["id"]):
            raise ValueError("invalid ID: " + t["id"])
        for field in ("title", "implementation", "verification", "failure_policy", "owner"):
            if not t.get(field):
                raise ValueError("missing " + field + ": " + t["id"])
        if t["status"] not in ("verified-done", "partial", "open", "blocked"):
            raise ValueError("invalid status")
        if t["status"] == "verified-done" and not t["evidence"]:
            raise ValueError("completion without evidence")
        if t["priority"] not in ("P0", "P1", "P2", "P3"):
            raise ValueError("invalid priority")
        if any(d not in ids for d in t["dependencies"]):
            raise ValueError("unknown dependency")
    for t in tickets:
        if "-S" in t["id"] and (t["parent"] not in ids or not t["id"].startswith(t["parent"] + "-S")):
            raise ValueError("invalid leaf parent")
    order = data["topologicalOrder"]
    if sorted(order) != sorted(ids):
        raise ValueError("invalid topological coverage")
    positions = {x: i for i, x in enumerate(order)}
    for t in tickets:
        if any(positions[d] >= positions[t["id"]] for d in t["dependencies"]):
            raise ValueError("cycle or invalid topological order")
    return len(ids)

if __name__ == "__main__":
    root = Path(__file__).resolve().parents[1]
    print("PASS:", validate(json.loads((root / "docs/master-roadmap.json").read_text())), "roadmap tickets")

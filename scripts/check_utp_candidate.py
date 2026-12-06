"""Preflight exact selected host graphs and scan resolved coordinates, no trust approval."""
import argparse
import json
from pathlib import Path
from scripts.audit_dependency_advisories import scan

TARGETS = {
    "_internal-unified-test-platform-core": ("io.netty", "4.1.93.Final", "4.1.141.Final"),
    "_internal-unified-test-platform-android-test-plugin-host-emulator-control": ("io.netty", "4.1.110.Final", "4.1.141.Final"),
    "_internal-unified-test-platform-android-test-plugin-result-listener-gradle": ("org.bouncycastle", "1.79", "1.87"),
}
APPS = {"debugRuntimeClasspath", "releaseRuntimeClasspath", "debugUnitTestRuntimeClasspath", "debugAndroidTestRuntimeClasspath"}

def family(rows, group):
    return {tuple(x.split(":")) for x in rows if x.startswith(group + ":")}

def verify(before, after):
    if before.keys() != after.keys() or not (APPS | TARGETS.keys()) <= before.keys():
        raise ValueError("Configuration inventory changed or incomplete")
    changed = {}
    for name, rows in before.items():
        old, new = set(rows), set(after[name])
        if name not in TARGETS and old != new:
            raise ValueError("Unexpected graph change: " + name)
        if name in TARGETS:
            group, old_ver, new_ver = TARGETS[name]
            old_family, new_family = family(old, group), family(new, group)
            if not old_family or {x[2] for x in old_family} != {old_ver}:
                raise ValueError("Baseline family differs: " + name)
            if {x[2] for x in new_family} != {new_ver} or not {x[:2] for x in old_family} <= {x[:2] for x in new_family}:
                raise ValueError("Candidate family not aligned: " + name)
            changed[name] = {"added": sorted(new - old), "removed": sorted(old - new)}
    return changed

def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("evidence", type=Path)
    args = p.parse_args()
    before = json.loads((args.evidence / "before.json").read_text())
    after = json.loads((args.evidence / "after.json").read_text())
    changed = verify(before, after)
    packages = {}
    for name, rows in after.items():
        for row in rows:
            packages.setdefault(tuple(row.split(":")), set()).add(name)
    rows = scan(packages)
    targeted = [r for r in rows if r["advisory_ids"] and any(
        n in TARGETS and r["coordinate"].startswith(TARGETS[n][0] + ":") for n in r["evidence"])]
    app_findings = [r for r in rows if r["advisory_ids"] and APPS.intersection(r["evidence"])]
    report = {"changes": changed, "components": rows, "targeted_findings": targeted, "app_findings": app_findings}
    (args.evidence / "utp-candidate-review.json").write_text(json.dumps(report, indent=2) + "\n")
    print("Changed configurations:", sorted(changed), "scanned coordinates:", len(rows))
    if targeted or app_findings:
        raise SystemExit("Advisories remain in target families or app graphs")

if __name__ == "__main__":
    main()

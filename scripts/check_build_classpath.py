"""Fail closed unless both exact coordinates resolve as expected in buildEnvironment."""
import argparse
from pathlib import Path
import re

VERSIONS = {
    "org.bitbucket.b_c:jose4j": ("0.9.5", "0.9.6"),
    "org.jdom:jdom2": ("2.0.6", "2.0.6.1"),
}

def verify(text, phase):
    if phase not in ("before", "after"):
        raise ValueError("Unknown phase")
    result = {}
    for coordinate, versions in VERSIONS.items():
        # A requested version followed by -> is not a selected version.
        pattern = re.compile(r"(?<![\w.:-])" + re.escape(coordinate)
                             + r":([^\s]+)(?:\s+->\s+([^\s]+))?")
        selected = set()
        for line in text.splitlines():
            match = pattern.search(line)
            if match:
                if "FAILED" in line or "(n)" in line:
                    raise ValueError(f"Unresolved {coordinate}: {line}")
                selected.add(match.group(2) or match.group(1))
        expected = {versions[phase == "after"]}
        if selected != expected:
            raise ValueError(f"{coordinate}: expected {expected}, observed {selected}")
        result[coordinate] = sorted(selected)
    return result

if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("phase", choices=("before", "after"))
    parser.add_argument("report", type=Path)
    args = parser.parse_args()
    print(verify(args.report.read_text(), args.phase))

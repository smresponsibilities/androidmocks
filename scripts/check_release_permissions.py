"""Release permission allowlist from actual aapt dump permissions, not source XML."""
import re
import sys
from pathlib import Path

APP = "com.androidmocks.app"
ALLOWED = {APP + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"}

def validate(text):
    lines = text.splitlines()
    if not lines or lines[0].strip() != "package: " + APP:
        raise ValueError("Unexpected package or missing permission dump")
    for line in lines[1:]:
        if not line.strip():
            continue
        line = line.strip()
        declared = re.fullmatch(r"permission:\s+([\w.]+)", line)
        requested = re.fullmatch(r"uses-permission(?:-sdk-\d+)?:\s+name='([^']+)'(?:\s+.*)?", line)
        match = declared or requested
        if not match or match.group(1) not in ALLOWED:
            raise ValueError("Unexpected permission declaration: " + line)
    return True

if __name__ == "__main__":
    validate(Path(sys.argv[1]).read_text())
    print("PASS: release permission allowlist")

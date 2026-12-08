"""Check recorded platform multi-window geometry, not a synthetic wm size override."""
import argparse
import json
from pathlib import Path


def validate(report):
    def rect(name):
        value = report.get(name)
        if (not isinstance(value, list) or len(value) != 4 or
                any(type(v) is not int for v in value) or
                value[2] <= value[0] or value[3] <= value[1]):
            raise ValueError(f"Invalid {name} bounds")
        return value

    def dimensions(name):
        value = report.get(name)
        if (not isinstance(value, list) or len(value) != 2 or
                any(type(v) is not int or v <= 0 for v in value)):
            raise ValueError(f"Invalid {name} dimensions")
        return value

    if report.get("multi_window") is not True or report.get("restored") is not True:
        raise ValueError("Actual multi-window and fullscreen restoration required")
    full, editor, companion = (rect(name) for name in ("full", "editor", "companion"))
    for window in (editor, companion):
        if (window == full or window[0] < full[0] or window[1] < full[1] or
                window[2] > full[2] or window[3] > full[3]):
            raise ValueError("Adjacent window must be a proper subset of original bounds")
    if (max(editor[0], companion[0]) < min(editor[2], companion[2]) and
            max(editor[1], companion[1]) < min(editor[3], companion[3])):
        raise ValueError("Adjacent windows overlap")
    before, after = (dimensions(name) for name in ("full_viewport", "split_viewport"))
    if before == after:
        raise ValueError("Viewport never resized")
    for size, bounds in ((before, full), (after, editor)):
        if size[0] > bounds[2] - bounds[0] or size[1] > bounds[3] - bounds[1]:
            raise ValueError("Viewport exceeds its window")
    return report


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("report", type=Path)
    args = parser.parse_args()
    print(json.dumps(validate(json.loads(args.report.read_text())), indent=2))

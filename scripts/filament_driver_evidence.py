"""Extract actual Filament driver strings from an isolated emulator logcat.

Correlate the backend and driver tuple on the same process/thread after an
ActivityManager application start. Do not infer hardware from these strings.
"""
import argparse
from collections import Counter
import json
import re
from pathlib import Path

LINE = re.compile(r'^\d\d-\d\d\s+\S+\s+(\d+)\s+(\d+)\s+[VDIWEF]\s+([^:]+):\s*(.*)$')
START = re.compile(r'^Start proc (\d+):([^/\s]+)/')
DRIVER = re.compile(r'^\[([^\[\]\r\n]{1,512})\], \[([^\[\]\r\n]{1,512})\], \[(OpenGL ES[^\[\]\r\n]{1,512})\], \[(OpenGL ES GLSL[^\[\]\r\n]{1,512})\]$')


def extract(lines):
    app_pids = set()
    pending = set()
    records = Counter()
    for line in lines:
        match = LINE.match(line.rstrip('\r\n'))
        if not match:
            continue
        pid, tid, tag, message = match.groups()
        if tag.strip() == 'ActivityManager':
            start = START.match(message)
            if start:
                started, name = start.groups()
                app_pids.discard(started)
                pending = {key for key in pending if key[0] != started}
                if name == 'com.androidmocks.app':
                    app_pids.add(started)
        if tag.strip() != 'Filament' or pid not in app_pids:
            continue
        key = (pid, tid)
        if message.startswith('FEngine resolved backend:'):
            pending.discard(key)
            if message == 'FEngine resolved backend: OpenGL':
                pending.add(key)
        elif key in pending:
            driver = DRIVER.fullmatch(message)
            if driver:
                records[driver.groups()] += 1
                pending.remove(key)
    if not records:
        raise ValueError('No app-owned Filament OpenGL driver evidence')
    return {'source': 'Filament runtime logcat; emulator only',
            'matched_contexts': sum(records.values()),
            'drivers': [{'vendor': v, 'renderer': r, 'gl_version': g,
                         'glsl_version': s, 'observations': n}
                        for (v, r, g, s), n in sorted(records.items())]}


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('logcat', type=Path)
    args = parser.parse_args()
    with args.logcat.open(encoding='utf-8', errors='replace') as log:
        print(json.dumps(extract(log), indent=2))

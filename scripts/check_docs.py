#!/usr/bin/env python3
"""Offline documentation checks. Exits nonzero with actionable errors."""
from pathlib import Path
import hashlib
import json
import re
import sys
from urllib.parse import unquote, urlsplit

ROOT = Path(__file__).resolve().parents[1]
REQUIRED = {'README.md', 'ROADMAP.md', 'AGENTS.md', 'CONTRIBUTING.md', 'SECURITY.md', 'LICENSE', '.github/workflows/docs.yml', '.github/workflows/android.yml', 'assets/licenses/manifest.json', 'docs/adr/README.md'} | {
    'docs/' + name + '.md' for name in '''PRODUCT_SPEC COMPETITOR_RESEARCH FEATURE_PARITY ARCHITECTURE RENDERING_ENGINE SHADER_PIPELINE DEVICE_ASSET_PIPELINE ASSET_LICENSING VIDEO_PIPELINE ANIMATION_ENGINE IMAGE_EXPORT VIDEO_EXPORT UI_UX_SPEC PROJECT_FILE_FORMAT PERFORMANCE_BUDGET TESTING_STRATEGY PRIVACY DISTRIBUTION RESEARCH_SOURCES IMPLEMENTATION_BACKLOG DOCS_CI'''.split()
}
LINK = re.compile(r'!?\[[^\]\n]+\]\(([^\s)]+)\)')
FENCE = re.compile(r'^\s{0,3}(`{3,}|~{3,})(.*)$')

def check(root):
    root = root.resolve()
    errors = []
    for name in sorted(REQUIRED):
        if not (root / name).is_file():
            errors.append(f'{name}: required file missing')
    files = sorted(x for x in root.rglob('*.md') if '.git' not in x.relative_to(root).parts)
    for path in files:
        name = path.relative_to(root).as_posix()
        try:
            raw = path.read_bytes()
            data = raw.decode('utf-8')
        except (UnicodeError, OSError) as exc:
            errors.append(f'{name}: cannot read UTF-8: {exc}')
            continue
        if not raw.endswith(b'\n') or b'\r' in raw:
            errors.append(f'{name}: expected LF and final newline')
        fence = None
        for i, line in enumerate(data.splitlines(), 1):
            if line.rstrip() != line:
                errors.append(f'{name}:{i}: trailing whitespace')
            match = FENCE.match(line)
            if match:
                token, rest = match.groups()
                if fence is None:
                    fence = token
                    continue
                if token[0] == fence[0] and len(token) >= len(fence) and not rest.strip():
                    fence = None
                    continue
            if fence is not None:
                continue
            for link in LINK.findall(line):
                try:
                    url = urlsplit(link)
                    if url.scheme or url.netloc or not url.path:
                        continue
                    dest = (path.parent / unquote(url.path)).resolve()
                    if not dest.is_relative_to(root) or not dest.exists():
                        errors.append(f'{name}:{i}: broken local link {link}')
                except ValueError:
                    errors.append(f'{name}:{i}: invalid link {link}')
        if fence:
            errors.append(f'{name}: unclosed fenced block')
    for filename, prefix, count in [('ROADMAP.md', 'M', 7), ('docs/TESTING_STRATEGY.md', 'T', 12), ('docs/PRODUCT_SPEC.md', 'P', 11), ('docs/IMPLEMENTATION_BACKLOG.md', 'B', 15)]:
        path = root / filename
        if not path.is_file():
            continue
        try:
            text = path.read_text(encoding='utf-8')
        except (UnicodeError, OSError):
            continue
        ids = re.findall(r'^\|\s*(' + prefix + r'\d+)\b', text, re.M)
        expected = [f'M{i}' if prefix == 'M' else f'{prefix}{i+1:02d}' for i in range(count)]
        if ids != expected:
            errors.append(f'{filename}: expected ordered IDs {expected}, got {ids}')
    manifest = root / 'assets/licenses/manifest.json'
    declared = set()
    if manifest.is_file():
        try:
            data = json.loads(manifest.read_text(encoding='utf-8'))
            if data['schemaVersion'] != 1 or not isinstance(data['assets'], list):
                raise ValueError('expected schemaVersion 1 and assets array')
            for entry in data['assets']:
                required = ('path', 'sha256', 'source', 'creator', 'license', 'redistribution', 'attribution')
                if not isinstance(entry, dict) or any(not isinstance(entry.get(k), str) or not entry[k].strip() for k in required):
                    raise ValueError('asset entry requires nonempty ' + ', '.join(required))
                name = entry['path']
                asset = (root / name).resolve()
                if name in declared or not asset.is_relative_to(root / 'assets') or asset.relative_to(root).as_posix() != name or not asset.is_file() or (root / name).is_symlink():
                    raise ValueError(f'unsafe, duplicate or missing asset: {name}')
                declared.add(name)
                if entry['redistribution'] != 'approved' or entry['license'].lower() in ('unknown', 'unlicensed'):
                    errors.append(f'{name}: rights not approved')
                if hashlib.sha256(asset.read_bytes()).hexdigest() != entry['sha256']:
                    errors.append(f'{name}: SHA-256 mismatch')
        except (OSError, UnicodeError, ValueError, KeyError, TypeError) as exc:
            errors.append(f'asset manifest: {exc}')
    for asset in (root / 'assets').rglob('*'):
        if asset.is_file() or asset.is_symlink():
            name = asset.relative_to(root).as_posix()
            if asset.is_symlink():
                errors.append(f'{name}: symlink not allowed')
            if name not in declared and not (asset.name == 'README.md' or name == 'assets/licenses/manifest.json'):
                errors.append(f'{name}: unmanifested asset')
    return errors, len(files)

if __name__ == '__main__':
    errors, count = check(ROOT)
    if errors:
        print('\n'.join(errors), file=sys.stderr)
        sys.exit(1)
    print(f'PASS: {count} Markdown documents; required files, IDs, links, formatting and asset inventory')

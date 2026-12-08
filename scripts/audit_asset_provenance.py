"""Bind APK assets to reviewed source records and actual SHA-256 evidence."""
import argparse
import hashlib
import json
from pathlib import Path
import zipfile


def audit(apk, manifest, root):
    records = manifest['assets']
    expected = {r['path']: r for r in records}
    if len(expected) != len(records):
        raise ValueError('Duplicate asset provenance record')
    if not expected:
        raise ValueError('Empty asset provenance inventory')
    with zipfile.ZipFile(apk) as archive:
        names = [e.filename for e in archive.infolist()
                 if e.filename.startswith('assets/') and not e.is_dir()]
        if len(names) != len(set(names)) or set(names) != set(expected):
            raise ValueError(f'Asset inventory mismatch: missing={sorted(set(expected)-set(names))}, unexpected={sorted(set(names)-set(expected))}')
        evidence = []
        for name, record in sorted(expected.items()):
            if not record['source'] or not record['redistribution']:
                raise ValueError(f'Missing provenance: {name}')
            source = root / record['source']
            with archive.open(name) as stream:
                digest = hashlib.file_digest(stream, 'sha256').hexdigest()
            evidence.append({**record, 'sha256': digest,
                             'sourceSha256': hashlib.sha256(source.read_bytes()).hexdigest()})
    return {'schemaVersion': 1, 'apk': Path(apk).name, 'assets': evidence,
            'scope': 'Asset identity and source evidence only; not legal approval'}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('apk', type=Path)
    parser.add_argument('--manifest', type=Path, required=True)
    parser.add_argument('--root', type=Path, default=Path('.'))
    args = parser.parse_args()
    print(json.dumps(audit(args.apk, json.loads(args.manifest.read_text()), args.root), indent=2))


if __name__ == '__main__':
    main()

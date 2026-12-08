import hashlib
from pathlib import Path
import tempfile
import unittest
import zipfile

from scripts.audit_asset_provenance import audit


class AssetProvenanceTest(unittest.TestCase):
    def test_identity_and_negative_inventory(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            (root / 'source.py').write_bytes(b'source')
            apk = root / 'test.apk'
            record = {'path': 'assets/model.glb', 'source': 'source.py',
                      'redistribution': 'review-pending'}
            manifest = {'assets': [record]}
            with zipfile.ZipFile(apk, 'w') as z:
                z.writestr(record['path'], b'asset')
            result = audit(apk, manifest, root)['assets'][0]
            self.assertEqual(result['sha256'], hashlib.sha256(b'asset').hexdigest())
            self.assertEqual(result['sourceSha256'], hashlib.sha256(b'source').hexdigest())
            for invalid in ({'assets': []}, {'assets': [record, record]},
                            {'assets': [{**record, 'path': 'assets/other.glb'}]}):
                with self.subTest(invalid=invalid), self.assertRaises(ValueError):
                    audit(apk, invalid, root)
            with zipfile.ZipFile(apk, 'a') as z:
                z.writestr('assets/unreviewed.bin', b'unknown')
            with self.assertRaisesRegex(ValueError, 'unexpected'):
                audit(apk, manifest, root)

import hashlib
import json
from pathlib import Path
import shutil
import tempfile
import unittest
from scripts.check_docs import ROOT, check

class DocumentationChecks(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name) / 'repo'
        shutil.copytree(ROOT, self.root, ignore=shutil.ignore_patterns('.git', '__pycache__'))

    def append(self, name, text):
        with (self.root / name).open('a', encoding='utf-8') as f:
            f.write(text)

    def errors(self):
        return '\n'.join(check(self.root)[0])

    def test_valid(self):
        self.assertEqual(self.errors(), '')

    def test_missing_required(self):
        (self.root / 'docs/PRIVACY.md').unlink()
        self.assertIn('required file missing', self.errors())

    def test_missing_android_workflow(self):
        (self.root / '.github/workflows/android.yml').unlink()
        self.assertIn('.github/workflows/android.yml: required file missing', self.errors())

    def test_broken_link(self):
        self.append('README.md', '\n[missing](docs/no.md)\n')
        self.assertIn('broken local link', self.errors())

    def test_traversal_link(self):
        self.append('README.md', '\n[escape](../)\n')
        self.assertIn('broken local link', self.errors())

    def test_unclosed_fence(self):
        self.append('README.md', '\n```python\nprint(1)\n')
        self.assertIn('unclosed fenced block', self.errors())

    def test_fenced_link_ignored(self):
        self.append('README.md', '\n```\n[example](nonexistent.md)\n```\n')
        self.assertEqual(self.errors(), '')

    def test_whitespace(self):
        self.append('README.md', '\nspace  \n')
        self.assertIn('trailing whitespace', self.errors())

    def test_ids(self):
        path = self.root / 'ROADMAP.md'
        path.write_text(path.read_text().replace('| M3 /', '| M8 /'))
        self.assertIn('expected ordered IDs', self.errors())

    def test_unmanifested_asset(self):
        (self.root / 'assets/devices/test.glb').write_bytes(b'fixture')
        self.assertIn('unmanifested asset', self.errors())

    def test_manifest_hash(self):
        name = 'assets/devices/test.glb'
        path = self.root / name
        path.write_bytes(b'fixture')
        entry = dict(path=name, sha256=hashlib.sha256(b'fixture').hexdigest(), source='synthetic fixture', creator='test', license='CC0-1.0', redistribution='approved', attribution='none required')
        (self.root / 'assets/licenses/manifest.json').write_text(json.dumps(dict(schemaVersion=1, assets=[entry])))
        self.assertEqual(self.errors(), '')
        path.write_bytes(b'changed')
        self.assertIn('SHA-256 mismatch', self.errors())

    def test_invalid_manifest(self):
        (self.root / 'assets/licenses/manifest.json').write_text('{')
        self.assertIn('asset manifest:', self.errors())

if __name__ == '__main__':
    unittest.main()

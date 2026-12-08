import io
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import zipfile

from scripts.check_bundle_splits import check, check_config

LIBS = {'lib/arm64-v8a/libtest.so': b'arm', 'lib/x86_64/libtest.so': b'x86'}


def archive(entries, compression=zipfile.ZIP_STORED):
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, 'w', compression=compression) as z:
        for name, data in entries.items():
            z.writestr(name, data)
    return buf.getvalue()


class BundleSplitsTest(unittest.TestCase):
    def run_case(self, splits, reference=LIBS):
        with tempfile.TemporaryDirectory() as temp, patch('scripts.check_bundle_splits.audit') as audit:
            root = Path(temp)
            bundle, apks, release = (root / n for n in ('a.aab', 'a.apks', 'r.apk'))
            bundle.write_bytes(archive({'base/' + k: v for k, v in LIBS.items()}))
            release.write_bytes(archive(reference))
            apks.write_bytes(archive(splits))
            check(bundle, apks, release, 'zipalign')
            return [c.kwargs['require_native'] for c in audit.call_args_list]

    def test_bundle_config_requires_enabled_16kb(self):
        def config(enabled, alignment):
            return {"optimizations": {"uncompressNativeLibraries": {
                "enabled": enabled, "alignment": alignment}}}
        check_config(config(True, "PAGE_ALIGNMENT_16K"))
        for value in ({}, config(False, "PAGE_ALIGNMENT_16K"),
                      config(True, "PAGE_ALIGNMENT_4K"),
                      config("true", "PAGE_ALIGNMENT_16K")):
            with self.subTest(value=value), self.assertRaisesRegex(ValueError, "PAGE_ALIGNMENT_16K"):
                check_config(value)

    def test_universal_apk(self):
        self.assertEqual(self.run_case({'universal.apk': archive(LIBS)}), [True])

    def test_all_splits_including_resources(self):
        self.assertEqual(self.run_case({'arm.apk': archive(dict([list(LIBS.items())[0]])),
                                        'x86.apk': archive(dict([list(LIBS.items())[1]])),
                                        'base.apk': archive({'resources.arsc': b'base'})}), [True, True, False])

    def test_missing_abi(self):
        with self.assertRaisesRegex(ValueError, 'Missing native payloads'):
            self.run_case({'arm.apk': archive(dict([list(LIBS.items())[0]]))})

    def test_changed_payload(self):
        with self.assertRaisesRegex(ValueError, 'changed native payload'):
            self.run_case({'all.apk': archive({**LIBS, next(iter(LIBS)): b'changed'})})

    def test_compressed_native_rejected(self):
        with self.assertRaisesRegex(ValueError, 'Compressed native'):
            self.run_case({'all.apk': archive(LIBS, zipfile.ZIP_DEFLATED)})

    def test_release_mismatch(self):
        with self.assertRaisesRegex(ValueError, 'names differ'):
            self.run_case({'all.apk': archive(LIBS)}, reference={})

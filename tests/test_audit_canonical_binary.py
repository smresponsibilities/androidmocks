import hashlib
import unittest
import urllib.error
from scripts.audit_canonical_binary import binary_rows, urls, verify
from scripts.audit_canonical_artifacts import CENTRAL, GOOGLE

class BinaryAuditTest(unittest.TestCase):
    def row(self):
        return {"coordinate":"g:n:1","filename":"n-1.jar","sha256":hashlib.sha256(b"abc").hexdigest()}

    def xml(self, entries):
        return ('<verification-metadata xmlns="https://schema.gradle.org/dependency-verification">'
                '<configuration><verify-metadata>true</verify-metadata></configuration>'
                '<components><component group="g" name="n" version="1">'+entries+
                '</component></components></verification-metadata>').encode()

    def test_extract_binary_not_metadata(self):
        item='<artifact name="n-1.jar"><sha256 value="'+"a"*64+'"/></artifact>'
        rows=binary_rows(self.xml(item+'<artifact name="n-1.pom"><sha256 value="'+"b"*64+'"/></artifact>'))
        self.assertEqual(len(rows),1)
        self.assertEqual(rows[0]["sha256"],"a"*64)
        with self.assertRaises(ValueError):
            binary_rows(self.xml(item+item))

    def test_mismatch_no_repository_fallback(self):
        calls=[]
        def read(url,limit):
            calls.append(url)
            return b"bad"
        self.assertEqual(verify(self.row(),read)["status"],"mismatch")
        self.assertEqual(len(calls),1)

    def test_404_only_fallback_and_429_stop(self):
        def read(url,limit):
            if url.startswith(CENTRAL):
                raise urllib.error.HTTPError(url,404,"missing",None,None)
            return b"abc"
        self.assertEqual(verify(self.row(),read)["url"],GOOGLE+"g/n/1/n-1.jar")
        def limited(url,limit):
            raise urllib.error.HTTPError(url,429,"limited",None,None)
        self.assertEqual(verify(self.row(),limited)["error"],"HTTP 429")

    def test_reject_invalid_identity(self):
        for name in ("../n-1.jar","other.jar","n-1.exe"):
            with self.subTest(name=name),self.assertRaises(ValueError):
                urls(dict(self.row(),filename=name))

    def test_exact_androidx_alias_maps_to_canonical(self):
        row=dict(self.row(),coordinate="androidx.compose.animation:animation-android:1.8.2",
                 filename="animation-release.aar")
        self.assertEqual(urls(row),[GOOGLE+"androidx/compose/animation/animation-android/1.8.2/animation-android-1.8.2.aar"])
        with self.assertRaises(ValueError):
            urls(dict(row,filename="custom-release.aar"))

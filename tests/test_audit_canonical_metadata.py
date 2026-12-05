import hashlib
import unittest
import urllib.error
from scripts.audit_canonical_metadata import parse_metadata,verify,urls,RateLimitedReader
from scripts.audit_canonical_artifacts import CENTRAL,GOOGLE

class MetadataAuditTest(unittest.TestCase):
    def item(self, group="g"):
        return {"coordinate":group+":n:1","filename":"n-1.pom",
                "sha256":hashlib.sha256(b"abc").hexdigest()}

    def xml(self, entries):
        return ('<verification-metadata xmlns="https://schema.gradle.org/dependency-verification">'
                '<configuration><verify-metadata>true</verify-metadata></configuration>'
                '<components><component group="g" name="n" version="1">'+entries+
                '</component></components></verification-metadata>').encode()

    def test_extract_metadata_not_binary(self):
        row='<artifact name="n-1.pom"><sha256 value="'+"a"*64+'"/></artifact>'
        rows,total=parse_metadata(self.xml(row+'<artifact name="n-1.jar"><sha256 value="'+"b"*64+'"/></artifact>'))
        self.assertEqual(total,2)
        self.assertEqual(len(rows),1)
        self.assertEqual(rows[0]["sha256"],"a"*64)

    def test_duplicate_and_bad_digest_rejected(self):
        row='<artifact name="n-1.pom"><sha256 value="'+"a"*64+'"/></artifact>'
        for entries in (row+row,'<artifact name="n-1.pom"/>',
                        row.replace("n-1.pom","bad.pom")):
            with self.subTest(entries=entries),self.assertRaises(ValueError):
                parse_metadata(self.xml(entries))

    def test_match_and_no_fallback_on_mismatch(self):
        self.assertEqual(verify(self.item(),lambda u,n:b"abc")["status"],"byte_match")
        calls=[]
        def read(url,n):
            calls.append(url)
            return b"bad"
        self.assertEqual(verify(self.item(),read)["status"],"mismatch")
        self.assertEqual(len(calls),1)

    def test_only_exact_404_can_check_second_canonical_repository(self):
        def read(url,n):
            if url.startswith(CENTRAL):
                raise urllib.error.HTTPError(url,404,"not found",None,None)
            return b"abc"
        self.assertEqual(verify(self.item(),read)["url"],GOOGLE+"g/n/1/n-1.pom")
        def forbidden(url,n):
            raise urllib.error.HTTPError(url,403,"forbidden",None,None)
        self.assertEqual(verify(self.item(),forbidden)["status"],"unavailable")
        self.assertEqual(urls(self.item("androidx.core")),[GOOGLE+"androidx/core/n/1/n-1.pom"])

    def test_invalid_coordinate_path(self):
        with self.assertRaises(ValueError):
            urls(self.item("../private"))

    def test_rate_limited_reader_respects_retry_and_circuit(self):
        now=[0.0]
        delays=[]
        calls=[]
        def sleep(seconds):
            delays.append(seconds)
            now[0]+=seconds
        def read(url,n):
            calls.append(url)
            if len(calls)<=1:
                raise urllib.error.HTTPError(url,429,"limited",{"Retry-After":"45"},None)
            return b"abc"
        reader=RateLimitedReader(read,sleep,lambda:now[0])
        self.assertEqual(reader(CENTRAL+"g/n/1/n-1.pom",3),b"abc")
        self.assertIn(45.0,delays)
        reader(CENTRAL+"g/n/1/n-1.module",3)
        self.assertIn(1.25,delays)
        def limited(url,n):
            raise urllib.error.HTTPError(url,429,"limited",{"Retry-After":"999"},None)
        reader=RateLimitedReader(limited,sleep,lambda:now[0])
        with self.assertRaises(urllib.error.HTTPError):
            reader(CENTRAL+"g/n/1/n-1.pom",3)
        with self.assertRaisesRegex(OSError,"circuit open"):
            reader(CENTRAL+"g/n/1/n-1.pom",3)

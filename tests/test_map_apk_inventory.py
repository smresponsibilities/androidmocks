import hashlib
import tempfile
import unittest
from pathlib import Path
from zipfile import ZipFile
from scripts.map_apk_inventory import map_apk


class ApkInventoryTest(unittest.TestCase):
    def setup_case(self, root):
        aar=root/"lib.aar"
        apk=root/"app.apk"
        with ZipFile(aar,"w") as z:
            z.writestr("jni/x86_64/libtest.so",b"native")
        with ZipFile(apk,"w") as z:
            z.writestr("lib/x86_64/libtest.so",b"native")
            z.writestr("lib/x86_64/libstripped.so",b"changed")
            z.writestr("classes.dex",b"merged")
        item={"path":str(aar),"filename":aar.name,"bytes":aar.stat().st_size,
              "sha256":hashlib.sha256(aar.read_bytes()).hexdigest(),"coordinate":"g:n:1"}
        return apk,{"debugRuntimeClasspath":{"components":["g:n:1"],"artifacts":[item]},
                    "debugUnitTestRuntimeClasspath":{"components":["g:test:1"],"artifacts":[]}}

    def test_exact_unknown_and_test_only(self):
        with tempfile.TemporaryDirectory() as tmp:
            apk, inv=self.setup_case(Path(tmp))
            report=map_apk(inv,apk,"debugRuntimeClasspath")
            self.assertEqual([r["attribution"] for r in report["members"]],["exact_bytes","unknown","unknown_dex"])
            self.assertNotIn("g:test:1",report["selected_components"])

    def test_changed_artifact_rejected(self):
        with tempfile.TemporaryDirectory() as tmp:
            apk, inv=self.setup_case(Path(tmp))
            inv["debugRuntimeClasspath"]["artifacts"][0]["sha256"]="0"*64
            with self.assertRaises(ValueError):
                map_apk(inv,apk,"debugRuntimeClasspath")

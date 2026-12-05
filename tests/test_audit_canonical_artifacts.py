import hashlib
import json
import unittest
from scripts.audit_canonical_artifacts import verify, artifact_url, advisory_scope, SCOPES

class CanonicalArtifactTest(unittest.TestCase):
    def item(self,coordinate="com.google.android.filament:filament-android:1.81.1",filename="filament-android-1.81.1.aar"):
        return {"coordinate":coordinate,"filename":filename,"bytes":3,"sha256":hashlib.sha256(b"abc").hexdigest(),"scopes":[SCOPES[0]]}

    def test_exact_match_and_mismatch(self):
        item=self.item()
        self.assertEqual(verify(item,lambda u,n:b"abc")["status"],"byte_match")
        self.assertEqual(verify(item,lambda u,n:b"xyz")["status"],"mismatch")

    def test_alias_module_metadata(self):
        item=self.item("androidx.compose.animation:animation-android:1.8.2","animation-release.aar")
        meta={"component":{"group":"androidx.compose.animation","module":"animation-android","version":"1.8.2"},
              "variants":[{"files":[{"name":item["filename"],"url":"animation-android-1.8.2.aar","size":3,"sha256":item["sha256"]}]}]}
        def read(url,n):
            return json.dumps(meta).encode() if url.endswith(".module") else b"abc"
        self.assertEqual(verify(item,read)["status"],"byte_match")
        meta["variants"][0]["files"][0]["url"]="../bad.aar"
        self.assertEqual(verify(item,read)["status"],"unavailable")

    def test_unknown_group_and_missing_download(self):
        self.assertEqual(verify(self.item("unknown:artifact:1","artifact-1.jar"),lambda u,n:b"abc")["status"],"unavailable")
        def fail(u,n):
            raise OSError("unavailable")
        self.assertEqual(verify(self.item(),fail)["status"],"unavailable")

    def test_scope_unknown_not_assumed_build(self):
        inventory={s:{"components":[]} for s in SCOPES}
        inventory[SCOPES[0]]["components"]=["g:a:1"]
        rows=advisory_scope(inventory,{"components":[
            {"coordinate":"g:a:1","evidence":[],"advisory_ids":["A"]},
            {"coordinate":"g:b:1","evidence":["verification-metadata"],"advisory_ids":["B"]},
            {"coordinate":"g:c:1","evidence":["verification-metadata"],"advisory_ids":["C"]},
            {"coordinate":"g:d:1","evidence":["app/gradle.lockfile:_internal-unified-test-platform-core"],"advisory_ids":["D"]}]},
            "+--- g:c:1")
        self.assertEqual([x["scope"] for x in rows],["selected_app_graph","unknown","build_graph_evidence","host_test_infrastructure"])

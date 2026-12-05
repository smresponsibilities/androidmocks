import hashlib
import json
import unittest
from scripts.audit_canonical_artifacts import verify, artifact_url, advisory_scope, selected, SCOPES

class CanonicalArtifactTest(unittest.TestCase):
    def item(self,coordinate="com.google.android.filament:filament-android:1.81.1",filename="filament-android-1.81.1.aar"):
        return {"coordinate":coordinate,"filename":filename,"bytes":3,"sha256":hashlib.sha256(b"abc").hexdigest(),"scopes":[SCOPES[0]]}

    def test_exact_match_and_mismatch(self):
        item=self.item()
        self.assertEqual(verify(item,lambda u,n:b"abc")["status"],"byte_match")
        self.assertEqual(verify(item,lambda u,n:b"xyz")["status"],"mismatch")

    def test_alias_module_metadata(self):
        item=self.item("androidx.compose.animation:animation-android:1.8.2","custom-release.aar")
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

    def test_duplicate_selected_artifact_records_preserve_multiplicity(self):
        raw=self.item()
        inventory={scope:{"components":[raw["coordinate"]],"artifacts":[]} for scope in SCOPES}
        inventory[SCOPES[0]]["artifacts"]=[raw,dict(raw)]
        inventory[SCOPES[1]]["artifacts"]=[dict(raw)]
        rows=selected(inventory)
        self.assertEqual(len(rows),1)
        self.assertEqual(rows[0]["scopes"],list(SCOPES[:2]))
        self.assertEqual(rows[0]["scope_occurrences"],{SCOPES[0]:2,SCOPES[1]:1})
        self.assertEqual(verify(rows[0],lambda u,n:b"abc")["scope_occurrences"],rows[0]["scope_occurrences"])
        inventory[SCOPES[0]]["artifacts"][1]=dict(raw,sha256="0"*64)
        with self.assertRaisesRegex(ValueError,"Conflicting selected artifact identity"):
            selected(inventory)

    def test_observed_androidx_publication_alias_uses_coordinate_not_metadata(self):
        item=self.item("androidx.compose.animation:animation-android:1.8.2","animation-release.aar")
        urls=[]
        def read(url,n):
            urls.append(url)
            return b"abc"
        row=verify(item,read)
        self.assertEqual(row["status"],"byte_match")
        self.assertEqual(urls,["https://dl.google.com/dl/android/maven2/androidx/compose/animation/animation-android/1.8.2/animation-android-1.8.2.aar"])
        self.assertEqual(verify(item,lambda u,n:b"xyz")["status"],"mismatch")
        self.assertEqual(verify(item,lambda u,n:b"ab")["status"],"mismatch")

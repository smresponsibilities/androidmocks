import unittest
from scripts.finish_compiler_provenance import check_asset, ASSETS

class CompilerProvenanceTest(unittest.TestCase):
    def test_exact_release_identity(self):
        v="2.4.0"
        i,s,d=ASSETS[v]
        name=f"kotlin-compiler-embeddable-{v}.jar"
        row={"coordinate":f"org.jetbrains.kotlin:kotlin-compiler-embeddable:{v}","filename":name,"sha256":d}
        asset={"id":i,"size":s,"digest":"sha256:"+d,"name":name,"state":"uploaded",
               "browser_download_url":f"https://github.com/JetBrains/kotlin/releases/download/v{v}/{name}"}
        release={"tag_name":"v"+v,"draft":False,"prerelease":False,"assets":[asset]}
        self.assertEqual(check_asset(row,release),asset)
        with self.assertRaises(ValueError):
            check_asset(row,dict(release,assets=[dict(asset,digest="sha256:"+"0"*64)]))
        with self.assertRaises(ValueError):
            check_asset(row,dict(release,assets=[asset,asset]))

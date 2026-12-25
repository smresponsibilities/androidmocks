import unittest
from pathlib import Path
import xml.etree.ElementTree as ET

from scripts.check_backup_policy import ANDROID, validate_still_share

APP = Path(__file__).resolve().parents[1] / "app/src/main"


def fixture():
    return (ET.parse(APP / "AndroidManifest.xml").getroot().find("application"),
            ET.parse(APP / "res/xml/still_share_paths.xml").getroot())


class StillShareScopeTests(unittest.TestCase):
    def test_exact_nonexported_provider_and_cache_subdirectory(self):
        validate_still_share(*fixture())

    def test_rejects_provider_export_wrong_authorities_and_extra_grant_rules(self):
        for attributes in ({"exported": "true"}, {"grantUriPermissions": "false"},
                           {"authorities": "androidmocks-other-share"}, {"readPermission": "custom"}):
            app, paths = fixture()
            for key, value in attributes.items():
                app.find("provider").set(ANDROID + key, value)
            with self.assertRaises(AssertionError):
                validate_still_share(app, paths)
        app, paths = fixture()
        ET.SubElement(app.find("provider"), "grant-uri-permission")
        with self.assertRaises(AssertionError):
            validate_still_share(app, paths)

    def test_rejects_broader_paths_and_exposure_of_partial_bytes(self):
        for bad_path in (".", "/", "still-share-staging/", "../"):
            app, paths = fixture()
            paths[0].set("path", bad_path)
            with self.assertRaises(AssertionError):
                validate_still_share(app, paths)
        app, paths = fixture()
        ET.SubElement(paths, "files-path", {"name": "projects", "path": "."})
        with self.assertRaises(AssertionError):
            validate_still_share(app, paths)

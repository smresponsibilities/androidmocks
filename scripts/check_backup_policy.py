"""Fail closed if the foundation's explicit backup exclusions regress."""
from pathlib import Path
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1] / "app/src/main"
ANDROID = "{http://schemas.android.com/apk/res/android}"
DOMAINS = {"root", "file", "database", "sharedpref", "external",
           "device_root", "device_file", "device_database", "device_sharedpref"}


def validate_still_share(app, paths):
    providers = app.findall("provider")
    shares = [provider for provider in providers if
              provider.get(ANDROID + "name") == ".StillShareProvider" or
              provider.get(ANDROID + "authorities") == "${applicationId}.still-shares"]
    assert len(shares) == 1, "Expected one still share provider"
    share = shares[0]
    assert share.attrib == {
        ANDROID + "name": ".StillShareProvider",
        ANDROID + "authorities": "${applicationId}.still-shares",
        ANDROID + "exported": "false",
        ANDROID + "grantUriPermissions": "true",
    }, "Unexpected still share provider attributes"
    assert len(share) == 1 and share[0].tag == "meta-data"
    assert share[0].attrib == {
        ANDROID + "name": "android.support.FILE_PROVIDER_PATHS",
        ANDROID + "resource": "@xml/still_share_paths",
    }, "Unexpected still share provider path resource"
    assert paths.tag == "paths" and not paths.attrib and len(paths) == 1
    assert paths[0].tag == "cache-path"
    assert paths[0].attrib == {"name": "image", "path": "outgoing-stills/"}, "Share root widened"


def validate():
    app = ET.parse(ROOT / "AndroidManifest.xml").getroot().find("application")
    assert app is not None
    validate_still_share(app, ET.parse(ROOT / "res/xml/still_share_paths.xml").getroot())
    for attr, expected in {
        "allowBackup": "false",
        "dataExtractionRules": "@xml/data_extraction_rules",
        "fullBackupContent": "@xml/backup_rules",
        "icon": "@drawable/ic_androidmocks",
    }.items():
        assert app.get(ANDROID + attr) == expected, attr
    assert (ROOT / "res/drawable/ic_androidmocks.xml").is_file()
    rules = ET.parse(ROOT / "res/xml/data_extraction_rules.xml").getroot()
    assert rules.tag == "data-extraction-rules"
    legacy = ET.parse(ROOT / "res/xml/backup_rules.xml").getroot()
    assert legacy.tag == "full-backup-content"
    for section in [rules.find("cloud-backup"), rules.find("device-transfer"), legacy]:
        assert section is not None
        assert {e.get("domain") for e in section if e.tag == "exclude" and e.get("path") == "."} == DOMAINS
        assert not section.findall("include")


if __name__ == "__main__":
    validate()
    print("PASS: backup exclusions, private still-share scope, and launcher resource")

import unittest
from pathlib import Path
import xml.etree.ElementTree as ET
from scripts.check_release_permissions import validate as permissions
from scripts.check_release_manifest import validate as manifest

BASE = """E: manifest (line=1)
  E: application (line=2)
    A: android:allowBackup(0x01010280)=(type 0x12)0x0
    A: android:dataExtractionRules(0x0101063e)=@0x7f120001
    A: android:fullBackupContent(0x010104eb)=@0x7f120002
    E: activity (line=3)
      A: android:name(0x01010003)="com.androidmocks.app.MainActivity"
      A: android:exported(0x01010010)=(type 0x12)0xffffffff
    E: activity (line=4)
      A: android:name(0x01010003)="com.androidmocks.app.FixtureActivity"
      A: android:exported(0x01010010)=(type 0x12)0x0
"""

class ReleaseAuditTest(unittest.TestCase):
    def test_permissions_allow_only_app_private_receiver(self):
        prefix="package: com.androidmocks.app\n"
        self.assertTrue(permissions(prefix))
        self.assertTrue(permissions(prefix+"permission: com.androidmocks.app.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION\n"))
        self.assertTrue(permissions(prefix+"uses-permission: name='com.androidmocks.app.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION'\n"))
        for value in ("android.permission.INTERNET","android.permission.READ_MEDIA_VISUAL_USER_SELECTED","android.permission.ACCESS_FINE_LOCATION"):
            with self.assertRaises(ValueError):
                permissions(prefix+"uses-permission: name='"+value+"'\n")
        with self.assertRaises(ValueError):
            permissions("package: other\n")
        with self.assertRaises(ValueError):
            permissions(prefix+"unrecognized\n")

    def test_manifest_rejects_backup_debug_and_unexpected_exports(self):
        self.assertTrue(manifest(BASE))
        for raw in (
            BASE.replace("allowBackup(0x01010280)=(type 0x12)0x0","allowBackup(0x01010280)=(type 0x12)0xffffffff"),
            BASE.replace("    E: activity (line=3)","    A: android:debuggable(0x0101000f)=(type 0x12)0xffffffff\n    E: activity (line=3)"),
            BASE.replace("com.androidmocks.app.MainActivity","other.Activity"),
            BASE.replace("exported(0x01010010)=(type 0x12)0x0","exported(0x01010010)=(type 0x12)0xffffffff"),
            BASE.replace("    A: android:dataExtractionRules(0x0101063e)=@0x7f120001\n",""),
            BASE.replace("      A: android:exported(0x01010010)=(type 0x12)0x0\n",""),
        ):
            with self.assertRaises(ValueError):
                manifest(raw)

    def test_profile_tool_receiver_removed_only_in_release(self):
        # Actual aapt attributes from S4 run 47641330275. DUMP protection
        # does not exempt a receiver from the sole-launcher export policy.
        receiver = """    E: receiver (line=56)
      A: android:name(0x01010003)="androidx.profileinstaller.ProfileInstallReceiver" (Raw: "androidx.profileinstaller.ProfileInstallReceiver")
      A: android:permission(0x01010006)="android.permission.DUMP" (Raw: "android.permission.DUMP")
      A: android:enabled(0x0101000e)=(type 0x12)0xffffffff
      A: android:exported(0x01010010)=(type 0x12)0xffffffff
"""
        for exported in ("0xffffffff","0x0"):
            candidate = receiver.replace("exported(0x01010010)=(type 0x12)0xffffffff",
                                         "exported(0x01010010)=(type 0x12)"+exported)
            with self.assertRaisesRegex(ValueError,"Unexpected release tooling receiver"):
                manifest(BASE+candidate)
        overlay = ET.parse(Path(__file__).resolve().parents[1]/"app/src/release/AndroidManifest.xml").getroot()
        app = overlay.find("application")
        self.assertEqual(len(overlay),1)
        self.assertEqual(len(app),1)
        node = app[0]
        self.assertEqual(node.tag,"receiver")
        self.assertEqual(node.attrib,{
            "{http://schemas.android.com/apk/res/android}name":"androidx.profileinstaller.ProfileInstallReceiver",
            "{http://schemas.android.com/tools}node":"remove",
            "{http://schemas.android.com/tools}ignore":"MissingClass",
        })

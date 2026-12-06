import unittest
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

from pathlib import Path
import tempfile
import unittest

from scripts.check_android_manifest import check


ROOT = Path(__file__).resolve().parents[1]


class AndroidManifestChecks(unittest.TestCase):
    def test_app_manifest_passes_offline_contract(self):
        self.assertEqual(check(ROOT / 'app/src/main/AndroidManifest.xml'), [])

    def test_network_permission_is_rejected(self):
        manifest = '''<manifest xmlns:android="http://schemas.android.com/apk/res/android">
          <uses-permission android:name="android.permission.INTERNET" />
          <application android:allowBackup="false">
            <activity android:name=".MainActivity" android:exported="true">
              <intent-filter><action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
              </intent-filter>
            </activity>
          </application>
        </manifest>'''
        with tempfile.NamedTemporaryFile(mode='w', encoding='utf-8') as file:
            file.write(manifest)
            file.flush()
            self.assertIn('INTERNET permission', '\n'.join(check(file.name)))

    def test_backup_must_remain_disabled(self):
        manifest = '''<manifest xmlns:android="http://schemas.android.com/apk/res/android">
          <application android:allowBackup="true">
            <activity android:name=".MainActivity" android:exported="true">
              <intent-filter><action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
              </intent-filter>
            </activity>
          </application>
        </manifest>'''
        with tempfile.NamedTemporaryFile(mode='w', encoding='utf-8') as file:
            file.write(manifest)
            file.flush()
            self.assertIn('disable backup', '\n'.join(check(file.name)))


if __name__ == '__main__':
    unittest.main()

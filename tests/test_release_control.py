import tempfile
import unittest
from pathlib import Path
from scripts.fixture_smoke import control_center


class ReleaseControlTest(unittest.TestCase):
    def test_clickable_ancestor_and_duplicate_label(self):
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp) / 'window.xml'
            item = '<node package="com.androidmocks.app" clickable="true" enabled="true" bounds="[0,10][80,50]"><node package="com.androidmocks.app" text="Gallery" /></node>'
            path.write_text('<hierarchy>' + item + '</hierarchy>')
            self.assertEqual(control_center(path, 'Gallery'), (40, 30))
            with self.assertRaises(ValueError):
                control_center(path, 'Save PNG')
            path.write_text('<hierarchy>' + item.replace('enabled="true"', 'enabled="false"') + '</hierarchy>')
            with self.assertRaises(ValueError):
                control_center(path, 'Gallery')
            path.write_text('<hierarchy>' + item + item.replace('[0,10][80,50]', '[0,60][80,100]') + '</hierarchy>')
            with self.assertRaises(ValueError):
                control_center(path, 'Gallery')

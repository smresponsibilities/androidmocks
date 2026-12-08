import tempfile
import unittest
from pathlib import Path
from scripts.fixture_smoke import control_center, large_text_layout, verify_release_png, release_names, export_footer_layout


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

    def test_large_text_layout_rejects_overlap_and_small_targets(self):
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp) / 'window.xml'
            def node(label, box):
                return f'<node package="com.androidmocks.app" text="{label}" enabled="true" clickable="true" bounds="{box}" />'
            view = '<node package="com.androidmocks.app" content-desc="Interactive synthetic 3D device" bounds="[0,60][320,300]" />'
            actions = node('Actions', '[0,0][160,48]')
            def write(export):
                path.write_text('<hierarchy>' + actions + export + view + '</hierarchy>')
            write(node('Export', '[160,0][320,48]'))
            large_text_layout(path, 160, 320, 640)
            for box in ('[150,0][320,48]', '[160,0][320,40]', '[160,0][330,48]'):
                write(node('Export', box))
                with self.assertRaises(ValueError):
                    large_text_layout(path, 160, 320, 640)

    def test_release_png_requires_exact_square(self):
        from PIL import Image
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp) / "render.png"
            image = Image.new("RGBA", (640, 640))
            image.putpixel((320, 320), (12, 42, 81, 255))
            image.save(path)
            verify_release_png(path)
            image.crop((0, 0, 640, 480)).save(path)
            with self.assertRaises(ValueError):
                verify_release_png(path)

    def test_release_names_accept_exact_journal_uuid_only(self):
        from contextlib import redirect_stdout
        from io import StringIO
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp) / "names.txt"
            good = "AndroidMocks-1796745600000-01234567-abcd-4def-8123-123456789abc.png"
            path.write_text("\n".join([good, good, "AndroidMocks-1796745600000.png",
                "AndroidMocks-Batch-1796745600000-01234567-abcd-4def-8123-123456789abc.png",
                good.replace(".png", ".jpg"), "other.png", "../"+good]))
            out = StringIO()
            with redirect_stdout(out):
                release_names(path)
            self.assertEqual(out.getvalue().splitlines(), [good])

    def test_export_footer_requires_both_full_targets_without_overlap(self):
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp) / "window.xml"
            def node(label, box):
                return f'<node package="com.androidmocks.app" text="{label}" enabled="true" clickable="true" bounds="{box}" />'
            save = node("Save PNG", "[0,500][160,548]")
            def write(gallery):
                path.write_text("<hierarchy>" + save + gallery + "</hierarchy>")
            write(node("Gallery", "[160,500][320,548]"))
            export_footer_layout(path, 160, 320, 640)
            for gallery in ("", node("Gallery", "[150,500][320,548]"),
                            node("Gallery", "[160,500][320,530]"),
                            node("Gallery", "[160,600][320,648]")):
                write(gallery)
                with self.assertRaises(ValueError):
                    export_footer_layout(path, 160, 320, 640)

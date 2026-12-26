import re
import unittest
from pathlib import Path
from xml.etree import ElementTree


class PinnedLintAdviceTest(unittest.TestCase):
    def test_only_the_pinned_tool_and_renderer_upgrade_hints_are_ignored(self):
        source = ElementTree.parse("app/lint.xml").getroot()
        self.assertEqual(source.tag, "lint")
        self.assertFalse(source.attrib)
        self.assertEqual([i.attrib for i in source],
                         [{"id": "AndroidGradlePluginVersion"}, {"id": "NewerVersionAvailable"}])
        ignores = {}
        for issue in source:
            self.assertEqual(len(issue), 1)
            self.assertEqual(issue[0].tag, "ignore")
            self.assertEqual(set(issue[0].attrib), {"regexp"})
            ignores[issue.get("id")] = re.compile(issue[0].attrib["regexp"])
        gradle = "A newer version of Gradle than 9.9.3 is available: 9.9.4"
        library = "A newer version of com.google.android.filament:filament-android than 1.81.1 is available: 1.82.0"
        self.assertIsNotNone(ignores["AndroidGradlePluginVersion"].fullmatch(gradle))
        self.assertIsNotNone(ignores["NewerVersionAvailable"].fullmatch(library))
        self.assertIsNotNone(ignores["NewerVersionAvailable"].fullmatch(library.replace(":filament-android", ":gltfio-android")))
        for candidate in (
            gradle.replace("9.9.3", "9.9.2"),
            gradle.replace("Gradle", "com.android.application"),
            library.replace("1.81.1", "1.81.0"),
            library.replace(":filament-android", ":filament-utils-android"),
            library.replace("com.google.android.filament", "other.module"),
            library + " (known security vulnerability)",
            "You must use a newer version of the Android Gradle plugin.",
            "A vulnerable library was detected.",
        ):
            with self.subTest(message=candidate):
                self.assertFalse(any(rx.fullmatch(candidate) for rx in ignores.values()))
        self.assertIn('abortOnError = true', Path("app/build.gradle.kts").read_text())
        self.assertIn('warningsAsErrors = true', Path("app/build.gradle.kts").read_text())


if __name__ == "__main__":
    unittest.main()

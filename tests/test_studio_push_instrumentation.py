import re
import unittest
from pathlib import Path

from scripts.studio_push_instrumentation import PREFIX, SUITES, verify_instrumentation


def bundle(cls, test, code, count):
    return (
        f"INSTRUMENTATION_STATUS: numtests={count}\n"
        f"INSTRUMENTATION_STATUS: test={test}\n"
        f"INSTRUMENTATION_STATUS: class={cls}\n"
        f"INSTRUMENTATION_STATUS_CODE: {code}\n"
    )


def record(expected):
    tests = [(PREFIX + cls, test) for cls, methods in expected.items() for test in methods]
    n = len(tests)
    return "".join(bundle(cls, test, code, n) for cls, test in tests for code in (1, 0)) + (
        f"OK ({n} {'test' if n == 1 else 'tests'})\nINSTRUMENTATION_CODE: -1\n"
    )


class StudioPushInstrumentationTest(unittest.TestCase):
    def test_suite_lists_match_real_instrumentation_methods_and_access_constraints(self):
        for expected in SUITES.values():
            for cls, methods in expected.items():
                source = Path(f"app/src/androidTest/java/com/androidmocks/app/{cls}.kt").read_text()
                self.assertEqual(set(methods), set(re.findall(r"@Test\s+fun\s+(\w+)\(", source)))
                self.assertNotRegex(source, r"@Ignore\b|assume(?:True|False)\(")
                if cls != "GalleryStillCommitTest":
                    self.assertNotIn("@SdkSuppress", source)

    def test_accepts_exact_completed_suites_with_crlf(self):
        for name, expected in SUITES.items():
            with self.subTest(suite=name):
                self.assertEqual(sum(map(len, expected.values())),
                                 len(verify_instrumentation(record(expected).replace("\n", "\r\n"), expected)))

    def test_false_green_and_wrong_method_do_not_count(self):
        expected = SUITES["codec-probe"]
        good = record(expected)
        for variant in (good.replace("directSwapchainPreservesPresentationTimes", "otherMethod"),
                        good.replace("INSTRUMENTATION_STATUS_CODE: 0", "INSTRUMENTATION_STATUS_CODE: -3"),
                        good.replace("INSTRUMENTATION_STATUS_CODE: 0", "INSTRUMENTATION_STATUS_CODE: -4"),
                        good.replace("INSTRUMENTATION_CODE: -1", "INSTRUMENTATION_CODE: 0"),
                        good.replace("numtests=2", "numtests=1"),
                        good + "INSTRUMENTATION_ABORTED: crash\n",
                        good + "INSTRUMENTATION_CODE: -1\n",
                        "OK (2 tests)\nINSTRUMENTATION_CODE: -1\n"):
            with self.subTest(variant=variant), self.assertRaises(ValueError):
                verify_instrumentation(variant, expected)

    def test_duplicate_reordered_or_unfinished_results_fail(self):
        expected = {"StudioIntegrationTest": ("test",)}
        cls = PREFIX + "StudioIntegrationTest"
        start, finish = (bundle(cls, "test", code, 1) for code in (1, 0))
        tail = "OK (1 test)\nINSTRUMENTATION_CODE: -1\n"
        for variant in (start + start + finish + tail, finish + start + tail, start + tail,
                        start + finish + finish + tail,
                        start + finish + tail + "INSTRUMENTATION_STATUS: class=unfinished\n"):
            with self.subTest(variant=variant), self.assertRaises(ValueError):
                verify_instrumentation(variant, expected)


if __name__ == "__main__":
    unittest.main()

import unittest
from scripts.verify_split_screen import validate


class SplitScreenEvidenceTest(unittest.TestCase):
    def setUp(self):
        self.report = dict(multi_window=True, restored=True,
                           full=[0, 0, 1080, 2400], editor=[0, 0, 1080, 1180],
                           companion=[0, 1220, 1080, 2400],
                           full_viewport=[1080, 1300], split_viewport=[1080, 490])

    def test_vertical_and_horizontal_valid(self):
        self.assertEqual(validate(self.report), self.report)
        self.report.update(full=[0, 0, 2400, 1080], editor=[0, 0, 1180, 1080],
                           companion=[1220, 0, 2400, 1080],
                           full_viewport=[1800, 900], split_viewport=[800, 900])
        self.assertEqual(validate(self.report), self.report)

    def test_requires_platform_mode_and_restoration(self):
        for field in ("multi_window", "restored"):
            for value in (False, 1, "true", None):
                with self.subTest(field=field, value=value), self.assertRaises(ValueError):
                    validate(dict(self.report, **{field: value}))

    def test_rejects_overlap_and_out_of_bounds(self):
        for bounds in ([0, 1100, 1080, 2400], [-1, 1220, 1080, 2400],
                       [0, 1220, 1080, 2401], self.report["full"], [0, 0, 0, 0]):
            with self.subTest(bounds=bounds), self.assertRaises(ValueError):
                validate(dict(self.report, companion=bounds))

    def test_rejects_fake_or_invalid_viewport(self):
        for size in (self.report["full_viewport"], [1081, 490], [1080, 1181], [0, 490], [True, 490]):
            with self.subTest(size=size), self.assertRaises(ValueError):
                validate(dict(self.report, split_viewport=size))

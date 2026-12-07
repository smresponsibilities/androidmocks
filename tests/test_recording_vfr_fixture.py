import unittest
from unittest.mock import patch
from scripts import recording_vfr_fixture as fixture


class RecordingVfrFixtureTests(unittest.TestCase):
    def test_rendered_primaries_and_yellow(self):
        for index,rgb in enumerate(fixture.COLORS):
            self.assertEqual(index,fixture.classify_rendered(rgb))
        self.assertEqual(0,fixture.classify_rendered((230,56,46)))
        self.assertEqual(1,fixture.classify_rendered((136,221,88)))
        self.assertEqual(2,fixture.classify_rendered((39,36,217)))
        self.assertEqual(3,fixture.classify_rendered((224,219,100)))

    def test_ambiguous_and_unsupported_hues_fail(self):
        for rgb in [(0,0,0),(255,255,255),(90,140,90),(150,200,30),
                    (200,30,200),(30,200,200),(200,150,30)]:
            with self.subTest(rgb=rgb), self.assertRaisesRegex(ValueError,"ambiguous"):
                fixture.classify_rendered(rgb)

    def test_original_source_classifier_remains_strict(self):
        for index,rgb in enumerate(fixture.COLORS):
            self.assertEqual(index,fixture.classify(rgb))
        with self.assertRaisesRegex(ValueError,"ambiguous"):
            fixture.classify((136,221,88))

    def test_export_reports_actual_rgb_and_rejects_wrong_order(self):
        pts=[i*1000000//30 for i in range(7)]
        samples=[(230,56,46)]+[(136,221,88)]*3+[(39,36,217)]*2+[(224,219,100)]
        with patch.object(fixture,"probe",return_value=({"width":1280,"height":720},pts)):
            with patch.object(fixture,"sample_rgb",return_value=samples):
                report=fixture.verify_export("unused")
                self.assertEqual(fixture.EXPECTED,report["center_markers"])
                self.assertEqual(samples,report["center_rgb"])
                self.assertEqual([104,-9,56],report["delta_from_nominal_source_rgb"][1])
            wrong=samples.copy()
            wrong[2]=samples[4]
            with patch.object(fixture,"sample_rgb",return_value=wrong):
                with self.assertRaisesRegex(ValueError,"marker order"):
                    fixture.verify_export("unused")

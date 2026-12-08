import unittest
from scripts.filament_driver_evidence import extract


class DriverEvidenceTest(unittest.TestCase):
    def test_matches_app_thread_only(self):
        lines = [
            '12-08 21:11:00.000 1 2 I ActivityManager: Start proc 10:com.androidmocks.app/u0a1 for activity',
            '12-08 21:11:00.001 10 11 I Filament: FEngine resolved backend: OpenGL',
            '12-08 21:11:00.002 10 12 I Filament: [Fake], [Fake], [OpenGL ES 3.1], [OpenGL ES GLSL ES 3.10]',
            '12-08 21:11:00.003 10 11 I Filament: [Google], [ANGLE (SwiftShader)], [OpenGL ES 3.1], [OpenGL ES GLSL ES 3.10]',
        ]
        result = extract(lines)
        self.assertEqual(result['matched_contexts'], 1)
        self.assertEqual(result['drivers'][0]['renderer'], 'ANGLE (SwiftShader)')
        self.assertNotIn('Fake', str(result))

    def test_reused_pid_cannot_inherit_backend(self):
        lines = [
            '12-08 21:11:00.000 1 2 I ActivityManager: Start proc 10:com.androidmocks.app/u0a1 for activity',
            '12-08 21:11:00.001 10 11 I Filament: FEngine resolved backend: OpenGL',
            '12-08 21:11:00.002 1 2 I ActivityManager: Start proc 10:other.app/u0a2 for activity',
            '12-08 21:11:00.003 10 11 I Filament: [Google], [ANGLE], [OpenGL ES 3.1], [OpenGL ES GLSL ES 3.10]',
        ]
        with self.assertRaises(ValueError):
            extract(lines)

    def test_rejects_unattributed_or_wrong_backend(self):
        driver = '12-08 21:11:00.003 10 11 I Filament: [Google], [ANGLE], [OpenGL ES 3.1], [OpenGL ES GLSL ES 3.10]'
        with self.assertRaises(ValueError):
            extract([driver])
        with self.assertRaises(ValueError):
            extract(['12-08 21:11:00.000 1 2 I ActivityManager: Start proc 10:com.androidmocks.app/u0a1 for activity',
                     '12-08 21:11:00.001 10 11 I Filament: FEngine resolved backend: Vulkan', driver])

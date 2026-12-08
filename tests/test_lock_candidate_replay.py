"""Host dry run of the real shell harness; the fake runner is not Gradle evidence."""
import os
import subprocess
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
FAKE = '''#!/usr/bin/env python3
import json, os, sys
from pathlib import Path
args = sys.argv[1:]
generation = '--write-locks' in args
out = Path(next(v.split('=', 1)[1] for v in args if v.startswith('-Dandroidmocks.utp.output=')))
mode = os.environ['FAKE_GRADLE_MODE']
if generation:
    assert '--write-verification-metadata' in args
    assert '--dependency-verification' not in args
    for name in ('gradle', 'app', 'core-model'):
        Path(name).mkdir(exist_ok=True)
    Path('app/gradle.lockfile').write_text('a:b:1=debugRuntimeClasspath\\n')
    Path('core-model/gradle.lockfile').write_text('x:y:1=runtimeClasspath\\n')
    Path('buildscript-gradle.lockfile').write_text('x:y:2=classpath\\n')
    Path('gradle/verification-metadata.xml').write_text('<verification-metadata><configuration><verify-metadata>true</verify-metadata></configuration><components><component group="a" name="b" version="1"><artifact name="b.jar"><sha256 value="'+'a'*64+'"/></artifact></component></components></verification-metadata>')
    if mode == 'missing':
        Path('app/gradle.lockfile').unlink()
else:
    assert '--write-verification-metadata' not in args and '--write-locks' not in args
    assert '--dependency-verification' in args and 'strict' in args
    assert '--rerun-tasks' in args and '--no-build-cache' in args
    if mode == 'failure':
        sys.exit(3)
    if mode == 'mutation':
        Path('app/gradle.lockfile').write_text('a:b:2=debugRuntimeClasspath\\n')
out.write_text(json.dumps({'debugRuntimeClasspath': ['a:b:2' if not generation and mode == 'drift' else 'a:b:1']}))
'''


class LockReplayDryRunTest(unittest.TestCase):
    def execute(self, mode):
        with tempfile.TemporaryDirectory() as temp:
            parent = Path(temp)
            candidate, out = parent / 'candidate with spaces', parent / 'evidence with spaces'
            candidate.mkdir()
            (candidate / 'settings.gradle.kts').touch()
            runner = candidate / 'gradlew'
            runner.write_text(FAKE)
            runner.chmod(0o755)
            result = subprocess.run(['bash', str(ROOT / 'scripts/collect_lock_candidate.sh'),
                                     str(candidate), str(out)], cwd=ROOT,
                                    env={**os.environ, 'FAKE_GRADLE_MODE': mode},
                                    capture_output=True, text=True, timeout=15)
            self.assertEqual((out / 'README.txt').exists(), mode == 'ok', result.stdout + result.stderr)
            self.assertEqual(result.returncode == 0, mode == 'ok', result.stdout + result.stderr)
            if mode == 'ok':
                self.assertEqual((out / 'generated-graphs.json').read_bytes(),
                                 (out / 'replayed-graphs.json').read_bytes())
                self.assertEqual(subprocess.run(['sha256sum', '-c', 'SHA256SUMS'], cwd=out,
                                                capture_output=True).returncode, 0)

    def test_success(self):
        self.execute('ok')

    def test_reject_drift(self):
        self.execute('drift')

    def test_reject_mutation(self):
        self.execute('mutation')

    def test_reject_missing_lock(self):
        self.execute('missing')

    def test_reject_failed_replay(self):
        self.execute('failure')

    def test_shell_syntax(self):
        for script in sorted((ROOT / 'scripts').glob('*.sh')):
            with self.subTest(script=script.name):
                subprocess.run(['bash', '-n', str(script)], check=True)

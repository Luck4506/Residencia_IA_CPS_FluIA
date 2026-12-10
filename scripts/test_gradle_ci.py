"""Verifica a política de retry sem rede, Gradle, SDK ou credenciais."""
from pathlib import Path
import os
import subprocess
import tempfile
import unittest

SCRIPT = Path(__file__).with_name('gradle_ci.sh').resolve()

class GradleRetryTest(unittest.TestCase):
    def run_stub(self, message, recover):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            fake = root / 'gradlew'
            fake.write_text('''#!/usr/bin/env python3
import os
from pathlib import Path
p = Path(os.environ['COUNT_FILE'])
n = int(p.read_text()) + 1 if p.exists() else 1
p.write_text(str(n))
print(os.environ['FAIL_MESSAGE'])
raise SystemExit(0 if os.environ['RECOVER'] == '1' and n == 2 else 7)
''')
            fake.chmod(0o700)
            env = dict(os.environ, GRADLE_EXECUTABLE=str(fake), COUNT_FILE=str(root/'count'),
                       FAIL_MESSAGE=message, RECOVER=str(int(recover)), RUNNER_TEMP=str(root),
                       FLUIA_GRADLE_RETRY_DELAY_SECONDS='0')
            result = subprocess.run(['bash', str(SCRIPT), 'help'], env=env, capture_output=True, text=True)
            return result.returncode, int((root/'count').read_text())

    def test_plugin_resolution_recovers_once(self):
        self.assertEqual((0, 2), self.run_stub('could not resolve plugin artifact', True))

    def test_persistent_network_failure_stays_failed(self):
        self.assertEqual((7, 2), self.run_stub('Could not GET Maven resource', False))

    def test_test_failure_never_retries(self):
        self.assertEqual((7, 1), self.run_stub('There were failing tests', True))

    def test_compiler_failure_never_retries(self):
        self.assertEqual((7, 1), self.run_stub('Compilation error: unresolved reference', True))

if __name__ == '__main__':
    unittest.main()

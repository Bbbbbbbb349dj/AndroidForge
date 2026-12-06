"""Run all methods in pure common test classes against their unmodified production code.

No Android stand-ins: only kotlin.test.Test annotations are removed for a CLI runner,
which invokes every annotated method on a fresh instance. Full Android/Gradle host
suite remains authoritative for integration and still includes these exact tests.
"""
import os
from pathlib import Path
import re
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
BASE = Path('com/nuvio/app/features/player')
CASES = ('MediaResponseValidation', 'PlaybackStartupProgress', 'PlaybackStallResume', 'MatroskaStartupPlan')


def main():
    kotlin = Path(os.environ['KOTLIN_HOME'])
    java = Path(os.environ['JAVA_HOME']) / 'bin/java'
    jars = [kotlin / 'lib/kotlin-test.jar', kotlin / 'lib/kotlinx-coroutines-core-jvm.jar']
    for path in [java, kotlin / 'lib/kotlin-compiler.jar', *jars]:
        if not path.is_file():
            raise SystemExit(f'Required tool missing: {path}')
    classpath = os.pathsep.join(map(str, jars))
    with tempfile.TemporaryDirectory(prefix='protocol-checks-') as directory:
        work = Path(directory)
        sources = [ROOT / 'composeApp/src/commonMain/kotlin' / BASE / f'{name}.kt'
                   for name in ('MatroskaChapterParser', 'PlayerChapter')]
        calls = []
        for case in CASES:
            sources.append(ROOT / 'composeApp/src/commonMain/kotlin' / BASE / f'{case}.kt')
            tests = (ROOT / 'composeApp/src/commonTest/kotlin' / BASE / f'{case}Test.kt').read_text()
            methods = re.findall(r'@Test\s+fun\s+(\w+)\(', tests)
            if not methods:
                raise SystemExit(f'No test methods detected in {case}')
            calls += [f'{case}Test().{method}(); println("PASS {case}Test.{method}")' for method in methods]
            path = work / f'{case}Test.kt'
            path.write_text(tests.replace('import kotlin.test.Test\n', '').replace('@Test', ''))
            sources.append(path)
        runner = work / 'ProtocolChecks.kt'
        runner.write_text('package com.nuvio.app.features.player\nfun main() {\n' + '\n'.join(calls)
                          + f'\nprintln("{len(calls)} production protocol/state tests passed")\n}}\n')
        sources.append(runner)
        output = work / 'checks.jar'
        subprocess.run([str(java), '-jar', str(kotlin / 'lib/kotlin-compiler.jar'),
                        '-cp', classpath, *map(str, sources), '-include-runtime', '-d', str(output)], check=True, cwd=ROOT)
        subprocess.run([str(java), '-cp', str(output) + os.pathsep + classpath,
                        'com.nuvio.app.features.player.ProtocolChecksKt'], check=True, cwd=ROOT)


if __name__ == '__main__':
    main()

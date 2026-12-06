"""Run protocol/state tests with the real project dependencies and Kotlin plugin.

Playback deadlines now depend on persisted serializable settings. Compiling a hand-
selected list with an older standalone compiler omitted those real dependencies.
Use Gradle's host-test target instead; no source rewriting or Android stand-ins.
This focused run supplements, and does not replace, the unfiltered host suite.
"""
from pathlib import Path
import subprocess

ROOT = Path(__file__).resolve().parents[1]
CASES = ('MediaResponseValidation', 'PlaybackStartupProgress', 'PlaybackStallResume', 'MatroskaStartupPlan')


def main():
    command = [str(ROOT / 'gradlew'), '-Pnuvio.android.distribution=full',
               '-Pnuvio.apk.abis=arm64-v8a', ':composeApp:testAndroidHostTest',
               '--no-daemon', '--stacktrace', '--max-workers=2']
    for case in CASES:
        command += ['--tests', f'com.nuvio.app.features.player.{case}Test']
    subprocess.run(command, check=True, cwd=ROOT)


if __name__ == '__main__':
    main()

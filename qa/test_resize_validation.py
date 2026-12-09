"""Guard the headless resize harness, not a substitute for its native execution."""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]


class ResizeHarnessGuards(unittest.TestCase):
    def test_all_native_engines_and_each_resize_mode_are_exercised(self):
        test = (ROOT / 'androidApp/src/androidTest/kotlin/com/nuvio/android/VideoResizeRenderingTest.kt').read_text()
        for engine in ('ExoPlayer', 'VLC', 'Libmpv', 'AndroidNative'):
            self.assertIn('exercise(AndroidPlaybackEngine.' + engine + ')', test)
        for mode in ('Fit', 'Zoom', 'Fill', 'Original'):
            self.assertIn('PlayerResizeMode.' + mode, test)
        for fragment in ('assertSame(', 'sessionId', 'getAudioTracks()', 'getSubtitleTracks()',
                         'SCREEN_ORIENTATION_LANDSCAPE', 'SCREEN_ORIENTATION_PORTRAIT',
                         'renderedWidthPx', 'explicit-encoded-bar-crop'):
            self.assertIn(fragment, test)

    def test_resize_runner_does_not_capture_or_operate_on_player330(self):
        script = (ROOT / 'scripts/run_video_resize_matrix.sh').read_text()
        commands = '\n'.join(line for line in script.splitlines() if not line.lstrip().startswith('#'))
        for forbidden in ('screencap', 'screenrecord', 'pm clear', 'uninstall', 'player330', 'appium'):
            self.assertNotIn(forbidden, commands.lower())
        self.assertIn("package: name='com.nuviodebug.com'", script)
        self.assertNotIn('dump badging "$APP" | grep -q', commands)
        self.assertIn('resize-app-metadata.txt', commands)
        self.assertIn("grep -q 'OK (1 test)'", script)
        self.assertIn('logcat -d -b crash', script)

    def test_focused_host_check_is_explicit_and_default_stays_full(self):
        workflow = (ROOT / '.github/workflows/repository-qa.yml').read_text()
        self.assertIn('interface_controls_only:', workflow)
        self.assertIn("inputs.interface_controls_only }}' == true", workflow)
        self.assertIn('tests=()', workflow)
        self.assertIn('NOT full-suite acceptance', workflow)
        self.assertNotIn('-Pnuvio.testSuite=', workflow)

    def test_generated_media_is_synthetic_with_real_audio_and_subtitle_tracks(self):
        generator = (ROOT / 'qa/generate_resize_fixtures.py').read_text()
        for fragment in ('testsrc2', 'sine=frequency=440', 'sine=frequency=880', 'mov_text',
                         "'16x9'", "'21x9'", "'4x3'", "'encoded-bars'", 'drawbox='):
            self.assertIn(fragment, generator)
        self.assertNotIn('requests.get', generator)


if __name__ == '__main__':
    unittest.main()

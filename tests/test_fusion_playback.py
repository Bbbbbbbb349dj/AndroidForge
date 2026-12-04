"""Offline JVM checks of production policies; not an Android or native build."""
import pathlib
import shutil
import subprocess
import tempfile
import unittest

ROOT = pathlib.Path(__file__).resolve().parents[1]
PLAYER = ROOT / 'composeApp/src/commonMain/kotlin/com/nuvio/app/features/player'
HARNESS = r'''
package com.nuvio.app.features.player
fun main() {
    var n = 0
    fun checkCase(ok: Boolean, name: String) { check(ok) { name }; n++ }
    fun resolve(name: String, mode: AndroidPlaybackEngine = AndroidPlaybackEngine.Auto, id: String? = null) =
        resolveAutoPlaybackEngine(mode, id, name, null, null, null, emptyList(), null)
    val exo = AndroidPlaybackEngine.ExoPlayer
    val mpv = AndroidPlaybackEngine.Libmpv
    val vlc = AndroidPlaybackEngine.Vlc
    for (s in listOf("film.VVC.mkv", "film.H.266.mkv", "film.VC-1.mkv", "film.Xvid.avi", "film.TrueHD.mkv", "film.DTS-HD.mkv", "film.DTS:X.mkv", "film.REMUX.mkv", "film.m2ts", "film.wmv")) {
        checkCase(resolve(s) == mpv, "broad compatibility: $s")
    }
    for (s in listOf("film.HDR10.REMUX.mkv", "film.DV.TrueHD.mkv", "film.Dolby Vision.mkv")) checkCase(resolve(s) == exo, "native HDR: $s")
    for (s in listOf("film.h264.mp4", "film.hevc.mkv", "film.DVDRip.mkv", "film.remuxed.mkv")) checkCase(resolve(s) == exo, "ordinary media: $s")
    checkCase(resolve("film.REMUX.mkv", exo) == null, "explicit engine retained")
    checkCase(resolve("film.mkv", id = "mal:1") == mpv, "anime route retained")
    for (start in listOf(exo, mpv, vlc)) {
        var current = start
        val seen = mutableSetOf(current)
        repeat(2) {
            current = nextLocalRecoveryEngine(current, seen) ?: error("missing recovery")
            checkCase(seen.add(current), "no repeat: $start")
        }
        checkCase(nextLocalRecoveryEngine(current, seen) == null, "bounded fallback: $start")
    }
    for ((ram, expected) in listOf(512 to 32, 4096 to 128, 8192 to 256, 16384 to 256)) {
        checkCase(PlaybackStartupPolicy.mpvForwardCacheMb(ram) == expected, "cache $ram")
        checkCase(PlaybackStartupPolicy.mpvBackCacheMb(ram) == expected / 4, "back cache $ram")
    }
    checkCase(PlaybackStartupPolicy.localStartBufferMs < PlaybackStartupPolicy.startBufferMs, "local startup")
    val g = FirstVideoFrameGuard()
    for (i in 0..7) checkCase(!g.sample(1, i * 1000L, true), "before threshold $i")
    checkCase(g.sample(1, 8000, true), "first frame timeout")
    checkCase(!g.sample(1, 9000, true), "only one error per attempt")
    g.onRendered(2)
    for (i in 0..10) checkCase(!g.sample(2, i * 1000L, true), "rendered video $i")
    for (i in 0..10) checkCase(!g.sample(3, 1000, true), "stationary timeline $i")
    for (i in 0..10) checkCase(!g.sample(4, i * 1000L, false), "ineligible surface $i")
    checkCase(!g.sample(5, 0, true), "new attempt")
    checkCase(!g.sample(5, 20000, true), "seek is not progress")
    println("PASS: $n production-policy assertions")
}
'''

class FusionPlaybackTest(unittest.TestCase):
    def test_production_policies(self):
        compiler = shutil.which('kotlinc')
        java = shutil.which('java')
        if not compiler or not java:
            self.skipTest('Local kotlinc and Java required')
        with tempfile.TemporaryDirectory() as tmp:
            work = pathlib.Path(tmp)
            models = (PLAYER / 'PlayerModels.kt').read_text()
            enum = models.split('enum class AndroidPlaybackEngine(', 1)[1].split('\nenum class AndroidLibmpv', 1)[0]
            (work / 'Engine.kt').write_text('package com.nuvio.app.features.player\nenum class AndroidPlaybackEngine(' + enum)
            (work / 'Main.kt').write_text(HARNESS)
            jar = work / 'checks.jar'
            result = subprocess.run([compiler, str(work/'Engine.kt'), str(work/'Main.kt'), str(PLAYER/'AutoPlaybackEngineResolver.kt'), str(PLAYER/'PlaybackStartupPolicy.kt'), '-include-runtime', '-d', str(jar)], capture_output=True, text=True)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            result = subprocess.run([java, '-jar', str(jar)], capture_output=True, text=True)
            print(result.stdout)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)

    def test_source_wiring(self):
        android = ROOT / 'composeApp/src/androidMain/kotlin/com/nuvio/app/features'
        player = (android/'player/PlayerEngine.android.kt').read_text()
        scheduler = (android/'downloads/AndroidDownloadScheduler.kt').read_text()
        service = (android/'downloads/DownloadsTransferJobService.kt').read_text()
        self.assertIn('firstFrameWatchdog.cancel()', player)
        self.assertIn('firstVideoFrameGuard.onRendered(playbackDiagnostics.attempt)', player)
        self.assertIn('AndroidLibmpvVideoOutput.Cinema', player)
        self.assertIn('CoroutineStart.LAZY', scheduler)
        self.assertIn('ForegroundRun(transfer.generation, run)', scheduler)
        self.assertIn('foregroundRuns.remove(fileName, owner)', scheduler)
        self.assertIn('scheduler.markUserStopped(transfer)', service)
        self.assertNotIn('scheduler.reschedule(fileName)', service)

if __name__ == '__main__':
    unittest.main(verbosity=2)

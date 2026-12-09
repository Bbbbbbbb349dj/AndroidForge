"""Isolated JVM checks of production pure logic. Not an Android/GL/device test.

Run with JAVA_HOME and KOTLIN_HOME pointing to local tools. No downloads or CI runs.
Android/Compose dependencies are replaced only at the boundary; the shader parser,
planner methods, resolver, source matcher and prefix appender come from the working tree.
"""
import os
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
PLAYER = ROOT / 'composeApp/src/androidMain/kotlin/com/nuvio/app/features/player/anime'
COMMON = ROOT / 'composeApp/src/commonMain/kotlin/com/nuvio/app/features'
DOWNLOAD = ROOT / 'composeApp/src/androidMain/kotlin/com/nuvio/app/features/downloads'


class LatestFixesTest(unittest.TestCase):
    def test_production_pure_kotlin(self):
        java = Path(os.environ['JAVA_HOME']) / 'bin/java'
        compiler = Path(os.environ['KOTLIN_HOME']) / 'lib/kotlin-compiler.jar'
        (ROOT / '.cache').mkdir(exist_ok=True)
        with tempfile.TemporaryDirectory(dir=ROOT / '.cache') as directory:
            work = Path(directory)
            def write(name, text):
                (work / name).write_text(text)
            write('Parser.kt', (PLAYER / 'MpvUserShader.kt').read_text())
            write('Tracker.kt', (PLAYER / 'AnimeShaderStatusTracker.kt').read_text())
            shader_tests = (ROOT / 'composeApp/src/androidHostTest/kotlin/com/nuvio/app/features/player/anime/MpvUserShaderTest.kt').read_text()
            write('ShaderTests.kt', shader_tests.replace('import kotlin.test.Test\n', '').replace('    @Test\n', '').replace('src/androidMain/assets/', 'composeApp/src/androidMain/assets/'))
            effect = (PLAYER / 'AnimeShaderEffect.kt').read_text()
            methods = effect.split('    companion object {', 1)[1].split('\n}\n\n@UnstableApi', 1)[0]
            write('ShaderCode.kt', 'package com.nuvio.app.features.player.anime\ninternal const val ANIME_PASS_VERTEX_SHADER' + effect.split('internal const val ANIME_PASS_VERTEX_SHADER', 1)[1])
            write('Plan.kt', 'package com.nuvio.app.features.player.anime\nimport kotlin.math.*\ninternal class AnimeShaderEffect { companion object {' + methods + '\n}\n')
            shaders = (PLAYER / 'AnimeShaders.kt').read_text()
            write('Shaders.kt', 'package com.nuvio.app.features.player.anime\nobject AnimeShaders { fun withMinimumUpscaleTarget(source: String): String = source }')
            write('Preference.kt', (COMMON / 'downloads/BatchSourcePreference.kt').read_text())
            write('Appender.kt', (DOWNLOAD / 'VerifiedDownloadAppender.kt').read_text())
            sink = (DOWNLOAD / 'AndroidDownloadSink.kt').read_text().split('internal interface DownloadSink', 1)[1].split('internal class DocumentDownloadSink', 1)[0]
            write('Sink.kt', 'package com.nuvio.app.features.downloads\nimport java.io.*\ninternal interface DownloadSink' + sink + '\ninternal class DownloadResumeException(message: String) : IOException(message)\ninternal fun com.nuvio.app.features.streams.StreamItem.matchesBatchProvider(id: String?, name: String): Boolean = if (!id.isNullOrBlank()) addonId == id else addonName.equals(name, true)\n')
            models = (COMMON / 'player/PlayerModels.kt').read_text()
            engine = models.split('enum class AndroidPlaybackEngine(', 1)[1].split('\nenum class AndroidLibmpv', 1)[0]
            status = models.split('data class AnimeEnhancementStatus(', 1)[1].split('data class PlayerChapter', 1)[0]
            write('Engine.kt', 'package com.nuvio.app.features.player\nenum class AndroidPlaybackEngine(' + engine + '\ndata class AnimeEnhancementStatus(' + status)
            write('Resolver.kt', (COMMON / 'player/AutoPlaybackEngineResolver.kt').read_text())
            choices = (COMMON / 'settings/PlaybackSettingsModel.kt').read_text().split('internal fun availablePlaybackEngines', 1)[1]
            write('Choices.kt', 'package com.nuvio.app.features.settings\nimport com.nuvio.app.features.player.AndroidPlaybackEngine\ninternal fun availablePlaybackEngines' + choices)
            write('Boundary.kt', '''package com.nuvio.app.features.streams
 data class StreamItem(val addonId: String, val addonName: String, val name: String? = null, val sourceName: String? = null, val title: String? = null, val description: String? = null, val url: String? = null, val audio: String? = null)
 object StreamBadgePresentation { fun audioVariantOf(stream: StreamItem): String? = stream.audio }
''')
            write('Main.kt', HARNESS)
            result = subprocess.run([str(java), '-jar', str(compiler), '-cp', str(compiler.parent / 'kotlin-test.jar'), *map(str, work.glob('*.kt')), '-include-runtime', '-d', str(work / 'checks.jar')], cwd=ROOT, capture_output=True, text=True)
            self.assertEqual(0, result.returncode, result.stdout + result.stderr)
            result = subprocess.run([str(java), '-cp', str(work / 'checks.jar') + os.pathsep + str(compiler.parent / 'kotlin-test.jar'), 'MainKt'], cwd=ROOT, capture_output=True, text=True)
            print(result.stdout)
            self.assertEqual(0, result.returncode, result.stdout + result.stderr)

    def test_runtime_wiring(self):
        runtime = (COMMON / 'player/PlayerScreenRuntimeUi.kt').read_text()
        self.assertIn('animeContent = isAnimePlayback', runtime)
        self.assertIn('animeEnhancementStatus = playbackSnapshot.animeEnhancement', runtime)
        android = (ROOT / 'composeApp/src/androidMain/kotlin/com/nuvio/app/features/player/PlayerEngine.android.kt').read_text()
        self.assertIn('builtPlayer.setVideoEffects(', android)
        self.assertRegex(android, r'discSnapshot\.copy\(\s*animeEnhancement = animeStatus,\s*startupProgress = startupProgress\.snapshot\(\)\s*[,)]')
        self.assertIn('PlaybackTransferStats.append(discSnapshot.mediaInfoJson, startupProgress.snapshot())', android)
        current = (COMMON / 'settings/PlaybackPlayerSettings.kt').read_text()
        self.assertIn('availablePlaybackEngines(', current)
        self.assertNotIn('AndroidPlaybackEngine.CloudStream', current)
        self.assertNotIn('AndroidPlaybackEngine.Vlc', current)
        self.assertIn('AndroidPlaybackEngine.Libmpv', current)
        transfer = (DOWNLOAD / 'AndroidDownloadTransfer.kt').read_text()
        self.assertIn('VerifiedDownloadAppender(sink, verifyPrefix = !canResume)', transfer)
        self.assertNotIn('sink.open(append = canResume)', transfer)
        scheduler = (DOWNLOAD / 'AndroidDownloadScheduler.kt').read_text()
        # Unknown server totals must clear stale estimates, not retain a different source's size.
        self.assertEqual(2, scheduler.count('totalBytes = total'))
        self.assertNotIn('total ?: it.item.totalBytes', scheduler)
        dialog = (COMMON / 'details/components/BatchDownloadDialog.kt').read_text()
        self.assertIn('Use same source for all episodes', dialog)
        self.assertIn('BatchDownloadCoordinator.applySourceToAllEpisodes(', dialog)
        shader = (PLAYER / 'AnimeShaderEffect.kt').read_text()
        draw = shader.split('override fun drawFrame', 1)[1]
        self.assertLess(draw.index('GlUtil.checkGlError()'), draw.index('statusTracker?.publish'))


HARNESS = r'''
import com.nuvio.app.features.player.anime.*
import com.nuvio.app.features.player.*
import com.nuvio.app.features.downloads.*
import com.nuvio.app.features.streams.*
import com.nuvio.app.features.settings.availablePlaybackEngines
import java.io.File

fun main() {
 var count = 0
 val shaderTests = MpvUserShaderTest()
 for (method in shaderTests.javaClass.declaredMethods.filter { java.lang.reflect.Modifier.isPublic(it.modifiers) && it.parameterCount == 0 && !it.isSynthetic }) {
   method.invoke(shaderTests)
   count++
 }
 fun checkCase(ok: Boolean, name: String) { check(ok) { name }; count++ }
 val source = File("composeApp/src/androidMain/assets/anime4k/Anime4K_Upscale_CNN_x2_S.glsl").readText()
 val passes = MpvUserShaderParser.parse(AnimeShaders.withMinimumUpscaleTarget(source))
 checkCase(passes.size == 5, "all CNN passes parsed")
 for ((w,h) in listOf(640 to 360, 1280 to 720, 1920 to 1080, 2560 to 1440, 3200 to 1800)) {
   val p = AnimeShaderEffect.planFor(passes,w,h,2400,1080)
   checkCase(p.outputSize == MpvTextureSize(1920,1080), "screen output for $w x $h")
   checkCase(p.passes.size == (if(w < 1600) 5 else 0), "CNN gated at $w x $h")
 }
 checkCase(AnimeShaderEffect.planFor(passes,1080,1920,2400,1080).outputSize == MpvTextureSize(1080,1920), "portrait")
 checkCase(AnimeShaderEffect.planFor(passes,1440,1080,2400,1080).outputSize == MpvTextureSize(1440,1080), "4:3 aspect preserved")
 checkCase(AnimeShaderEffect.planFor(passes,3840,2160,2400,1080).passes.isEmpty(), "native4K not upscaled on smaller display")
 checkCase(AnimeShaderEffect.planFor(passes,7680,4320,2400,1080).outputSize == MpvTextureSize(1920,1080), "8K downscaled to screen")
 checkCase(AnimeShaderEffect.planFor(emptyList(),1920,1080,2400,1080).outputSize == MpvTextureSize(1920,1080), "off unchanged")
 val shadersRoot = File("composeApp/src/androidMain/assets/anime4k")
 val restore = listOf("Anime4K_Restore_CNN_S.glsl", "Anime4K_Darken_HQ.glsl", "Anime4K_Thin_HQ.glsl").flatMap { MpvUserShaderParser.parse(File(shadersRoot,it).readText()) }
 val sharpen = MpvUserShaderParser.parse(File(shadersRoot,"Nuvio_Line_Sharpen.glsl").readText())
 for ((w,h) in listOf(1280 to 720,1920 to 1080)) {
   val plan = AnimeShaderEffect.planFor(restore + passes + sharpen,w,h,2400,1080)
   val reads = shaderTextureLastReads(plan.passes)
   data class Slot(val size: MpvTextureSize,val high: Boolean,var expiry: Int)
   val pool = mutableListOf<Slot>()
   plan.passes.forEachIndexed { index, pass ->
     if (index != plan.passes.lastIndex || pass.target != "MAIN" || pass.size != plan.outputSize) {
       val slot = pool.firstOrNull { it.expiry < index && it.size == pass.size && it.high == (pass.target != "MAIN") }
         ?: Slot(pass.size,pass.target != "MAIN",index).also { pool += it }
       slot.expiry = reads[index]
     }
   }
   val bytes = pool.sumOf { it.size.width.toLong()*it.size.height*(if(it.high) 8 else 4) } + plan.outputSize.width.toLong()*plan.outputSize.height*4*3
   checkCase(bytes <= 256L*1024*1024,"combined sharpen/upscale scratch pool fits budget at $w")
   checkCase(reads.last() == plan.passes.size,"final MAIN survives through resampling")
 }
 checkCase(availablePlaybackEngines(true).contains(AndroidPlaybackEngine.CloudStream), "CloudStream settings option")
 checkCase(!availablePlaybackEngines(false).contains(AndroidPlaybackEngine.CloudStream), "store gating")
 checkCase(availablePlaybackEngines(true).contains(AndroidPlaybackEngine.Vlc), "VLC retained")
 fun resolve(setting: AndroidPlaybackEngine, enabled: Boolean) = resolveAutoPlaybackEngine(setting,"kitsu:1",null,null,null,null,emptyList(),null,enabled)
 checkCase(resolve(AndroidPlaybackEngine.Auto,true) == AndroidPlaybackEngine.ExoPlayer, "Auto selects effect-capable engine")
 checkCase(resolve(AndroidPlaybackEngine.Auto,false) == AndroidPlaybackEngine.Libmpv, "old auto behavior retained when off")
 checkCase(resolve(AndroidPlaybackEngine.Libmpv,true) == null, "explicit engine never overridden")
 val ep1 = StreamItem("addon-a","Extension","Release S01E01 1080p","Host A",url="https://cdn/e1",audio="SUB")
 val pref = BatchSourcePreference.from(ep1)
 val ep2 = ep1.copy(name="Release S01E02 1080p",url="https://cdn/e2")
 checkCase(pref.matches(ep2) && ep2.url != ep1.url,"same source, episode-specific links")
 checkCase(!pref.matches(ep2.copy(sourceName="Host B")),"not merely same extension")
 checkCase(!pref.matches(ep2.copy(addonId="addon-b")),"provider identity")
 checkCase(!pref.matches(ep2.copy(name="Other S01E02 1080p")),"release identity")
 checkCase(!pref.matches(ep2.copy(name="Release S01E02 720p")),"quality identity")
 checkCase(!pref.matches(ep2.copy(audio="DUB")),"audio identity")
 val unlabelled = ep1.copy(sourceName=null)
 checkCase(!BatchSourcePreference.from(unlabelled).matches(unlabelled.copy(url="https://different-host/e2")), "host identity when labels are absent")
 val root = kotlin.io.path.createTempDirectory("hls-tests").toFile()
 try {
   val file = File(root,"partial"); file.writeText("old prefix")
   VerifiedDownloadAppender(FileDownloadSink(file),true).use {
     it.write("old ".toByteArray()); it.write("prefix plus suffix".toByteArray()); it.finish()
   }
   checkCase(file.readText() == "old prefix plus suffix","missing checkpoint prefix replay")
   val before = file.readBytes()
   var failed = false
   try { VerifiedDownloadAppender(FileDownloadSink(file),true).use { it.write("changed".toByteArray()) } } catch (_: DownloadResumeException) { failed = true }
   checkCase(failed && file.readBytes().contentEquals(before),"changed prefix never truncates")
   failed = false
   try { VerifiedDownloadAppender(FileDownloadSink(file),true).use { it.write("old".toByteArray()); it.finish() } } catch (_: java.io.IOException) { failed = true }
   checkCase(failed && file.readBytes().contentEquals(before),"shorter replay never completes or truncates")
   VerifiedDownloadAppender(FileDownloadSink(file),false).use { it.write(" resumed".toByteArray()); it.finish() }
   checkCase(file.readText() == "old prefix plus suffix resumed","valid checkpoint appends")
   val large = ByteArray(200_000) { (it % 251).toByte() }; file.writeBytes(large)
   VerifiedDownloadAppender(FileDownloadSink(file),true).use { it.write(large + byteArrayOf(1,2,3)); it.finish() }
   checkCase(file.readBytes().contentEquals(large + byteArrayOf(1,2,3)),"comparison crosses buffers")
   file.delete()
   VerifiedDownloadAppender(FileDownloadSink(file),true).use { it.write("new".toByteArray()); it.finish() }
   checkCase(file.readText() == "new","new file starts clean")
 } finally { root.deleteRecursively() }
 println("$count isolated production Kotlin assertions passed; Android/GL boundary not exercised")
}
'''

if __name__ == '__main__':
    unittest.main()

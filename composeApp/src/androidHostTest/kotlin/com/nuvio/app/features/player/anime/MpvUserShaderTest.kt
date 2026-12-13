package com.nuvio.app.features.player.anime

import com.nuvio.app.features.player.AnimeEnhancementStatus
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MpvUserShaderTest {
    private fun shader(name: String): List<MpvUserShaderPass> =
        MpvUserShaderParser.parse(File("src/androidMain/assets/anime4k/$name").readText())

    private val upscale = MpvUserShaderParser.parse(
        AnimeShaders.withMinimumUpscaleTarget(
            File("src/androidMain/assets/anime4k/Anime4K_Upscale_CNN_x2_S.glsl").readText(),
        ),
    )
    private val restore = shader("Anime4K_Restore_CNN_S.glsl")
    private val finalSharpen = shader("Nuvio_Line_Sharpen.glsl")
    private val darken = shader("Anime4K_Darken_HQ.glsl")
    private val thin = shader("Anime4K_Thin_HQ.glsl")

    @Test
    fun preservesUpstreamScreenRatioGate() {
        assertEquals(5, upscale.size)
        assertTrue(upscale.all { it.condition == "OUTPUT.w MAIN.w / 1.200 > OUTPUT.h MAIN.h / 1.200 > *" })
        assertEquals(4, restore.size)
    }

    @Test
    fun smallVideoUsesCnnButOutputNeverForces4k() {
        val plan = AnimeShaderEffect.planFor(restore + upscale, 1280, 720, 2400, 1080)
        assertEquals(9, plan.passes.size)
        assertEquals(MpvTextureSize(1920, 1080), plan.outputSize)
    }

    @Test
    fun nativeScreenVideoSkipsCnn() {
        val plan = AnimeShaderEffect.planFor(upscale, 1920, 1080, 2400, 1080)
        assertTrue(plan.passes.isEmpty())
        assertEquals(MpvTextureSize(1920, 1080), plan.outputSize)
    }

    @Test
    fun higherResolutionInputIsBoundedByDisplay() {
        for (width in listOf(2560, 3840, 7680)) {
            val plan = AnimeShaderEffect.planFor(upscale, width, width * 9 / 16, 2400, 1080)
            assertTrue(plan.passes.isEmpty())
            assertEquals(MpvTextureSize(width, width * 9 / 16), plan.outputSize)
        }
    }

    @Test
    fun portraitKeepsAspectWithoutForcing4k() {
        val plan = AnimeShaderEffect.planFor(upscale, 720, 1280, 2400, 1080)
        assertEquals(MpvTextureSize(1080, 1920), plan.outputSize)
    }

    @Test
    fun shaderAlphaAndTextureOrientationAreRetained() {
        val plan = AnimeShaderEffect.planFor(upscale, 1280, 720, 2400, 1080)
        assertTrue(animePassFragmentShader(plan.passes.first()).contains("nuvioFragColor = hook();"))
        assertTrue(animePassFragmentShader(plan.passes.last()).contains("nuvioFragColor = vec4(hook().rgb, 1.0);"))
    }

    @Test
    fun reportsActivePassesAndScreenOutput() {
        val plan = AnimeShaderEffect.planFor(restore + upscale, 1280, 720, 2400, 1080)
        assertEquals(AnimeEnhancementStatus(true, true, 1280, 720, 1920, 1080),
            plan.toAnimeEnhancementStatus(MpvTextureSize(1280, 720), restore, upscale))
        assertNull(AnimeShaderEffect.planFor(upscale, 1920, 1080, 2400, 1080)
            .toAnimeEnhancementStatus(MpvTextureSize(1920, 1080), emptyList(), upscale))
    }

    @Test
    fun droppedFramesTriggerOneWaySessionFallback() {
        val tracker = AnimeShaderStatusTracker {}
        tracker.onDroppedFrames(1, 1000)
        assertTrue(!tracker.bypassEffects)
        tracker.onDroppedFrames(10, 1000)
        assertTrue(tracker.bypassEffects)
        tracker.onDroppedFrames(0, 1000)
        assertTrue(tracker.bypassEffects)
    }

    @Test
    fun ignoresStatusClearsFromReplacedPrograms() {
        val updates = mutableListOf<AnimeEnhancementStatus?>()
        val tracker = AnimeShaderStatusTracker { updates += it }
        val oldProgram = Any()
        val newProgram = Any()
        val status = AnimeEnhancementStatus(true, false, 1920, 1080, 1920, 1080)
        tracker.publish(oldProgram, status)
        tracker.publish(newProgram, status)
        tracker.clear(oldProgram)
        assertEquals(listOf<AnimeEnhancementStatus?>(status), updates)
        tracker.clear(newProgram)
        assertEquals(listOf(status, null), updates)
    }

    @Test
    fun keepsLineSharpenAfterCnn() {
        val chain = restore + darken + thin + upscale + finalSharpen
        val plan = AnimeShaderEffect.planFor(chain, 1280, 720, 2400, 1080)
        assertEquals(chain.size, plan.passes.size)
        assertEquals(finalSharpen.single(), plan.passes.last().pass)
        assertEquals(MpvTextureSize(1920, 1080), plan.outputSize)
    }

    @Test
    fun lightweightSharpenNeverResizesOrPretendsToUpscale() {
        val input = MpvTextureSize(1920, 1080)
        val plan = AnimeShaderEffect.planFor(finalSharpen, input.width, input.height, 1280, 576)
        assertEquals(input, plan.outputSize)
        assertEquals(AnimeEnhancementStatus(true, false, 1920, 1080, 1920, 1080),
            plan.toAnimeEnhancementStatus(input, finalSharpen, emptyList()))
        assertEquals(input, AnimeShaderEffect.targetSize(input, 1280, 576))
    }

    @Test
    fun fitsPortraitVideoToTheDisplay() {
        assertEquals(
            MpvTextureSize(1080, 1920),
            AnimeShaderEffect.fitToDisplay(MpvTextureSize(540, 960), 2400, 1080),
        )
    }

    @Test
    fun evaluatesMpvExpressions() {
        val sizes = mapOf("MAIN" to (1280f to 720f), "OUTPUT" to (2560f to 1440f))
        val lookup = { name: String, dimension: Char ->
            sizes[name]?.let { if (dimension == 'w') it.first else it.second }
        }
        assertEquals(1f, MpvUserShaderParser.evaluate("OUTPUT.w MAIN.w / 1.200 > OUTPUT.h MAIN.h / 1.200 > *", lookup))
        assertEquals(2560f, MpvUserShaderParser.evaluate("MAIN.width 2 *", lookup))
        assertEquals(0f, MpvUserShaderParser.evaluate("1 !", lookup))
        assertNull(MpvUserShaderParser.evaluate("MISSING.w", lookup))
        assertNull(MpvUserShaderParser.evaluate("1 +", lookup))
    }

    @Test
    fun rejectsUnsupportedDirectives() {
        assertFailsWith<IllegalArgumentException> {
            MpvUserShaderParser.parse("//!TEXTURE LUT\n//!SIZE 4 4\n//!HOOK MAIN\nvec4 hook() { return vec4(0.0); }\n")
        }
    }
}

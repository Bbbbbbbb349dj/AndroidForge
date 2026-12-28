package com.nuvio.app.features.player

import kotlin.test.*

class VideoResizeGeometryTest {
    @Test fun onlyUnambiguousLabelsRequestAnExactTrack() {
        assertEquals(1080, sourceResolution("Stream 1080P • AVC"))
        assertNull(sourceResolution("720p / 1080p"))
        assertNull(sourceResolution("2026 • Auto"))
    }

    @Test fun fitCoverAndStretchForWideUltrawideAndFourThreeInBothOrientations() {
        listOf(1920f to 1080f, 2520f to 1080f, 1440f to 1080f).forEach { (w,h) ->
            listOf(1920f to 1080f, 1080f to 1920f).forEach { (vw,vh) ->
                val fit = videoRenderSize(w,h,vw,vh,PlayerResizeMode.Fit)
                val cover = videoRenderSize(w,h,vw,vh,PlayerResizeMode.Zoom)
                val stretch = videoRenderSize(w,h,vw,vh,PlayerResizeMode.Fill)
                assertTrue(fit.width <= vw + .1f && fit.height <= vh + .1f)
                assertTrue(cover.width >= vw - .1f && cover.height >= vh - .1f)
                assertEquals(w/h, fit.width/fit.height, .001f)
                assertEquals(w/h, cover.width/cover.height, .001f)
                assertEquals(VideoRenderSize(vw,vh), stretch)
                if (w/h != vw/vh) assertTrue(cover.width > fit.width || cover.height > fit.height)
                assertEquals(VideoRenderSize(w,h), videoRenderSize(w,h,vw,vh,PlayerResizeMode.Original))
            }
        }
    }
    @Test fun gestureCropWorksEvenWithLetterboxPixelsEncodedIntoSameAspectFrame() {
        val before = videoRenderSize(1920f,1080f,1920f,1080f,PlayerResizeMode.Zoom)
        val after = videoRenderSize(1920f,1080f,1920f,1080f,PlayerResizeMode.Zoom,1.35f)
        assertEquals(1920f, before.width)
        assertTrue(after.width > 1920f && after.height > 1080f)
    }
    @Test fun unknownGeometryDoesNotEmitNanTransforms() {
        assertEquals(VideoRenderSize(0f,0f), videoRenderSize(0f,0f,1920f,1080f,PlayerResizeMode.Zoom))
    }
    @Test fun requested1080pAnd4kExamplesUseActualViewport() {
        listOf(1920f to 1080f, 3840f to 2160f).forEach { (w, h) ->
            assertEquals(VideoRenderSize(1920f, 1080f), videoRenderSize(w, h, 2400f, 1080f, PlayerResizeMode.Fit))
            assertEquals(VideoRenderSize(2400f, 1350f), videoRenderSize(w, h, 2400f, 1080f, PlayerResizeMode.Zoom))
            assertEquals(VideoRenderSize(2400f, 1080f), videoRenderSize(w, h, 2400f, 1080f, PlayerResizeMode.Fill))
            assertEquals(VideoRenderSize(w, h), videoRenderSize(w, h, 2400f, 1080f, PlayerResizeMode.Original))
        }
    }
    @Test fun sarIsAppliedBeforeQuarterTurnRotation() {
        assertEquals(VideoRenderSize(1920f, 1080f), effectiveVideoSize(1440f, 1080f, 4f / 3f))
        listOf(90, -90, 270, 450).forEach { rotation ->
            assertEquals(VideoRenderSize(1080f, 1920f), effectiveVideoSize(1440f, 1080f, 4f / 3f, rotation))
        }
    }
    @Test fun ultrawideZoomDoesNotMagnifyAnIntegerRoundedFitRectangle() {
        val output = videoRenderSize(840f, 360f, 1080f, 2400f, PlayerResizeMode.Zoom)
        assertEquals(VideoRenderSize(5600f, 2400f), output)
        val nativeScale = output.width.toDouble() / 840
        assertEquals(5600.0, 840 * nativeScale, .001)
        assertEquals(2400.0, 360 * nativeScale, .001)
    }
}

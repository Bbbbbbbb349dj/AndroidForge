package com.nuvio.app.features.player

import kotlin.test.Test
import kotlin.test.assertEquals

class TitleOverlayVideoBoundsTest {
    @Test fun fitAnchorsInsidePillarbox() {
        val bounds = titleOverlayVideoBounds(1848f, 832f, 1920f, 1080f,
            PlayerResizeMode.Fit, 1f, null, null)
        assertEquals(184.44f, bounds.left, .1f)
        assertEquals(0f, bounds.top, .1f)
    }
    @Test fun usesMeasuredPictureInsteadOfDecodedRaster() {
        val bounds = titleOverlayVideoBounds(1848f, 832f, 1920f, 1080f,
            PlayerResizeMode.Original, 1f, AndroidPlaybackEngine.VLC,
            PlayerVideoOutputGeometry(1848f, 832f, 1478f, 740f, "test"))
        assertEquals(185f, bounds.left, .1f)
        assertEquals(46f, bounds.top, .1f)
    }
    @Test fun ignoresFullSurfaceWhenPictureIsPillarboxed() {
        val bounds = titleOverlayVideoBounds(1848f, 832f, 1920f, 1080f,
            PlayerResizeMode.Fit, 1f, null,
            PlayerVideoOutputGeometry(1848f, 832f, 1848f, 832f, "test"))
        assertEquals(184.44f, bounds.left, .1f)
    }
    @Test fun zoomClampsToVisibleWindow() {
        val bounds = titleOverlayVideoBounds(1848f, 832f, 1920f, 1080f,
            PlayerResizeMode.Zoom, 1.5f, null, null)
        assertEquals(0f, bounds.left)
        assertEquals(0f, bounds.top)
        assertEquals(1848f, bounds.right)
        assertEquals(832f, bounds.bottom)
    }
}

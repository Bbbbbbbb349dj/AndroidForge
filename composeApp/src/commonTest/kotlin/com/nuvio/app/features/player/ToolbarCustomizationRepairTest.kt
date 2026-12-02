package com.nuvio.app.features.player

import kotlin.test.*

class ToolbarCustomizationRepairTest {
    @Test fun compactDefaultKeepsEveryOtherActionInOverflow() {
        assertEquals(listOf(PlayerToolbarButton.SOURCES, PlayerToolbarButton.AUDIO, PlayerToolbarButton.QUALITY), PlayerToolbarLayout.Default.visibleButtons)
        assertEquals(PlayerToolbarButton.entries.toSet(), PlayerToolbarLayout.Default.entries.map { it.button }.toSet())
    }
    @Test fun rowMembershipAndReorderingSurviveStorage() {
        val layout = PlayerToolbarLayout.Default.withVisibility(PlayerToolbarButton.RESIZE, true)
            .withVisibility(PlayerToolbarButton.AUDIO, false).moved(7, 0)
        val restored = PlayerToolbarLayout.decode(layout.encode())
        assertEquals(layout, restored)
        assertTrue(PlayerToolbarButton.RESIZE in restored.visibleButtons)
        assertTrue(PlayerToolbarButton.AUDIO in restored.hiddenButtons)
    }
    @Test fun overflowReservesItsTouchTargetWithoutScrollingOrWrapping() {
        assertEquals(0, playerRowCapacity(48f))
        assertEquals(3, playerRowCapacity(320f))
        assertEquals(7, playerRowCapacity(640f))
        assertEquals(7, playerRowCapacity(2000f))
        for (width in 48..1000) assertTrue(playerRowCapacity(width.toFloat()) * 76 + 48 <= width)
    }
}

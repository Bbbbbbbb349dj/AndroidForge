package com.nuvio.app.features.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PlayerLaunchStoreTest {

    @Test
    fun storesAndRemovesLaunchesById() {
        val launch = testLaunch()

        val launchId = PlayerLaunchStore.put(launch)

        assertEquals(launch, PlayerLaunchStore.get(launchId))

        PlayerLaunchStore.remove(launchId)

        assertNull(PlayerLaunchStore.get(launchId))
    }

    @Test
    fun updatesOnlyStoredLaunches() {
        val launchId = PlayerLaunchStore.put(testLaunch())

        PlayerLaunchStore.update(launchId) { it.copy(initialPositionMs = 442_000L) }

        assertEquals(442_000L, PlayerLaunchStore.get(launchId)?.initialPositionMs)

        PlayerLaunchStore.remove(launchId)
        PlayerLaunchStore.update(launchId) { it.copy(initialPositionMs = 1L) }

        assertNull(PlayerLaunchStore.get(launchId))
    }

    @Test
    fun clearingDoesNotLetStaleCallbacksTargetANewLaunch() {
        PlayerLaunchStore.clear()
        val oldId = PlayerLaunchStore.put(testLaunch())
        PlayerLaunchStore.clear()
        val newLaunch = testLaunch().copy(title = "New profile")
        val newId = PlayerLaunchStore.put(newLaunch)
        kotlin.test.assertNotEquals(oldId, newId)

        PlayerLaunchStore.update(oldId) { it.copy(title = "Stale update") }
        PlayerLaunchStore.markExited(oldId)
        PlayerLaunchStore.remove(oldId)

        assertNull(PlayerLaunchStore.get(oldId))
        assertEquals(newLaunch, PlayerLaunchStore.get(newId))
        PlayerLaunchStore.clear()
    }

    private fun testLaunch() = PlayerLaunch(
        profileId = 1,
        title = "Title",
        sourceUrl = "https://example.com/video.m3u8?token=a/b:c",
        externalSubtitles = emptyList(),
        streamTitle = "Source",
        providerName = "Provider",
        parentMetaId = "tt1234567",
        parentMetaType = "movie",
    )
}

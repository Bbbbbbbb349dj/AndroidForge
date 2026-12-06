@file:OptIn(androidx.media3.common.util.UnstableApi::class)
package com.nuvio.app.features.player

import android.app.Application
import android.net.Uri
import androidx.media3.datasource.DataSpec
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PlaybackCacheIdentityTest {
    private fun spec(url: String = "https://fixture.test/media?token=secret", position: Long = 0, headers: Map<String, String> = emptyMap()) =
        DataSpec.Builder().setUri(Uri.parse(url)).setPosition(position).setHttpRequestHeaders(headers).build()

    @Test fun rangesReuseOneResourceKeyWithoutNarrowingOffsets() {
        assertEquals(playbackCacheIdentity(spec(), emptyMap()), playbackCacheIdentity(spec(position = 5_000_000_000L), emptyMap()))
    }
    @Test fun authenticationAndQueryChangesAreIsolated() {
        assertNotEquals(playbackCacheIdentity(spec(), mapOf("Authorization" to "Bearer first")), playbackCacheIdentity(spec(), mapOf("Authorization" to "Bearer second")))
        assertNotEquals(playbackCacheIdentity(spec(), emptyMap()), playbackCacheIdentity(spec("https://fixture.test/media?token=other"), emptyMap()))
    }
    @Test fun caseAndOrderingAreNormalizedAndDataSpecHeadersOverrideDefaults() {
        assertEquals(playbackCacheIdentity(spec(headers = mapOf("authorization" to "second")), mapOf("Authorization" to "first")), playbackCacheIdentity(spec(), mapOf("AUTHORIZATION" to "second")))
    }
    @Test fun rawSecretsAreNotWrittenIntoTheCacheKey() {
        val key = playbackCacheIdentity(spec(), mapOf("Cookie" to "session=private"))
        assertEquals(64, key.length)
        assertFalse(key.contains("secret"))
        assertFalse(key.contains("private"))
        assertFalse(key.contains("fixture"))
    }
}

package com.nuvio.app.features.cloudstream

import kotlin.test.*

class CloudStreamPlaybackRepairTest {
    private fun stream(url: String, headers: Map<String, String> = emptyMap(), referer: String? = null) =
        CloudStreamPlaybackSource(name = "StreamPlay-compatible link", url = url, headers = headers, referer = referer)
            .toStreamItem("provider", "StreamPlay")

    @Test fun decodesHeaderSuffixButNeverRewritesSignedMediaUrl() {
        val signed = "https://cdn.example/play?token=ABC%2Bdef+ghi&signature=opaque"
        val result = stream("$signed|Referer=https%3A%2F%2Fprovider.example%2Fwatch%3Fid%3D42&Cookie=a%3Done%3B%20b%3Dtwo%2Bthree")
        assertEquals(signed, result.url)
        assertEquals("https://provider.example/watch?id=42", result.behaviorHints.proxyHeaders?.request?.get("Referer"))
        assertEquals("a=one; b=two+three", result.behaviorHints.proxyHeaders?.request?.get("Cookie"))
    }

    @Test fun explicitHeadersOverrideEncodedHeadersCaseInsensitively() {
        val result = stream("https://cdn.example/video|referer=old&USER-AGENT=old", mapOf("user-agent" to "new", "Referer" to "middle"), "https://provider.example/final")
        val headers = assertNotNull(result.behaviorHints.proxyHeaders?.request)
        assertEquals(1, headers.keys.count { it.equals("referer", true) })
        assertEquals(1, headers.keys.count { it.equals("user-agent", true) })
        assertEquals("new", headers.entries.single { it.key.equals("user-agent", true) }.value)
        assertEquals("middle", headers["Referer"])
    }

    @Test fun ignoresHeaderInjectionAndDoesNotTurnSignatureTextIntoAManifestType() {
        val result = stream("https://cdn.example/play?token=hls-dash-m3u8-mpd|X-Test=ok%0D%0AX-Injected%3Ayes&Cookie=valid")
        assertEquals("direct", result.streamType)
        assertNull(result.behaviorHints.proxyHeaders?.request?.get("X-Test"))
        assertEquals("valid", result.behaviorHints.proxyHeaders?.request?.get("Cookie"))
        assertEquals("hls", stream("https://cdn.example/play?format=m3u8").streamType)
        assertEquals("dash", stream("https://cdn.example/play?mime=application%2Fdash%2Bxml").streamType)
        assertEquals("hls", stream("https://cdn.example/master.m3u8?sig=anything").streamType)
    }

    @Test fun providerGroupAndRowsUseSameIdentity() {
        assertEquals(com.nuvio.app.features.streams.cloudStreamAddonId("provider"),
            stream("https://cdn.example/play").addonId)
    }

    @Test fun distinctRequestHeadersPreserveSourcesWithSameUrl() {
        val a = CloudStreamPlaybackSource(name = "CDN", url = "https://cdn.example/video", headers = mapOf("Cookie" to "a"))
        val b = a.copy(headers = mapOf("cookie" to "b"))
        val links = com.nuvio.app.features.streams.fastCloudStreamSourcesToStreamItems("provider", "Test", listOf(a, b))
        assertEquals(2, links.size)
    }

    @Test fun interceptorDependentMasterCarriesItsTransportRequirement() {
        val source = CloudStreamPlaybackSource(name = "CDN", url = "https://cdn.example/master.m3u8",
            isHls = true, needsProviderTransport = true)
        val mapped = com.nuvio.app.features.streams.fastCloudStreamSourcesToStreamItems("provider", "Test", listOf(source))
        assertEquals(1, mapped.size)
        assertTrue(mapped.single().needsProviderTransport)
        assertEquals(source.url, mapped.single().url)
    }

    @Test fun hubPublishesChangedUrlsAndHeadersEvenWhenLinkCountStaysTheSame() {
        CloudStreamLiveLinkHub.clearAll()
        val first = CloudStreamPlaybackSource(name = "CDN", url = "https://cdn.example/play?token=old")
        CloudStreamLiveLinkHub.publish("provider", "opaque-route", listOf(first), false)
        val before = assertNotNull(CloudStreamLiveLinkHub.snapshot("provider", "opaque-route"))
        val updated = first.copy(url = "https://cdn.example/play?token=new", headers = mapOf("Cookie" to "new"))
        CloudStreamLiveLinkHub.publish("provider", "opaque-route", listOf(updated), false)
        val after = assertNotNull(CloudStreamLiveLinkHub.snapshot("provider", "opaque-route"))
        assertTrue(after.revision > before.revision)
        assertEquals(updated, after.sources.single())
        CloudStreamLiveLinkHub.publish("provider", "opaque-route", listOf(updated), false)
        assertEquals(after.revision, CloudStreamLiveLinkHub.snapshot("provider", "opaque-route")?.revision)
        CloudStreamLiveLinkHub.clearAll()
    }
}

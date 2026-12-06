package com.nuvio.app.features.player

import android.app.Application
import android.net.Uri
import androidx.media3.datasource.DataSpec
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PlayerNetworkingAuditTest {
    @Test fun playbackRetainsPlatformTlsValidation() {
        assertSame(OkHttpClient().hostnameVerifier, PlayerPlaybackNetworking.playbackHttpClient.hostnameVerifier)
        val connection = PlayerPlaybackNetworking.openConnection(
            "https://example.invalid/video", emptyMap(), "GET", 1000, 1000,
        ) as HttpsURLConnection
        try {
            assertSame(HttpsURLConnection.getDefaultHostnameVerifier(), connection.hostnameVerifier)
            assertSame(HttpsURLConnection.getDefaultSSLSocketFactory(), connection.sslSocketFactory)
        } finally {
            connection.disconnect()
        }
    }

    @Test fun authorizationSurvivesSameOriginRedirect() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/actual"))
            server.enqueue(MockResponse().setBody("video"))
            openAndClose(server.url("/start").toString())
            assertEquals("Bearer private", assertNotNull(server.takeRequest(5, TimeUnit.SECONDS)).getHeader("Authorization"))
            assertEquals("Bearer private", assertNotNull(server.takeRequest(5, TimeUnit.SECONDS)).getHeader("Authorization"))
        }
    }

    @Test fun authorizationIsNotForwardedToAnotherOrigin() {
        MockWebServer().use { origin ->
            MockWebServer().use { cdn ->
                cdn.enqueue(MockResponse().setBody("video"))
                origin.enqueue(MockResponse().setResponseCode(302).setHeader("Location", cdn.url("/actual")))
                openAndClose(origin.url("/start").toString())
                assertEquals("Bearer private", assertNotNull(origin.takeRequest(5, TimeUnit.SECONDS)).getHeader("Authorization"))
                assertNull(assertNotNull(cdn.takeRequest(5, TimeUnit.SECONDS)).getHeader("Authorization"))
            }
        }
    }

    private fun openAndClose(url: String) {
        val source = PlayerPlaybackNetworking.createHttpDataSourceFactory(
            mapOf("Authorization" to "Bearer private"),
        ).createDataSource()
        try {
            source.open(DataSpec(Uri.parse(url)))
        } finally {
            source.close()
        }
    }
}

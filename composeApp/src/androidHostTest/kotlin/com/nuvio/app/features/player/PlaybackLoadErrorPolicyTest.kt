@file:OptIn(androidx.media3.common.util.UnstableApi::class)
package com.nuvio.app.features.player

import android.app.Application
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PlaybackLoadErrorPolicyTest {
    private val policy = PlaybackLoadErrorPolicy(nowMillis = { 0L }, jitterMillis = { 0L })
    private val spec = DataSpec(Uri.parse("https://fixture.test/media"))
    private fun info(error: IOException, count: Int) = LoadErrorHandlingPolicy.LoadErrorInfo(
        LoadEventInfo(1L, spec, 0L), MediaLoadData(C.DATA_TYPE_MEDIA), error, count)
    private fun http(status: Int, retryAfter: String? = null) = HttpDataSource.InvalidResponseCodeException(
        status, null, null, retryAfter?.let { mapOf("retry-after" to listOf(it)) }.orEmpty(), spec, byteArrayOf())

    @Test fun retriesAreFiniteAndUseExponentialBackoff() {
        assertEquals(1000L, policy.getRetryDelayMsFor(info(IOException("timeout"), 1)))
        assertEquals(2000L, policy.getRetryDelayMsFor(info(IOException("timeout"), 2)))
        assertEquals(C.TIME_UNSET, policy.getRetryDelayMsFor(info(IOException("timeout"), 3)))
    }
    @Test fun invalidContentAndPermanentHttpStatusesAreNotRetried() {
        for (kind in listOf(MediaResponseFailure.INVALID_CONTENT, MediaResponseFailure.INVALID_RANGE, MediaResponseFailure.EMPTY_BODY)) {
            assertEquals(C.TIME_UNSET, policy.getRetryDelayMsFor(info(MediaResponseException(kind, "source failure"), 1)))
        }
        for (status in listOf(401, 403, 404, 410, 416)) assertEquals(C.TIME_UNSET, policy.getRetryDelayMsFor(info(http(status), 1)))
    }
    @Test fun retryAfterIsRespectedRatherThanClampedToEarlyRetry() {
        assertEquals(15_000L, policy.getRetryDelayMsFor(info(http(429, "15"), 1)))
        assertEquals(C.TIME_UNSET, policy.getRetryDelayMsFor(info(http(503, "120"), 1)))
        assertEquals(C.TIME_UNSET, policy.getRetryDelayMsFor(info(http(429, "malformed"), 1)))
    }
    @Test fun retryAfterSupportsDateAndRejectsInvalidValues() {
        assertEquals(10_000L, PlaybackLoadErrorPolicy.retryAfterMillis("Thu, 01 Jan 1970 00:00:10 GMT", 0L))
        assertEquals(Long.MAX_VALUE, PlaybackLoadErrorPolicy.retryAfterMillis(Long.MAX_VALUE.toString(), 0L))
        assertNull(PlaybackLoadErrorPolicy.retryAfterMillis("-1", 0L))
        assertNull(PlaybackLoadErrorPolicy.retryAfterMillis("Thu, 01 Jan 1970 00:00:10 GMT extra", 0L))
    }
}

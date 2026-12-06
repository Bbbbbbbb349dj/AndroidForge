package com.nuvio.app.features.player

import androidx.media3.datasource.HttpDataSource
import com.nuvio.app.core.auth.findCause

/** Source-only, token-free errors shared by native adapters; never include an upstream URL/body. */
internal fun mediaTransportFailureMessage(error: Throwable): String {
    error.findCause<com.nuvio.app.core.network.MediaServerEmbargo>()?.let { return it.message ?: "Media server retry embargo" }
    error.findCause<MediaResponseException>()?.let {
        return when (it.failure) {
            MediaResponseFailure.INVALID_CONTENT -> "Invalid media response (HTML/JSON/XML instead of media)"
            MediaResponseFailure.INVALID_RANGE -> "Invalid Content-Range returned by media source"
            MediaResponseFailure.EMPTY_BODY -> "Empty media response"
            MediaResponseFailure.TRUNCATED_BODY -> "Truncated media response"
            MediaResponseFailure.UNSAFE_REDIRECT -> "Unsafe redirect from media source"
        }
    }
    error.findCause<HttpDataSource.InvalidResponseCodeException>()?.let { return "Media source HTTP ${it.responseCode}" }
    if (error.findCause<java.net.SocketTimeoutException>() != null) return "Media source network timeout"
    if (error.findCause<java.net.UnknownHostException>() != null) return "Media source DNS lookup failed"
    if (error.findCause<javax.net.ssl.SSLException>() != null) return "Media source TLS connection failed"
    return "Media source transport failed (${error.javaClass.simpleName})"
}

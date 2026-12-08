package com.nuvio.app.features.downloads

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Only authentication/expiry query parameters are removed. Quality, file and release parameters remain. */
internal fun canonicalDownloadUri(value: String): String {
    val url = value.toHttpUrlOrNull() ?: return value
    val builder = url.newBuilder()
    url.queryParameterNames.filter { name ->
        name.lowercase() in setOf("token", "expires", "signature", "sig", "policy", "key-pair-id", "auth", "hdnts") ||
            name.startsWith("x-amz-", true) || name.startsWith("x-goog-", true)
    }.forEach(builder::removeAllQueryParameters)
    return builder.build().toString()
}

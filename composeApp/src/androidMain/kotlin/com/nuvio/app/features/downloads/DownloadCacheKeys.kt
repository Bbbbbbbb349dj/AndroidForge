@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.app.features.downloads

import androidx.media3.common.C
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheKeyFactory
import androidx.media3.datasource.cache.SimpleCache

/**
 * Transfer adapters and offline DASH readers must agree even when DASH supplies an explicit
 * URL-based DataSpec.key. Existing raw legacy keys remain aliases without copying media bytes.
 * New keys are opaque and ignore only known transient signing parameters.
 */
internal class DownloadCacheKeys(cache: SimpleCache) : CacheKeyFactory {
    private val opaque = Regex("[a-f0-9]{64}")
    private fun normalize(key: String): String = when {
        key == "progressive" || opaque.matches(key) -> key
        else -> downloadDigest(canonicalDownloadUri(key))
    }
    private val aliases: Map<String, String> = cache.keys.groupBy(::normalize).mapValues { (_, keys) ->
        keys.maxBy { cache.getCachedBytes(it, 0, C.LENGTH_UNSET.toLong()) }
    }
    override fun buildCacheKey(dataSpec: DataSpec): String {
        val normalized = normalize(dataSpec.key ?: dataSpec.uri.toString())
        return aliases[normalized] ?: normalized
    }
}

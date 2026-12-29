package com.nuvio.app

import android.app.Application
import android.os.Build
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder
import coil3.network.cachecontrol.CacheControlCacheStrategy
import coil3.network.ktor3.KtorNetworkFetcherFactory
import coil3.request.CachePolicy
import coil3.request.crossfade
import coil3.svg.SvgDecoder
import com.nuvio.app.core.diagnostics.CrashDiagnostics
import com.nuvio.app.core.network.DnsPlatform
import com.nuvio.app.core.network.SharedOkHttpClient
import com.nuvio.app.core.network.NetworkErrorInterceptor
import com.nuvio.app.core.poster.CustomPosterFallbackInterceptor
import com.nuvio.app.features.servers.plex.PlexArtworkInterceptor
import com.nuvio.app.features.servers.silo.SiloArtworkInterceptor
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp

/**
 * Custom Application class that implements [SingletonImageLoader.Factory] to guarantee
 * the Coil ImageLoader (with [CustomPosterFallbackInterceptor]) is created before any
 * image request. Without this, Coil's auto-init ContentProvider creates the singleton
 * before MainActivity.onCreate, and interceptors registered later are ignored.
 */
class NuvioApplication : Application(), SingletonImageLoader.Factory {

    override fun onCreate() {
        super.onCreate()
        // Global handler: captures uncaught crashes anywhere, including
        // Nuvio Enhanced settings, so Copy last crash report in Advanced
        // > Diagnostics can show them. Without this, no report is saved.
        com.nuvio.app.core.storage.PlaybackPrivateStorage.initialize(this)
        CrashDiagnostics.initialize(this)
        com.nuvio.app.core.diagnostics.Observability.initialize(this)
        com.nuvio.app.features.player.PlaybackTransferStats.initialize(this)
        // The removed application updater registered no jobs/alarms/work requests.
        // Drop only its legacy data; extension updates and media downloads are unrelated.
        deleteSharedPreferences("nuvio_updater")
        kotlin.concurrent.thread(name = "legacy-cache-cleanup", isDaemon = true) {
            val retiredCache = java.io.File(cacheDir, "updates")
            if (retiredCache.exists() && !retiredCache.deleteRecursively()) {
                android.util.Log.w("StorageMigration", "Could not remove retired release cache")
            }
            // Old playback spans were URL-only and could cross authorization contexts.
            val unsafeLegacyMediaCache = java.io.File(cacheDir, "vod_playback_cache")
            if (unsafeLegacyMediaCache.exists() && !unsafeLegacyMediaCache.deleteRecursively()) {
                android.util.Log.w("StorageMigration", "Could not remove legacy media cache")
            }
        }
        com.nuvio.app.features.addons.AddonStorage.initialize(this)
        com.nuvio.app.features.plugins.PluginStorage.initialize(this)
        com.nuvio.app.core.auth.AuthStorage.initialize(this)
        com.nuvio.app.features.profiles.ProfileStorage.initialize(this)
        com.nuvio.app.features.downloads.DownloadsPlatformDownloader.initialize(this)
        DnsPlatform.initialize(this)
        com.nuvio.app.features.settings.NuvioEnhancedSettingsStorage.initialize(this)
        com.nuvio.app.features.cloudstream.CloudStreamPlatformStorage.initialize(this)
        com.nuvio.app.features.cloudstream.CloudStreamPlatformRuntime.initialize(this)
        com.nuvio.app.core.ui.background.AppBackgroundStorage.initialize(this)
    }

    override fun newImageLoader(context: android.content.Context): ImageLoader {
        return ImageLoader.Builder(context)
            .crossfade(100)
            .diskCachePolicy(CachePolicy.ENABLED)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .components {
                add(CustomPosterFallbackInterceptor())
                add(PlexArtworkInterceptor())
                add(SiloArtworkInterceptor())
                add(SvgDecoder.Factory())
                add(
                    KtorNetworkFetcherFactory(
                        httpClient = {
                            HttpClient(OkHttp) {
                                engine {
                                    preconfigured = SharedOkHttpClient.base
                                    addInterceptor(NetworkErrorInterceptor())
                                }
                            }
                        },
                        cacheStrategy = { CacheControlCacheStrategy() },
                    ),
                )
                if (Build.VERSION.SDK_INT >= 28) {
                    add(AnimatedImageDecoder.Factory())
                } else {
                    add(GifDecoder.Factory())
                }
            }
            .build()
    }
}

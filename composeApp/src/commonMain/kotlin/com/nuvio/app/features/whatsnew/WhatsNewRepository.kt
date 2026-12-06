package com.nuvio.app.features.whatsnew

import com.nuvio.app.core.build.AppVersionConfig

/** Offline release notes shipped with the APK. Never checks for application updates. */
internal object WhatsNewRepository {
    fun load(currentVersion: String = AppVersionConfig.VERSION_NAME): WhatsNewContent =
        BundledReleaseNotes.merge(null, currentVersion)
}

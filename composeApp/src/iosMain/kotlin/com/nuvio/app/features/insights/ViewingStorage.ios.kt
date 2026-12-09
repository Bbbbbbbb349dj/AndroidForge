package com.nuvio.app.features.insights

import platform.Foundation.NSUserDefaults

internal actual object ViewingStorage {
    actual fun load(profileId: Int): String? = NSUserDefaults.standardUserDefaults.stringForKey("recorded_viewing_$profileId")
    actual fun save(profileId: Int, payload: String) { NSUserDefaults.standardUserDefaults.setObject(payload, forKey = "recorded_viewing_$profileId") }
}

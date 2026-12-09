package com.nuvio.app.features.discovery

import platform.Foundation.NSUserDefaults

internal actual object DiscoveryStorage {
    actual fun load(profileId: Int): String? = NSUserDefaults.standardUserDefaults.stringForKey("discovery_$profileId")
    actual fun save(profileId: Int, payload: String) { NSUserDefaults.standardUserDefaults.setObject(payload, forKey = "discovery_$profileId") }
}

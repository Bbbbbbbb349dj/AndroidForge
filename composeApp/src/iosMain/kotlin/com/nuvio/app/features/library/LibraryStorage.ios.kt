package com.nuvio.app.features.library

import platform.Foundation.NSUserDefaults

actual object LibraryStorage {
    private fun payloadKey(profileId: Int) = "library_payload_$profileId"

    actual fun option(key: String) = NSUserDefaults.standardUserDefaults.stringForKey("canvas." + key)
    actual fun putOption(key: String, value: String) {
        NSUserDefaults.standardUserDefaults.setObject(value, forKey = "canvas." + key)
    }
    actual fun loadPayload(profileId: Int): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(payloadKey(profileId))

    actual fun savePayload(profileId: Int, payload: String) {
        NSUserDefaults.standardUserDefaults.setObject(payload, forKey = payloadKey(profileId))
    }
}

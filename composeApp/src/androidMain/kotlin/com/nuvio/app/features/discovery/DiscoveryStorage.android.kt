package com.nuvio.app.features.discovery

import android.content.Context
import android.content.SharedPreferences

internal actual object DiscoveryStorage {
    private var preferences: SharedPreferences? = null
    fun initialize(context: Context) { preferences = context.getSharedPreferences("nuvio_discovery", Context.MODE_PRIVATE) }
    actual fun load(profileId: Int): String? = checkNotNull(preferences) { "Discovery storage is not initialized" }.getString("discovery_$profileId", null)
    actual fun save(profileId: Int, payload: String) {
        check(preferences?.edit()?.putString("discovery_$profileId", payload)?.commit() == true) { "Could not persist discovery preferences" }
    }
}

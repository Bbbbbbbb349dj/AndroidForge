package com.nuvio.app.features.insights

import android.content.Context
import android.content.SharedPreferences

internal actual object ViewingStorage {
    private var preferences: SharedPreferences? = null
    fun initialize(context: Context) { preferences = context.getSharedPreferences("nuvio_recorded_viewing", Context.MODE_PRIVATE) }
    actual fun load(profileId: Int): String? = checkNotNull(preferences).getString("ledger_$profileId", null)
    actual fun save(profileId: Int, payload: String) {
        check(checkNotNull(preferences).edit().putString("ledger_$profileId", payload).commit()) { "Could not save recorded viewing" }
    }
}

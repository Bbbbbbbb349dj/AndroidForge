package com.nuvio.app.features.collection

import android.content.Context
import android.content.SharedPreferences
import com.nuvio.app.core.storage.ProfileScopedKey

actual object CollectionStorage {
    private const val preferencesName = "nuvio_collections"
    private const val payloadKey = "collections_payload"

    private var preferences: SharedPreferences? = null

    fun initialize(context: Context) {
        preferences = context.getSharedPreferences(preferencesName, Context.MODE_PRIVATE)
    }

    actual fun loadMembershipPayload(profileId: Int): String? =
        preferences?.getString("confirmed_folder_memberships_$profileId", null)

    actual fun saveMembershipPayload(profileId: Int, payload: String) {
        preferences?.edit()?.putString("confirmed_folder_memberships_$profileId", payload)?.apply()
    }

    actual fun loadPayload(): String? =
        preferences?.getString(ProfileScopedKey.of(payloadKey), null)

    actual fun savePayload(payload: String) {
        preferences
            ?.edit()
            ?.putString(ProfileScopedKey.of(payloadKey), payload)
            ?.apply()
    }
    actual fun loadPayloadForProfile(profileId: Int): String? =
        checkNotNull(preferences) { "Collection storage is not initialized" }.getString(ProfileScopedKey.of(payloadKey, profileId), null)

    actual fun savePayloadForProfile(profileId: Int, payload: String) {
        val store = checkNotNull(preferences) { "Collection storage is not initialized" }
        check(store.edit().putString(ProfileScopedKey.of(payloadKey, profileId), payload).commit()) { "Collection write failed" }
    }

}

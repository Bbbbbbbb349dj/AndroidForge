package com.nuvio.app.features.collection

internal expect object CollectionStorage {
    fun loadMembershipPayload(profileId: Int): String?
    fun saveMembershipPayload(profileId: Int, payload: String)
    fun loadPayload(): String?
    fun loadPayloadForProfile(profileId: Int): String?
    fun savePayload(payload: String)
    fun savePayloadForProfile(profileId: Int, payload: String)
}

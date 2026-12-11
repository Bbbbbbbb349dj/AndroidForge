package com.nuvio.app.features.home

internal expect object HomeCatalogSettingsStorage {
    fun loadPayload(): String?
    fun savePayload(payload: String)
    fun loadRecommendationPreferences(profileId: Int): String?
    fun saveRecommendationPreferences(profileId: Int, payload: String)
}

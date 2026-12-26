package com.nuvio.app.features.library

internal expect object LibraryStorage {
    fun option(key: String): String?
    fun putOption(key: String, value: String)
    fun loadPayload(profileId: Int): String?
    fun savePayload(profileId: Int, payload: String)
}

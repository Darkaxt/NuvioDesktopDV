package com.nuvio.app.features.rpdb

import kotlinx.serialization.json.JsonObject

internal expect object RpdbSettingsStorage {
    /** Null when no choice was stored yet. */
    fun loadChoice(): PosterScoresChoice?
    fun saveChoice(choice: PosterScoresChoice)

    /** RPDB's former switch; null when it was never used. */
    fun loadEnabled(): Boolean?
    fun saveEnabled(enabled: Boolean)
    fun loadApiKey(): String?
    fun saveApiKey(apiKey: String)
    fun exportToSyncPayload(): JsonObject
    /** Without a choice in [payload] the stored one stays. */
    fun replaceFromSyncPayload(payload: JsonObject)
    fun removeProfile(profileId: Int)
}

package com.nuvio.app.features.rpdb

import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.core.storage.ProfileScopedKey
import com.nuvio.app.core.sync.decodeSyncBoolean
import com.nuvio.app.core.sync.encodeSyncBoolean
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal actual object RpdbSettingsStorage {
    private const val enabledKey = "rpdb_enabled"
    private const val apiKeyKey = "rpdb_api_key"
    private const val choiceKey = PosterScoresChoice.STORAGE_KEY
    private val store = DesktopStorage.store("nuvio_rpdb_settings")

    actual fun loadChoice(): PosterScoresChoice? =
        PosterScoresChoice.fromKey(store.getString(ProfileScopedKey.of(choiceKey)))

    actual fun saveChoice(choice: PosterScoresChoice) {
        store.putString(ProfileScopedKey.of(choiceKey), choice.key)
    }

    actual fun loadEnabled(): Boolean? = store.getBoolean(ProfileScopedKey.of(enabledKey))

    actual fun saveEnabled(enabled: Boolean) {
        store.putBoolean(ProfileScopedKey.of(enabledKey), enabled)
    }

    actual fun loadApiKey(): String? = store.getString(ProfileScopedKey.of(apiKeyKey))

    actual fun saveApiKey(apiKey: String) {
        store.putString(ProfileScopedKey.of(apiKeyKey), apiKey.trim())
    }

    actual fun removeProfile(profileId: Int) {
        store.removeAll((listOf(enabledKey, apiKeyKey, choiceKey)).map { ProfileScopedKey.of(it, profileId) })
    }

    actual fun exportToSyncPayload(): JsonObject = buildJsonObject {
        loadEnabled()?.let { put(enabledKey, encodeSyncBoolean(it)) }
        loadChoice()?.let { put(choiceKey, PosterScoresChoice.toSyncValue(it.key)) }
    }

    actual fun replaceFromSyncPayload(payload: JsonObject) {
        store.remove(ProfileScopedKey.of(enabledKey))
        payload.decodeSyncBoolean(enabledKey)?.let(::saveEnabled)
        PosterScoresChoice.fromSyncPayload(payload)?.let(::saveChoice)
    }
}

package com.nuvio.app.features.mdblist

import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.core.storage.ProfileScopedKey

internal actual object MdbListServerStorage {
    private const val addressKey = "scores_server_address"
    private const val keyKey = "scores_server_key"
    private val store = DesktopStorage.store("nuvio_scores_server")

    actual fun loadAddress(): String? = store.getString(ProfileScopedKey.of(addressKey))

    actual fun loadKey(): String? = store.getString(ProfileScopedKey.of(keyKey))

    actual fun save(address: String, key: String) {
        // Both at once, so an address never stands beside the key of another one.
        val values = mapOf(addressKey to address, keyKey to key).mapKeys { ProfileScopedKey.of(it.key) }
        store.replace(values.keys, values.filterValues(String::isNotEmpty))
    }

    actual fun removeProfile(profileId: Int) {
        store.removeAll(listOf(addressKey, keyKey).map { ProfileScopedKey.of(it, profileId) })
    }
}

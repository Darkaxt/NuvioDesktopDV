package com.nuvio.app.features.mdblist

import com.nuvio.app.core.storage.ProfileScopedKey
import platform.Foundation.NSUserDefaults

internal actual object MdbListServerStorage {
    private const val addressKey = "scores_server_address"
    private const val keyKey = "scores_server_key"
    private val defaults get() = NSUserDefaults.standardUserDefaults

    actual fun loadAddress(): String? = defaults.stringForKey(ProfileScopedKey.of(addressKey))

    actual fun loadKey(): String? = defaults.stringForKey(ProfileScopedKey.of(keyKey))

    actual fun save(address: String, key: String) {
        defaults.setObject(address, forKey = ProfileScopedKey.of(addressKey))
        defaults.setObject(key, forKey = ProfileScopedKey.of(keyKey))
    }

    actual fun removeProfile(profileId: Int) {
        listOf(addressKey, keyKey).forEach { defaults.removeObjectForKey(ProfileScopedKey.of(it, profileId)) }
    }
}

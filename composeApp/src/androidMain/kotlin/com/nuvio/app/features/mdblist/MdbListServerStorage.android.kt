package com.nuvio.app.features.mdblist

import android.content.Context
import android.content.SharedPreferences
import com.nuvio.app.core.storage.ProfileScopedKey

internal actual object MdbListServerStorage {
    private const val preferencesName = "nuvio_scores_server"
    private const val addressKey = "scores_server_address"
    private const val keyKey = "scores_server_key"

    private var preferences: SharedPreferences? = null

    fun initialize(context: Context) {
        preferences = context.getSharedPreferences(preferencesName, Context.MODE_PRIVATE)
    }

    actual fun loadAddress(): String? = preferences?.getString(ProfileScopedKey.of(addressKey), null)

    actual fun loadKey(): String? = preferences?.getString(ProfileScopedKey.of(keyKey), null)

    actual fun save(address: String, key: String) {
        // Both at once, so an address never stands beside the key of another one.
        preferences?.edit()
            ?.putString(ProfileScopedKey.of(addressKey), address)
            ?.putString(ProfileScopedKey.of(keyKey), key)
            ?.apply()
    }

    actual fun removeProfile(profileId: Int) {
        preferences?.edit()
            ?.remove(ProfileScopedKey.of(addressKey, profileId))
            ?.remove(ProfileScopedKey.of(keyKey, profileId))
            ?.apply()
    }
}

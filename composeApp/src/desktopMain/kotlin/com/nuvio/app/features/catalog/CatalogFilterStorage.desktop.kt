package com.nuvio.app.features.catalog

import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.core.storage.ProfileScopedKey

internal actual object CatalogFilterStorage {
    private const val payloadKey = "catalog_filters_payload"
    private val store = DesktopStorage.store("nuvio_catalog_filters")

    actual fun loadPayload(): String? =
        store.getString(ProfileScopedKey.of(payloadKey))

    actual fun savePayload(payload: String) {
        store.putString(ProfileScopedKey.of(payloadKey), payload)
    }
}

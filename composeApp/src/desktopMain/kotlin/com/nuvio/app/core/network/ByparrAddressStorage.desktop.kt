package com.nuvio.app.core.network

import com.nuvio.app.core.storage.DesktopStorage

internal actual object ByparrAddressStorage {
    private val store = DesktopStorage.store("nuviodv_byparr")
    actual fun load(): String? = store.getString("address")
    actual fun save(address: String?) { store.putString("address", address) }
}

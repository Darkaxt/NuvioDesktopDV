package com.nuvio.app.core.network

import com.nuvio.app.core.storage.DesktopStorage

internal actual object ByparrAddressStorage {
    private val store = DesktopStorage.store("nuviodv_byparr")
    actual fun load(): String? = store.getString("address")
    actual fun save(address: String?) { commitByparrAddress(store, address) }
}

/** A failed disk write must never make the caller believe an address was changed or removed. */
internal fun commitByparrAddress(store: DesktopStorage.Store, address: String?) {
    store.commitString("address", address.orEmpty())
}

package com.nuvio.app.features.catalog

internal expect object CatalogFilterStorage {
    fun loadPayload(): String?
    fun savePayload(payload: String)
}

package com.nuvio.app.features.catalog

import com.nuvio.app.features.addons.AddonExtraProperty
import com.nuvio.app.features.addons.AddonManifest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json

/** Remembers the filter bar per list and profile. */
object CatalogFilterRepository {
    private val _filters = MutableStateFlow<Map<String, CatalogFilter>>(emptyMap())
    val filters: StateFlow<Map<String, CatalogFilter>> = _filters.asStateFlow()

    private var hasLoaded = false

    fun ensureLoaded() {
        if (hasLoaded) return
        loadFromDisk()
    }

    fun onProfileChanged() {
        loadFromDisk()
    }

    fun clearLocalState() {
        hasLoaded = false
        _filters.value = emptyMap()
    }

    fun setFilter(listKey: String, filter: CatalogFilter) {
        ensureLoaded()
        val updated = if (filter == CatalogFilter()) {
            _filters.value - listKey
        } else {
            _filters.value + (listKey to filter)
        }
        if (updated == _filters.value) return
        _filters.value = updated
        CatalogFilterStorage.savePayload(encodeCatalogFilters(updated))
    }

    private fun loadFromDisk() {
        hasLoaded = true
        _filters.value = decodeCatalogFilters(CatalogFilterStorage.loadPayload())
    }
}

private val catalogFilterJson = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
}

internal fun encodeCatalogFilters(filters: Map<String, CatalogFilter>): String =
    catalogFilterJson.encodeToString(filters)

internal fun decodeCatalogFilters(payload: String?): Map<String, CatalogFilter> =
    payload?.takeIf { it.isNotBlank() }
        ?.let { runCatching { catalogFilterJson.decodeFromString<Map<String, CatalogFilter>>(it) }.getOrNull() }
        .orEmpty()

/** Identifies a list without its add-on address, which can contain credentials. */
internal fun CatalogTarget.filterKey(manifest: AddonManifest?): String =
    when (this) {
        is CatalogTarget.Addon -> "addon:${manifest?.id.orEmpty()}:$contentType:$catalogId:${genre.orEmpty()}"
        is CatalogTarget.Library -> "library:$sectionType:$contentType"
        is CatalogTarget.Server -> "server:$connectionId:${libraryId.orEmpty()}:${collectionId.orEmpty()}:$contentType"
        is CatalogTarget.CollectionSource -> "collection:$collectionId:$folderId:$sourceKey"
    }

/** The genre parameter an add-on declares for this list, if any. */
internal fun CatalogTarget.genreParameter(manifest: AddonManifest?): AddonExtraProperty? {
    if (this !is CatalogTarget.Addon) return null
    return manifest?.catalogs
        ?.firstOrNull { it.id == catalogId && it.type.equals(contentType, ignoreCase = true) }
        ?.extra
        ?.firstOrNull { it.name.equals("genre", ignoreCase = true) && it.options.isNotEmpty() }
}

/** The list to request for [genre]; a genre the add-on no longer offers is ignored. */
internal fun CatalogTarget.withGenre(genre: String?, parameter: AddonExtraProperty?): CatalogTarget =
    if (this is CatalogTarget.Addon && genre != null && parameter != null && genre in parameter.options) {
        copy(genre = genre)
    } else {
        this
    }

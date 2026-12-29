package com.nuvio.app.features.catalog

import com.nuvio.app.features.collection.CollectionRepository
import com.nuvio.app.features.collection.catalogRouteKey
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.stableKey
import com.nuvio.app.features.mdblist.ListScore
import com.nuvio.app.features.mdblist.MdbListMetadataService

/** The number each of [items] was sorted or filtered with, by its stable key; empty without a score in [filter]. */
internal fun catalogListScores(
    items: List<MetaPreview>,
    filter: CatalogFilter,
    facts: Map<String, CatalogTitleFacts>,
    /** The site behind the list's own numbers, or null when only the list itself is known. */
    listOrigin: String?,
): Map<String, ListScore> {
    if (!filter.needsScore) return emptyMap()
    val fromList = filter.scoreSource == CATALOG_SCORE_SOURCE_LIST
    val scores = HashMap<String, ListScore>(items.size)
    for (item in items) {
        val key = item.stableKey()
        val percent = (if (fromList) item.catalogListScore() else facts[key]?.scores?.get(filter.scoreSource)) ?: continue
        scores[key] = ListScore(if (fromList) listOrigin else filter.scoreSource, percent)
    }
    return scores
}

/** Lists from TMDB carry TMDB's own score; what an add-on or a media server gives can come from anywhere. */
internal fun CatalogTarget.listScoreOrigin(): String? {
    if (this !is CatalogTarget.CollectionSource) return null
    val source = CollectionRepository.getCollection(collectionId)
        ?.folders?.firstOrNull { it.id == folderId }
        ?.resolvedSources?.firstOrNull { it.catalogRouteKey() == sourceKey }
    return MdbListMetadataService.PROVIDER_TMDB.takeIf { source?.isTmdb == true }
}

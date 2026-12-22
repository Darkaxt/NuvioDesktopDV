package com.nuvio.app.features.catalog

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.NuvioActionChip
import com.nuvio.app.core.ui.NuvioDropdownChip
import com.nuvio.app.core.ui.NuvioDropdownOption
import com.nuvio.app.features.home.components.HomeEmptyStateCard
import com.nuvio.app.features.mdblist.MdbListMetadataService
import com.nuvio.app.features.mdblist.MdbListTitleFactsRepository
import com.nuvio.app.features.watchprogress.CurrentDateProvider
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/** [wrapChips] puts chips that do not fit on another line; otherwise the row scrolls sideways. */
@Composable
internal fun CatalogFilterBar(
    state: CatalogFilterState,
    isListComplete: Boolean,
    wrapChips: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (wrapChips) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CatalogFilterChips(state)
            }
        } else {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CatalogFilterChips(state)
            }
        }
        if (state.filtersLocally) {
            Text(
                text = catalogFilterStatus(state.result, isListComplete),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun CatalogFilterChips(state: CatalogFilterState) {
    val filter = state.filter
    val onChange = state.onChange

    if (state.genres.isNotEmpty()) {
        val allGenres = stringResource(Res.string.discover_all_genres)
        val offersAll = !state.genreRequired && (state.selectedGenre == null || filter.genre != null)
        NuvioDropdownChip(
            title = stringResource(Res.string.discover_select_genre),
            focusId = "catalog_filter_genre",
            label = state.selectedGenre ?: allGenres,
            selectedKey = state.selectedGenre.orEmpty(),
            options = buildList {
                if (offersAll) add(NuvioDropdownOption(key = "", label = allGenres))
                // Some add-ons declare their own "All"; next to ours it would be there twice.
                state.genres
                    .filterNot { offersAll && it.equals("All", ignoreCase = true) }
                    .forEach { add(NuvioDropdownOption(key = it, label = it)) }
            },
            onSelected = { onChange(filter.copy(genre = it.key.ifEmpty { null })) },
            highlighted = filter.genre != null,
        )
    }

    val years = remember { catalogYearOptions(CurrentDateProvider.todayIsoDate().take(4).toInt()) }
    val anyYear = NuvioDropdownOption(key = "", label = stringResource(Res.string.catalog_filter_any_year))
    val yearOptions = listOf(anyYear) + years.map { NuvioDropdownOption(key = it.toString(), label = it.toString()) }
    NuvioDropdownChip(
        title = stringResource(Res.string.catalog_filter_from_year),
        focusId = "catalog_filter_from_year",
        label = filter.yearFrom?.let { stringResource(Res.string.catalog_filter_from_year_value, it) }
            ?: stringResource(Res.string.catalog_filter_from_year),
        selectedKey = filter.yearFrom?.toString().orEmpty(),
        options = yearOptions,
        onSelected = { onChange(filter.withYearFrom(it.key.toIntOrNull())) },
        highlighted = filter.yearFrom != null,
    )
    NuvioDropdownChip(
        title = stringResource(Res.string.catalog_filter_to_year),
        focusId = "catalog_filter_to_year",
        label = filter.yearTo?.let { stringResource(Res.string.catalog_filter_to_year_value, it) }
            ?: stringResource(Res.string.catalog_filter_to_year),
        selectedKey = filter.yearTo?.toString().orEmpty(),
        options = yearOptions,
        onSelected = { onChange(filter.withYearTo(it.key.toIntOrNull())) },
        highlighted = filter.yearTo != null,
    )

    NuvioDropdownChip(
        title = stringResource(Res.string.catalog_filter_age),
        focusId = "catalog_filter_age",
        label = if (filter.age == CatalogAgeFilter.ANY) {
            stringResource(Res.string.catalog_filter_age)
        } else {
            catalogAgeLabel(filter.age)
        },
        selectedKey = filter.age.name,
        options = CatalogAgeFilter.entries.map { NuvioDropdownOption(key = it.name, label = catalogAgeLabel(it)) },
        onSelected = { onChange(filter.copy(age = CatalogAgeFilter.valueOf(it.key))) },
        highlighted = filter.age != CatalogAgeFilter.ANY,
    )

    if (state.scoreSources.size > 1) {
        NuvioDropdownChip(
            title = stringResource(Res.string.catalog_filter_score_source),
            focusId = "catalog_filter_score_source",
            label = stringResource(Res.string.catalog_filter_score_source_value, catalogScoreSourceLabel(filter.scoreSource)),
            selectedKey = filter.scoreSource,
            options = state.scoreSources.map { NuvioDropdownOption(key = it, label = catalogScoreSourceLabel(it)) },
            onSelected = { onChange(filter.copy(scoreSource = it.key)) },
            highlighted = filter.needsScore,
        )
    }
    NuvioDropdownChip(
        title = stringResource(Res.string.catalog_filter_min_score),
        focusId = "catalog_filter_min_score",
        label = filter.minScore?.let { stringResource(Res.string.catalog_filter_min_score_value, it) }
            ?: stringResource(Res.string.catalog_filter_min_score),
        selectedKey = filter.minScore?.toString().orEmpty(),
        options = listOf(NuvioDropdownOption(key = "", label = stringResource(Res.string.catalog_filter_min_score_any))) +
            CATALOG_SCORE_STEPS.map {
                NuvioDropdownOption(key = it.toString(), label = stringResource(Res.string.catalog_filter_min_score_value, it))
            },
        onSelected = { onChange(filter.copy(minScore = it.key.toIntOrNull())) },
        highlighted = filter.minScore != null,
    )

    NuvioActionChip(
        label = stringResource(Res.string.catalog_filter_hide_watched),
        focusId = "catalog_filter_hide_watched",
        onClick = { onChange(filter.copy(hideWatched = !filter.hideWatched)) },
        selected = filter.hideWatched,
        icon = Icons.Rounded.Check.takeIf { filter.hideWatched },
    )

    NuvioDropdownChip(
        title = stringResource(Res.string.catalog_filter_sort),
        focusId = "catalog_filter_sort",
        label = if (filter.sort == CatalogSort.DEFAULT) {
            stringResource(Res.string.catalog_filter_sort)
        } else {
            catalogSortLabel(filter.sort)
        },
        selectedKey = filter.sort.name,
        options = CatalogSort.entries.map { NuvioDropdownOption(key = it.name, label = catalogSortLabel(it)) },
        onSelected = { onChange(filter.copy(sort = CatalogSort.valueOf(it.key))) },
        highlighted = filter.sort != CatalogSort.DEFAULT,
    )

    if (filter.isActive) {
        NuvioActionChip(
            label = stringResource(Res.string.catalog_filter_reset),
            focusId = "catalog_filter_reset",
            onClick = { onChange(CatalogFilter()) },
            icon = Icons.Rounded.Close,
        )
    }
}

internal fun showsCatalogListFooter(
    uiState: CatalogUiState,
    filterState: CatalogFilterState,
    isPaused: Boolean,
): Boolean =
    uiState.isLoading || uiState.errorMessage != null || filterState.isLoadingFacts || filterState.factsFailed ||
        isPaused || filterState.result.items.isEmpty()

/** What follows the last title: progress, a failure with its retry, or the offer to check more. */
@Composable
internal fun CatalogListFooter(
    uiState: CatalogUiState,
    filterState: CatalogFilterState,
    isPaused: Boolean,
    onCheckMore: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val isLoading = uiState.isLoading || filterState.isLoadingFacts
        val isIncomplete = uiState.errorMessage != null || filterState.factsFailed
        if (filterState.result.items.isEmpty() && !isLoading && !isIncomplete) {
            HomeEmptyStateCard(
                title = stringResource(Res.string.catalog_filter_empty_title),
                message = stringResource(Res.string.catalog_filter_empty_message),
            )
        }
        when {
            isLoading -> CatalogLoadingFooter()
            uiState.errorMessage != null -> CatalogFooterAction(
                message = stringResource(Res.string.catalog_filter_page_failed),
                action = stringResource(Res.string.action_retry),
                onClick = CatalogRepository::loadMore,
            )
            filterState.factsFailed -> CatalogFooterAction(
                message = stringResource(Res.string.catalog_filter_scores_failed),
                action = stringResource(Res.string.action_retry),
                onClick = MdbListTitleFactsRepository::retry,
            )
            isPaused -> CatalogFooterAction(
                message = null,
                action = stringResource(Res.string.catalog_filter_check_more),
                onClick = onCheckMore,
            )
        }
    }
}

@Composable
private fun CatalogFooterAction(
    message: String?,
    action: String,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier.padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (message != null) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        // A controller row of its own: the row of filter chips counts as the top of the page.
        NuvioActionChip(
            label = action,
            focusId = "catalog_footer_action",
            onClick = onClick,
            groupKey = "catalog_footer",
        )
    }
}

@Composable
private fun catalogFilterStatus(result: CatalogFilterResult, isListComplete: Boolean): String {
    val matches = stringResource(
        if (isListComplete && result.pending.isEmpty()) {
            Res.string.catalog_filter_status_complete
        } else {
            Res.string.catalog_filter_status
        },
        result.items.size,
        result.checkedCount,
    )
    if (result.missingDataCount == 0) return matches
    return matches + " · " + stringResource(Res.string.catalog_filter_status_missing, result.missingDataCount)
}

@Composable
private fun catalogAgeLabel(age: CatalogAgeFilter): String =
    when (age) {
        CatalogAgeFilter.ANY -> stringResource(Res.string.catalog_filter_age_any)
        CatalogAgeFilter.ADULTS -> stringResource(Res.string.catalog_filter_age_adults)
        else -> stringResource(Res.string.catalog_filter_age_up_to, age.ages.last)
    }

@Composable
private fun catalogSortLabel(sort: CatalogSort): String =
    stringResource(
        when (sort) {
            CatalogSort.DEFAULT -> Res.string.catalog_filter_sort_default
            CatalogSort.SCORE -> Res.string.catalog_filter_sort_score
            CatalogSort.NEWEST -> Res.string.catalog_filter_sort_newest
            CatalogSort.OLDEST -> Res.string.catalog_filter_sort_oldest
            CatalogSort.TITLE -> Res.string.catalog_filter_sort_title
        },
    )

@Composable
private fun catalogScoreSourceLabel(source: String): String =
    stringResource(
        when (source) {
            MdbListMetadataService.PROVIDER_IMDB -> Res.string.source_imdb
            MdbListMetadataService.PROVIDER_TMDB -> Res.string.source_tmdb
            MdbListMetadataService.PROVIDER_TOMATOES -> Res.string.source_rotten_tomatoes
            MdbListMetadataService.PROVIDER_METACRITIC -> Res.string.source_metacritic
            MdbListMetadataService.PROVIDER_TRAKT -> Res.string.source_trakt
            MdbListMetadataService.PROVIDER_LETTERBOXD -> Res.string.source_letterboxd
            MdbListMetadataService.PROVIDER_AUDIENCE -> Res.string.source_audience_score
            MdbListMetadataService.PROVIDER_MAL -> Res.string.source_mal
            else -> Res.string.catalog_filter_score_source_list
        },
    )

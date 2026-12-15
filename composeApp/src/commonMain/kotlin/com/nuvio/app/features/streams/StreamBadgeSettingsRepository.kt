package com.nuvio.app.features.streams

import com.nuvio.app.core.i18n.localizedBadgeEnterUrl
import com.nuvio.app.core.i18n.localizedBadgeImportFailed
import com.nuvio.app.core.i18n.localizedBadgeUrlSchemeInvalid
import com.nuvio.app.features.addons.httpGetText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

data class StreamBadgeSettingsUiState(
    val rules: StreamBadgeRules = StreamBadgeRules(),
    val showFileSizeBadges: Boolean = true,
    val showAddonLogo: Boolean = false,
    val showInPlayer: Boolean = false,
    val playerBadgeSource: String = "",
    val badgePlacement: StreamBadgePlacement = StreamBadgePlacement.BOTTOM,
    val badgeSize: StreamBadgeSize = StreamBadgeSize.WEBSITE,
    val backgroundMode: StreamBackgroundMode = StreamBackgroundMode.Normal,
    val cardFormatter: StreamCardFormatterKind = StreamCardFormatterKind.NUVIODV_STANDARD,
)

enum class StreamBackgroundMode {
    Normal,
    Cinematic,
}

enum class StreamBadgePlacement {
    TOP,
    BOTTOM,
}

/** How tall stream badges are drawn. Badge packs draw long labels small, so a larger size keeps them readable. */
enum class StreamBadgeSize(val imageHeightDp: Int) {
    SMALL(16),
    WEBSITE(22),
    MEDIUM(26),
    LARGE(32),
}

object StreamBadgeSettingsRepository {
    private val _uiState = MutableStateFlow(StreamBadgeSettingsUiState())
    val uiState: StateFlow<StreamBadgeSettingsUiState> = _uiState.asStateFlow()

    @OptIn(ExperimentalSerializationApi::class)
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    private var hasLoaded = false
    private var streamBadgeRules = StreamBadgeRules()
    private var showFileSizeBadges = true
    private var showAddonLogo = false
    private var showInPlayer = false
    private var playerBadgeSource = ""
    private var badgePlacement = StreamBadgePlacement.BOTTOM
    private var badgeSize = StreamBadgeSize.WEBSITE
    private var backgroundMode = StreamBackgroundMode.Normal
    private var cardFormatter = StreamCardFormatterKind.NUVIODV_STANDARD

    fun ensureLoaded() {
        if (hasLoaded) return
        loadFromDisk()
    }

    fun onProfileChanged() {
        loadFromDisk()
    }

    fun clearLocalState() {
        hasLoaded = false
        streamBadgeRules = StreamBadgeRules()
        showFileSizeBadges = true
        showAddonLogo = false
        showInPlayer = false
        playerBadgeSource = ""
        badgePlacement = StreamBadgePlacement.BOTTOM
        badgeSize = StreamBadgeSize.WEBSITE
        backgroundMode = StreamBackgroundMode.Normal
        cardFormatter = StreamCardFormatterKind.NUVIODV_STANDARD
        _uiState.value = StreamBadgeSettingsUiState()
    }

    fun snapshot(): StreamBadgeRules {
        ensureLoaded()
        return _uiState.value.rules
    }

    fun showFileSizeBadgesSnapshot(): Boolean {
        ensureLoaded()
        return _uiState.value.showFileSizeBadges
    }

    fun badgePlacementSnapshot(): StreamBadgePlacement {
        ensureLoaded()
        return _uiState.value.badgePlacement
    }

    /** Downloads and reads the pack at [url] without changing any setting (for previews). */
    suspend fun fetchPack(url: String, displayName: String = ""): StreamBadgeImport {
        val normalizedUrl = url.trim()
        require(normalizedUrl.isNotBlank()) { localizedBadgeEnterUrl() }
        require(
            normalizedUrl.startsWith("https://", ignoreCase = true) ||
                normalizedUrl.startsWith("http://", ignoreCase = true),
        ) { localizedBadgeUrlSchemeInvalid() }
        return StreamBadgeRulesParser.parse(sourceUrl = normalizedUrl, payload = httpGetText(normalizedUrl))
            .copy(displayName = displayName.trim())
    }

    fun currentSlots(): StreamBadgeSlots {
        ensureLoaded()
        return StreamBadgeSlots(streamBadgeRules, playerBadgeSource, showInPlayer)
    }

    /** Puts [import] in the stream list slot (an already-fetched pack, such as a preview). */
    fun useListPack(import: StreamBadgeImport) = updateSlots { it.withListPack(import) }

    /** Puts [import] in the player slot. */
    fun usePlayerPack(import: StreamBadgeImport) = updateSlots { it.withPlayerPack(import) }

    suspend fun useListPack(url: String, displayName: String = ""): StreamBadgeImportResult =
        fetchThen(url, displayName) { useListPack(it) }

    suspend fun usePlayerPack(url: String, displayName: String = ""): StreamBadgeImportResult =
        fetchThen(url, displayName) { usePlayerPack(it) }

    fun setPlayerSameAsList() = updateSlots { it.withPlayerSameAsList() }

    fun setPlayerOff() = updateSlots { it.withPlayerOff() }

    fun removeListPack() = updateSlots { it.withoutListPack() }

    private suspend fun fetchThen(
        url: String,
        displayName: String,
        apply: (StreamBadgeImport) -> Unit,
    ): StreamBadgeImportResult = try {
        apply(fetchPack(url, displayName))
        StreamBadgeImportResult.Success(streamBadgeRules)
    } catch (error: Exception) {
        if (error is CancellationException) throw error
        StreamBadgeImportResult.Error(error.message ?: localizedBadgeImportFailed())
    }

    private fun updateSlots(transform: (StreamBadgeSlots) -> StreamBadgeSlots) {
        val current = currentSlots()
        val next = transform(current)
        if (next == current) return
        storeSlots(next)
        publish()
    }

    private fun storeSlots(slots: StreamBadgeSlots) {
        if (slots.rules != streamBadgeRules) {
            streamBadgeRules = slots.rules
            saveStreamBadgeRules()
        }
        if (slots.playerSource != playerBadgeSource) {
            playerBadgeSource = slots.playerSource
            StreamBadgeSettingsStorage.savePlayerBadgeSource(playerBadgeSource)
        }
        if (slots.showInPlayer != showInPlayer) {
            showInPlayer = slots.showInPlayer
            StreamBadgeSettingsStorage.saveShowInPlayer(showInPlayer)
        }
    }

    fun setShowFileSizeBadges(enabled: Boolean) {
        ensureLoaded()
        if (showFileSizeBadges == enabled) return
        showFileSizeBadges = enabled
        StreamBadgeSettingsStorage.saveShowFileSizeBadges(enabled)
        publish()
    }

    fun setShowAddonLogo(enabled: Boolean) {
        ensureLoaded()
        if (showAddonLogo == enabled) return
        showAddonLogo = enabled
        StreamBadgeSettingsStorage.saveShowAddonLogo(enabled)
        publish()
    }

    fun setBadgePlacement(placement: StreamBadgePlacement) {
        ensureLoaded()
        if (badgePlacement == placement) return
        badgePlacement = placement
        StreamBadgeSettingsStorage.saveStreamBadgePlacement(placement.name)
        publish()
    }

    fun setBadgeSize(size: StreamBadgeSize) {
        ensureLoaded()
        if (badgeSize == size) return
        badgeSize = size
        StreamBadgeSettingsStorage.saveStreamBadgeSize(size.name)
        publish()
    }

    fun setCardFormatter(formatter: StreamCardFormatterKind) {
        ensureLoaded()
        if (cardFormatter == formatter) return
        cardFormatter = formatter
        StreamBadgeSettingsStorage.saveStreamCardFormatter(formatter.name)
        publish()
    }

    fun setBackgroundMode(mode: StreamBackgroundMode) {
        ensureLoaded()
        if (backgroundMode == mode) return
        backgroundMode = mode
        StreamBadgeSettingsStorage.saveStreamBackgroundMode(mode.name.lowercase())
        publish()
    }

    private fun loadFromDisk() {
        hasLoaded = true
        val storedRules = parseStreamBadgeRules(StreamBadgeSettingsStorage.loadStreamBadgeRules())
        val legacyRules = if (storedRules == null) {
            parseStreamBadgeRules(StreamBadgeSettingsStorage.loadLegacyDebridStreamBadgeRules())
        } else {
            null
        }
        streamBadgeRules = storedRules ?: legacyRules ?: StreamBadgeRules()
        showFileSizeBadges = StreamBadgeSettingsStorage.loadShowFileSizeBadges() ?: true
        showAddonLogo = StreamBadgeSettingsStorage.loadShowAddonLogo() ?: false
        showInPlayer = StreamBadgeSettingsStorage.loadShowInPlayer() ?: false
        playerBadgeSource = StreamBadgeSettingsStorage.loadPlayerBadgeSource().orEmpty()
        backgroundMode = StreamBadgeSettingsStorage.loadStreamBackgroundMode()
            ?.let { storedMode -> StreamBackgroundMode.entries.firstOrNull { it.name.equals(storedMode, ignoreCase = true) } }
            ?: StreamBackgroundMode.Normal
        badgePlacement = StreamBadgeSettingsStorage.loadStreamBadgePlacement()
            ?.let { storedPlacement ->
                StreamBadgePlacement.entries.firstOrNull { placement ->
                    placement.name.equals(storedPlacement, ignoreCase = true)
                }
            }
            ?: StreamBadgePlacement.BOTTOM
        cardFormatter = StreamBadgeSettingsStorage.loadStreamCardFormatter()
            ?.let { stored -> StreamCardFormatterKind.entries.firstOrNull { it.name.equals(stored, ignoreCase = true) } }
            ?: StreamCardFormatterKind.NUVIODV_STANDARD
        badgeSize = StreamBadgeSettingsStorage.loadStreamBadgeSize()
            ?.let { stored -> StreamBadgeSize.entries.firstOrNull { it.name.equals(stored, ignoreCase = true) } }
            ?: StreamBadgeSize.WEBSITE
        if (legacyRules != null) {
            saveStreamBadgeRules()
            StreamBadgeSettingsStorage.clearLegacyDebridStreamBadgeRules()
        }
        // Older setups could hold three packs; keep the stream list pack and the player's own pack.
        val loaded = StreamBadgeSlots(streamBadgeRules, playerBadgeSource, showInPlayer)
        val pruned = loaded.pruned()
        if (pruned != loaded) storeSlots(pruned)
        publish()
    }

    private fun publish() {
        _uiState.value = StreamBadgeSettingsUiState(
            rules = streamBadgeRules,
            showFileSizeBadges = showFileSizeBadges,
            showAddonLogo = showAddonLogo,
            showInPlayer = showInPlayer,
            playerBadgeSource = playerBadgeSource,
            badgePlacement = badgePlacement,
            badgeSize = badgeSize,
            backgroundMode = backgroundMode,
            cardFormatter = cardFormatter,
        )
    }

    private fun saveStreamBadgeRules() {
        val normalizedRules = streamBadgeRules.normalized()
        val payload = if (normalizedRules.hasImport) {
            json.encodeToString(normalizedRules)
        } else {
            ""
        }
        StreamBadgeSettingsStorage.saveStreamBadgeRules(payload)
    }

    private fun parseStreamBadgeRules(value: String?): StreamBadgeRules? {
        if (value.isNullOrBlank()) return null
        val decodedRules = try {
            json.decodeFromString<StreamBadgeRules>(value)
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
        if (decodedRules?.normalized()?.hasImport == true) return decodedRules

        val legacyRules = try {
            json.decodeFromString<LegacyStreamBadgeRules>(value)
                .toBadgeRules()
                .normalized()
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
        return legacyRules?.takeIf { it.hasImport } ?: decodedRules
    }
}

@Serializable
private data class LegacyStreamBadgeRules(
    val sourceUrl: String = "",
    val filters: List<StreamBadgeFilter> = emptyList(),
    val groups: List<StreamBadgeGroup> = emptyList(),
) {
    fun toBadgeRules(): StreamBadgeRules =
        StreamBadgeRules(
            imports = listOf(
                StreamBadgeImport(
                    sourceUrl = sourceUrl,
                    filters = filters,
                    groups = groups,
                ),
            ),
        )
}

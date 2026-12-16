package com.nuvio.app.features.streams

import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.core.storage.ProfileScopedKey
import com.nuvio.app.core.sync.decodeSyncBoolean
import com.nuvio.app.core.sync.decodeSyncString
import com.nuvio.app.core.sync.encodeSyncBoolean
import com.nuvio.app.core.sync.encodeSyncString
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal actual object StreamBadgeSettingsStorage {
    private const val streamBadgeRulesKey = "stream_badge_rules"
    private const val showFileSizeBadgesKey = "show_file_size_badges"
    private const val showAddonLogoKey = "show_addon_logo"
    private const val showInPlayerKey = "show_badges_in_player"
    private const val playerBadgeSourceKey = "player_badge_source"
    private const val streamBackgroundModeKey = "stream_background_mode"
    private const val streamCardFormatterKey = "stream_card_formatter"
    private const val streamBadgePlacementKey = "stream_badge_placement"
    private const val streamBadgeSizeKey = "stream_badge_size"
    private const val legacyDebridStreamBadgeRulesKey = "debrid_stream_badge_rules"
    private val syncKeys = listOf(streamBadgeRulesKey, showFileSizeBadgesKey, showInPlayerKey, playerBadgeSourceKey, streamBadgePlacementKey, streamBackgroundModeKey)
    private val store = DesktopStorage.store("nuvio_stream_badge_settings")
    private val legacyDebridStore = DesktopStorage.store("nuvio_debrid_settings")

    actual fun loadStreamBadgeRules(): String? = loadString(streamBadgeRulesKey)
    actual fun saveStreamBadgeRules(rules: String) {
        saveString(streamBadgeRulesKey, rules)
        retireLegacyRulesIfSaved()
    }
    actual fun loadShowFileSizeBadges(): Boolean? = loadBoolean(showFileSizeBadgesKey)
    actual fun saveShowFileSizeBadges(enabled: Boolean) = saveBoolean(showFileSizeBadgesKey, enabled)
    actual fun loadShowAddonLogo(): Boolean? = loadBoolean(showAddonLogoKey)
    actual fun saveShowAddonLogo(enabled: Boolean) = saveBoolean(showAddonLogoKey, enabled)
    actual fun loadShowInPlayer(): Boolean? = loadBoolean(showInPlayerKey)
    actual fun saveShowInPlayer(enabled: Boolean) = saveBoolean(showInPlayerKey, enabled)
    actual fun loadPlayerBadgeSource(): String? = loadString(playerBadgeSourceKey)
    actual fun savePlayerBadgeSource(source: String) = saveString(playerBadgeSourceKey, source)
    actual fun loadStreamCardFormatter(): String? = loadString(streamCardFormatterKey)

    actual fun saveStreamCardFormatter(formatter: String) {
        saveString(streamCardFormatterKey, formatter)
    }

    actual fun loadStreamBackgroundMode(): String? = loadString(streamBackgroundModeKey)
    actual fun saveStreamBackgroundMode(mode: String) = saveString(streamBackgroundModeKey, mode)
    actual fun loadStreamBadgePlacement(): String? = loadString(streamBadgePlacementKey)
    actual fun saveStreamBadgePlacement(placement: String) = saveString(streamBadgePlacementKey, placement)
    actual fun loadStreamBadgeSize(): String? = loadString(streamBadgeSizeKey)
    actual fun saveStreamBadgeSize(size: String) = saveString(streamBadgeSizeKey, size)

    actual fun loadLegacyDebridStreamBadgeRules(): String? =
        legacyDebridStore.getString(ProfileScopedKey.of(legacyDebridStreamBadgeRulesKey))

    actual fun clearLegacyDebridStreamBadgeRules() = retireLegacyRulesIfSaved()

    // Once this profile's rules are on disk (migrated, edited, emptied or synced) the old copy must go, or the next
    // load would import it again. A failed save keeps the legacy copy for a retry.
    private fun retireLegacyRulesIfSaved() {
        if (!store.isDurable) return
        legacyDebridStore.remove(ProfileScopedKey.of(legacyDebridStreamBadgeRulesKey))
    }

    private fun loadString(key: String): String? = store.getString(ProfileScopedKey.of(key))
    private fun saveString(key: String, value: String) = store.putString(ProfileScopedKey.of(key), value)
    private fun loadBoolean(key: String): Boolean? = store.getBoolean(ProfileScopedKey.of(key))
    private fun saveBoolean(key: String, value: Boolean) = store.putBoolean(ProfileScopedKey.of(key), value)

    actual fun exportToSyncPayload(): JsonObject = buildJsonObject {
        loadStreamBadgeRules()?.let { put(streamBadgeRulesKey, encodeSyncString(it)) }
        loadShowFileSizeBadges()?.let { put(showFileSizeBadgesKey, encodeSyncBoolean(it)) }
        loadShowInPlayer()?.let { put(showInPlayerKey, encodeSyncBoolean(it)) }
        loadPlayerBadgeSource()?.let { put(playerBadgeSourceKey, encodeSyncString(it)) }
        loadStreamBackgroundMode()?.let { put(streamBackgroundModeKey, encodeSyncString(it)) }
        loadStreamBadgePlacement()?.let { put(streamBadgePlacementKey, encodeSyncString(it)) }
    }

    // Decoded first, then written in one atomic replace: an interrupted restore never leaves an emptied profile.
    actual fun replaceFromSyncPayload(payload: JsonObject) {
        val values = buildMap {
            payload.decodeSyncString(streamBadgeRulesKey)?.let { put(streamBadgeRulesKey, it) }
            payload.decodeSyncBoolean(showFileSizeBadgesKey)?.let { put(showFileSizeBadgesKey, it.toString()) }
            payload.decodeSyncBoolean(showInPlayerKey)?.let { put(showInPlayerKey, it.toString()) }
            payload.decodeSyncString(playerBadgeSourceKey)?.let { put(playerBadgeSourceKey, it) }
            payload.decodeSyncString(streamBackgroundModeKey)?.let { put(streamBackgroundModeKey, it) }
            payload.decodeSyncString(streamBadgePlacementKey)?.let { put(streamBadgePlacementKey, it) }
        }
        store.replace(
            removed = syncKeys.map(ProfileScopedKey::of),
            values = values.mapKeys { (key, _) -> ProfileScopedKey.of(key) },
        )
        if (streamBadgeRulesKey in values) retireLegacyRulesIfSaved()
    }
}

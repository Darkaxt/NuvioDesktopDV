package com.nuvio.app.features.streams

enum class PlayerBadgeMode {
    OFF,
    SAME_AS_LIST,
    OWN_PACK,
}

/**
 * The two badge slots: the stream list pack (the active import) and what the player shows (nothing, the same
 * pack, or a pack of its own named by [playerSource]). Stored in the existing synced keys, so other builds
 * still read it. Every change keeps only the packs a slot uses.
 */
data class StreamBadgeSlots(
    val rules: StreamBadgeRules,
    val playerSource: String,
    val showInPlayer: Boolean,
) {
    // Read from the stored list, not a normalized copy: normalizing past the limit could drop the player's pack.
    val listImport: StreamBadgeImport?
        get() = rules.imports.filter { it.sourceUrl.isNotBlank() && it.filters.isNotEmpty() }
            .let { usable -> usable.firstOrNull { it.isActive } ?: usable.firstOrNull() }

    val playerOwnImport: StreamBadgeImport?
        get() = if (!showInPlayer || playerSource.isBlank()) {
            null
        } else {
            val list = listImport
            rules.imports.firstOrNull { import ->
                import !== list && import.filters.isNotEmpty() &&
                    import.sourceUrl.trim().equals(playerSource.trim(), ignoreCase = true) &&
                    !import.sourceUrl.trim().equals(list?.sourceUrl?.trim(), ignoreCase = true)
            }
        }

    val playerMode: PlayerBadgeMode
        get() = when {
            !showInPlayer || listImport == null -> PlayerBadgeMode.OFF
            playerOwnImport != null -> PlayerBadgeMode.OWN_PACK
            else -> PlayerBadgeMode.SAME_AS_LIST
        }

    /** Choosing a pack a slot already shows only refreshes that pack's content; nothing else is trimmed. */
    private fun refreshed(import: StreamBadgeImport): StreamBadgeSlots = copy(
        rules = rules.copy(
            imports = rules.imports.map { existing ->
                if (sameUrl(existing.sourceUrl, import.sourceUrl)) {
                    import.copy(sourceUrl = existing.sourceUrl, isActive = existing.isActive)
                } else {
                    existing
                }
            },
        ),
    )

    fun withListPack(import: StreamBadgeImport): StreamBadgeSlots {
        if (sameUrl(listImport?.sourceUrl, import.sourceUrl)) return refreshed(import)
        val keptPlayer = playerOwnImport?.takeUnless { it.sourceUrl.trim().equals(import.sourceUrl.trim(), ignoreCase = true) }
        return copy(
            rules = rules.keepOnly(listOfNotNull(keptPlayer?.sourceUrl)).upsert(import, activate = true),
            playerSource = keptPlayer?.sourceUrl.orEmpty(),
        ).pruned()
    }

    fun withPlayerPack(import: StreamBadgeImport): StreamBadgeSlots {
        val list = listImport ?: return withListPack(import).withPlayerSameAsList()
        val alreadyShown = when (playerMode) {
            PlayerBadgeMode.SAME_AS_LIST -> sameUrl(list.sourceUrl, import.sourceUrl)
            PlayerBadgeMode.OWN_PACK -> sameUrl(playerOwnImport?.sourceUrl, import.sourceUrl)
            PlayerBadgeMode.OFF -> false
        }
        if (alreadyShown) return refreshed(import)
        if (import.sourceUrl.trim().equals(list.sourceUrl, ignoreCase = true)) return withPlayerSameAsList()
        return copy(
            rules = rules.keepOnly(listOf(list.sourceUrl)).upsert(import, activate = false),
            playerSource = import.sourceUrl.trim(),
            showInPlayer = true,
        ).pruned()
    }

    fun withPlayerSameAsList(): StreamBadgeSlots = copy(playerSource = "", showInPlayer = true).pruned()

    fun withPlayerOff(): StreamBadgeSlots = copy(playerSource = "", showInPlayer = false).pruned()

    fun withoutListPack(): StreamBadgeSlots = StreamBadgeSlots(StreamBadgeRules(), playerSource = "", showInPlayer = false)

    /** Drops packs no slot uses and a player source that no longer names a pack of its own. */
    fun pruned(): StreamBadgeSlots {
        val list = listImport ?: return withoutListPack()
        val ownPlayer = playerOwnImport
        return copy(
            rules = rules.keepOnly(listOfNotNull(list.sourceUrl, ownPlayer?.sourceUrl)),
            playerSource = ownPlayer?.sourceUrl.orEmpty(),
        )
    }
}

private fun sameUrl(a: String?, b: String?): Boolean =
    !a.isNullOrBlank() && !b.isNullOrBlank() && a.trim().equals(b.trim(), ignoreCase = true)

/** A short name for a pack URL: repository and file for GitHub, otherwise host and file. */
internal fun badgePackUrlLabel(url: String): String {
    val withoutQuery = url.trim().substringBefore('?').substringBefore('#')
    val afterScheme = withoutQuery.substringAfter("://")
    val host = afterScheme.substringBefore('/')
    val segments = afterScheme.substringAfter('/', "").split('/').filter { it.isNotBlank() }
    val stem = segments.lastOrNull()?.substringBeforeLast(".json")?.ifBlank { null } ?: return host.ifBlank { url }
    return if (host.equals("raw.githubusercontent.com", ignoreCase = true) && segments.size >= 3) {
        "${segments[1]}/$stem"
    } else {
        "$host/$stem"
    }
}

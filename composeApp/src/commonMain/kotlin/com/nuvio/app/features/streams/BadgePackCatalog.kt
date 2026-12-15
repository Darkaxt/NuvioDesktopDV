package com.nuvio.app.features.streams

import com.nuvio.app.features.addons.httpGetText
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** A badge pack listed on nuviobadges.com. */
data class BadgePack(
    val id: String,
    val name: String,
    val creator: String,
    val url: String,
    val note: String,
    val badgeCount: Int,
    val hasTextBadges: Boolean,
    val forLightScreens: Boolean,
    val animated: Boolean,
    val preview: List<BadgePackPreview>,
)

data class BadgePackPreview(val name: String, val imageUrl: String)

enum class BadgePackKind { ANY, IMAGES, WITH_TEXT }

enum class BadgePackScreen { ANY, DARK, LIGHT }

data class BadgePackFilter(
    val query: String = "",
    val kind: BadgePackKind = BadgePackKind.ANY,
    val screen: BadgePackScreen = BadgePackScreen.ANY,
    val animatedOnly: Boolean = false,
) {
    fun apply(packs: List<BadgePack>): List<BadgePack> {
        val needle = query.trim()
        return packs.filter { pack ->
            (needle.isEmpty() || listOf(pack.name, pack.creator, pack.note).any { it.contains(needle, ignoreCase = true) }) &&
                when (kind) {
                    BadgePackKind.ANY -> true
                    BadgePackKind.IMAGES -> !pack.hasTextBadges
                    BadgePackKind.WITH_TEXT -> pack.hasTextBadges
                } &&
                when (screen) {
                    BadgePackScreen.ANY -> true
                    BadgePackScreen.DARK -> !pack.forLightScreens
                    BadgePackScreen.LIGHT -> pack.forLightScreens
                } &&
                (!animatedOnly || pack.animated)
        }
    }
}

/** The pack list nuviobadges.com builds its pages from, loaded once per session. */
object BadgePackCatalog {
    const val SITE_URL = "https://nuviobadges.com/"
    private const val DATA_URL = "https://nuviobadges.com/data/packs.js"

    @OptIn(ExperimentalSerializationApi::class)
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    private val mutex = Mutex()
    private var cached: List<BadgePack>? = null

    suspend fun load(): List<BadgePack> = mutex.withLock {
        cached ?: parse(httpGetText(DATA_URL)).also { cached = it }
    }

    /** Reads `window.NUVIO_PACKS = {...};` from the site's data script. */
    fun parse(script: String): List<BadgePack> {
        val start = script.indexOf('{')
        val end = script.lastIndexOf('}')
        require(start >= 0 && end > start) { "nuviobadges.com sent no pack list." }
        val payload = try {
            json.decodeFromString(CatalogPayload.serializer(), script.substring(start, end + 1))
        } catch (error: SerializationException) {
            throw IllegalArgumentException("nuviobadges.com pack list could not be read: ${error.message.orEmpty()}")
        }
        return payload.packs.mapNotNull { pack ->
            val url = pack.url?.trim().orEmpty()
            val name = pack.name?.trim().orEmpty()
            if (url.isEmpty() || name.isEmpty()) return@mapNotNull null
            BadgePack(
                id = pack.id ?: url,
                name = name,
                creator = pack.creator.orEmpty(),
                url = url,
                note = pack.note.orEmpty(),
                badgeCount = pack.badges ?: 0,
                hasTextBadges = pack.kind.equals("mixed", ignoreCase = true) || pack.kind.equals("text", ignoreCase = true),
                forLightScreens = pack.bg.equals("light", ignoreCase = true),
                animated = pack.animated == true,
                preview = pack.preview.mapNotNull { entry ->
                    val image = entry.image?.trim().orEmpty()
                    if (image.isEmpty()) null else BadgePackPreview(entry.name.orEmpty(), image)
                },
            )
        }
    }

    @Serializable
    private data class CatalogPayload(val packs: List<PackPayload> = emptyList())

    @Serializable
    private data class PackPayload(
        val id: String? = null,
        val name: String? = null,
        val creator: String? = null,
        val url: String? = null,
        val note: String? = null,
        val bg: String? = null,
        val kind: String? = null,
        val animated: Boolean? = null,
        val badges: Int? = null,
        val preview: List<PreviewPayload> = emptyList(),
    )

    @Serializable
    private data class PreviewPayload(
        @SerialName("n") val name: String? = null,
        @SerialName("i") val image: String? = null,
    )
}

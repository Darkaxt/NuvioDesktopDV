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
    val groupCount: Int = 0,
    /** The pack's categories as the site names them ("Resolution", "Subtitles"). */
    val groupNames: List<String> = emptyList(),
    val popularity: Double = 0.0,
    /** The site's sample release, with the badges the pack gives it. */
    val demo: BadgePackDemo? = null,
)

data class BadgePackPreview(val name: String, val imageUrl: String)

data class BadgePackDemo(val title: String, val release: String, val badges: List<BadgePackPreview>)

/** The site's orders; most badges first, as a pack covering more of a release is more useful. */
enum class BadgePackSort { MOST_BADGES, POPULAR, FEWEST, AZ }

/** The site's type selector. */
enum class BadgePackType { ALL, IMAGES, TEXT, ANIMATED, LIGHT }

data class BadgePackFilter(
    val query: String = "",
    val type: BadgePackType = BadgePackType.ALL,
    /** A category name from [BadgePackCatalog.categories]; blank keeps every pack. */
    val category: String = "",
    val sort: BadgePackSort = BadgePackSort.MOST_BADGES,
) {
    fun apply(packs: List<BadgePack>): List<BadgePack> {
        val needle = query.trim()
        val shown = packs.filter { pack ->
            (needle.isEmpty() || listOf(pack.name, pack.creator, pack.note).any { it.contains(needle, ignoreCase = true) }) &&
                when (type) {
                    BadgePackType.ALL -> true
                    BadgePackType.IMAGES -> !pack.hasTextBadges
                    BadgePackType.TEXT -> pack.hasTextBadges
                    BadgePackType.ANIMATED -> pack.animated
                    BadgePackType.LIGHT -> pack.forLightScreens
                } &&
                (category.isBlank() || pack.groupNames.any { it.equals(category, ignoreCase = true) })
        }
        val byName = compareBy<BadgePack, String>(String.CASE_INSENSITIVE_ORDER) { it.name }
        return when (sort) {
            BadgePackSort.MOST_BADGES -> shown.sortedWith(compareByDescending<BadgePack> { it.badgeCount }.then(byName))
            BadgePackSort.POPULAR -> shown.sortedWith(
                compareByDescending<BadgePack> { it.popularity }.thenByDescending { it.badgeCount }.then(byName),
            )
            BadgePackSort.FEWEST -> shown.sortedWith(compareBy<BadgePack> { it.badgeCount }.then(byName))
            BadgePackSort.AZ -> shown.sortedWith(byName)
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

    /** Every category the packs use, the most common first. */
    fun categories(packs: List<BadgePack>): List<String> =
        packs.flatMap { it.groupNames.distinct() }
            .groupingBy { it }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .map { it.key }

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
                preview = pack.preview.orEmpty().mapNotNull { it.toPreview() },
                groupCount = pack.groups ?: 0,
                groupNames = pack.groupNames.orEmpty().map { it.trim() }.filter { it.isNotEmpty() },
                popularity = pack.popularity ?: 0.0,
                demo = pack.demo.orEmpty().firstOrNull { !it.release.isNullOrBlank() }?.let { demo ->
                    BadgePackDemo(
                        title = demo.title.orEmpty(),
                        release = demo.release.orEmpty(),
                        badges = demo.badges.orEmpty().mapNotNull { it.toPreview() },
                    )
                },
            )
        }
    }

    private fun PreviewPayload.toPreview(): BadgePackPreview? {
        val url = image?.trim().orEmpty()
        return if (url.isEmpty()) null else BadgePackPreview(name.orEmpty(), url)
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
        val groups: Int? = null,
        val groupNames: List<String>? = null,
        val popularity: Double? = null,
        val preview: List<PreviewPayload>? = null,
        val demo: List<DemoPayload>? = null,
    )

    @Serializable
    private data class DemoPayload(
        val title: String? = null,
        val release: String? = null,
        val badges: List<PreviewPayload>? = null,
    )

    @Serializable
    private data class PreviewPayload(
        @SerialName("n") val name: String? = null,
        @SerialName("i") val image: String? = null,
    )
}

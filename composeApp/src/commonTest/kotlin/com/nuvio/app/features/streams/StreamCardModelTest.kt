package com.nuvio.app.features.streams

import com.nuvio.app.features.usenet.USENET_BADGE_AVAILABLE
import com.nuvio.app.features.usenet.USENET_BADGE_SEASON_PACK
import com.nuvio.app.features.usenet.USENET_BADGE_STYLE_LABEL
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StreamCardModelTest {
    private fun badge(name: String, group: String, image: String = "https://example.test/${name.lowercase()}.png") =
        StreamBadge(name = name, imageURL = image, group = group)

    private fun filter(name: String, pattern: String, group: String) = CompiledStreamBadgeFilter(
        name = name,
        badge = badge(name, group),
        regex = compileBadgeRegex(pattern)!!,
    )

    private fun build(stream: StreamItem, lookup: List<CompiledStreamBadgeFilter> = emptyList()) =
        StreamCardModelBuilder.build(
            stream,
            StreamCardFieldsReader.read(stream, StreamCardFormatterKind.NUVIODV_STANDARD),
            lookup,
        )

    private fun names(items: List<CardItem>) = items.map {
        when (it) {
            is CardItem.Badge -> "img:" + it.badge.name
            is CardItem.Text -> it.text
        }
    }

    @Test
    fun `compiled badges carry their pack group`() {
        val rules = StreamBadgeRules(
            imports = listOf(
                StreamBadgeImport(
                    sourceUrl = "https://example.test/pack.json",
                    filters = listOf(
                        StreamBadgeFilter(groupId = "gq", name = "REMUX", pattern = "(?i)remux", imageURL = "https://example.test/r.png"),
                    ),
                    groups = listOf(StreamBadgeGroup(id = "gq", name = "Quality")),
                ),
            ),
        )
        assertEquals("quality gq", StreamBadgeMatcher.compile(rules).single().badge.group)
    }

    @Test
    fun `stats lines of the formatter are not badge matched`() {
        val filters = listOf(
            filter("3D", "(?i)\\b3d\\b", "picture gv"),
            filter("TorrentGalaxy", "(?i)torrentgalaxy", "trackers tracker"),
            filter("REMUX", "(?i)remux", "quality gq"),
        )
        val names = StreamBadgeMatcher.matchedNames(CardFixtures.severance.copy(description = CardFixtures.severance.description + "📀 REMUX"), filters)
        assertEquals(listOf("REMUX"), names)
        assertTrue(StreamBadgeMatcher.matchedNames(CardFixtures.lotr, filters).none { it == "TorrentGalaxy" })
    }

    @Test
    fun `slots are assigned by group keyword`() {
        assertEquals(StreamBadgeSlot.RESOLUTION, slotOf("resolution resolution"))
        assertEquals(StreamBadgeSlot.SOURCE, slotOf("media source gs"))
        assertEquals(StreamBadgeSlot.DELIVERY, slotOf("debrid & delivery gd"))
        assertEquals(StreamBadgeSlot.NETWORK, slotOf("streaming services gst"))
        assertEquals(StreamBadgeSlot.TRACKER, slotOf("trackers tracker"))
        assertEquals(StreamBadgeSlot.SUBS, slotOf("subtitles gsu"))
        assertEquals(StreamBadgeSlot.SKIP, slotOf("live tv glive"))
        assertEquals(StreamBadgeSlot.FLAGS, slotOf("misc gm"))
    }

    @Test
    fun `one badge per fact within a slot`() {
        val stream = CardFixtures.lotr.copy(
            badges = listOf(
                badge("REMUX", "media source gs"),
                badge("Remux 1", "quality gq"),
                badge("WEB", "media source gs"),
                badge("WEB-DL", "quality gq"),
            ),
        )
        assertEquals(listOf("img:REMUX", "img:WEB-DL"), names(build(stream).video.first()))
    }

    @Test
    fun `audio and subtitle languages are looked up by flag`() {
        val english = filter("English", "(?i)english", "languages gl")
        val m = build(CardFixtures.dune, listOf(english))
        assertEquals(listOf("img:English", "Italian"), names(m.audioLangs))
        assertEquals(listOf("img:English"), names(m.subs))
    }

    @Test
    fun `text chips for pack slots carry their slot for a fallback badge`() {
        val english = filter("English", "(?i)english", "languages gl")
        val m = build(CardFixtures.dune, listOf(english))
        assertEquals(StreamBadgeSlot.LANG, (m.audioLangs.last() as CardItem.Text).slot)
        val lotr = build(CardFixtures.lotr)
        assertEquals(listOf(StreamBadgeSlot.SOURCE, StreamBadgeSlot.CODEC), lotr.video.map { (it.single() as CardItem.Text).slot })
        assertEquals(StreamBadgeSlot.VISUAL, (lotr.visual.first() as CardItem.Text).slot)
        // the release group has no pack slot; it takes the pack's general look
        assertNull((lotr.release.first().single() as CardItem.Text).slot)
    }

    @Test
    fun `indexer and network on the stats line are looked up`() {
        val m = build(
            CardFixtures.lotr,
            listOf(filter("TorrentGalaxy", "(?i)torrentgalaxy", "trackers tracker")),
        )
        assertEquals(listOf("FraMeSToR", "img:TorrentGalaxy"), m.release.map { names(it).single() })
        val got = build(CardFixtures.got, listOf(filter("HBO Max", "(?i)hmax|hbo", "streaming services gst")))
        assertEquals("img:HBO Max", names(got.release.last()).single())
    }

    @Test
    fun `big file badges go to the stats column`() {
        val stream = CardFixtures.lotr.copy(
            badges = listOf(badge("Big file 50 GB+", "debrid & delivery gd"), badge("Cached", "debrid & delivery gd")),
        )
        val m = build(stream)
        assertEquals(listOf("img:Big file 50 GB+"), names(m.sizeBadges))
        assertEquals(listOf("img:Cached"), names(m.delivery))
    }

    @Test
    fun `without a pack every slot gets text chips`() {
        val m = build(CardFixtures.lotr)
        assertNull(m.resolutionBadge)
        assertEquals("4K", m.resolutionText)
        assertEquals("UHD", m.resolutionTier)
        assertEquals(listOf("BluRay REMUX", "HEVC"), m.video.map { names(it).single() })
        assertTrue("MKV" in names(m.titleChips))
        assertTrue("Extended" in names(m.titleChips))
        assertEquals(listOf("Big file"), names(m.sizeBadges))
        assertEquals(listOf("DV", "10bit"), names(m.visual))
        assertEquals(true, m.readyPill)
        assertEquals("TB", m.service)
    }

    @Test
    fun `usenet label badges go to delivery and title chips`() {
        val label = { name: String -> StreamBadge(name = name, tagStyle = USENET_BADGE_STYLE_LABEL) }
        val stream = CardFixtures.got.copy(badges = listOf(label(USENET_BADGE_AVAILABLE), label(USENET_BADGE_SEASON_PACK)))
        val m = build(stream)
        assertTrue(USENET_BADGE_AVAILABLE in names(m.delivery))
        assertTrue(USENET_BADGE_SEASON_PACK in names(m.titleChips))
    }

    @Test
    fun `inner addon is shown only when it differs from the stream addon`() {
        assertEquals("Torrentio", (build(CardFixtures.lotr).innerAddon as CardItem.Text).text)
        assertNull(build(CardFixtures.lotr.copy(addonName = "Torrentio")).innerAddon)
    }

    @Test
    fun `stats column lists size, bitrate, duration, seeders and age`() {
        assertEquals(listOf("💾 2.1 GB / 21.4 GB", "📊 4.5 Mbps", "⏱️ 1h 2m"), build(CardFixtures.got).stats)
        assertEquals(listOf("💾 9.6 GB", "📊 16.8 Mbps", "⏱️ 1h 16m", "🕰️ 3d"), build(CardFixtures.severance).stats)
    }

    @Test
    fun `a stream with nothing parsed falls back to its text`() {
        val m = build(StreamItem(name = "Some Addon", description = "Watch now", addonName = "X", addonId = "x"))
        assertTrue(m.fallback)
        assertFalse(build(CardFixtures.lotr).fallback)
    }

    @Test
    fun `an untitled stream keeps its description`() {
        val m = build(StreamItem(name = "Some Addon", description = "Watch now in HD", addonName = "X", addonId = "x"))
        assertEquals("Watch now in HD", m.subtitle)
        assertNull(build(CardFixtures.lotr).subtitle)
    }

    @Test
    fun `player badges are deduplicated per slot`() {
        val deduped = dedupePerSlot(listOf(badge("REMUX", "media source gs"), badge("Remux 1", "quality gq"), badge("DV", "hdr gv")))
        assertEquals(listOf("REMUX", "DV"), deduped.map { it.name })
    }

    @Test
    fun `a pack without size artwork still says Big file`() {
        val m = build(CardFixtures.lotr, listOf(filter("English", "(?i)english", "languages gl")))
        assertEquals(listOf("Big file"), names(m.sizeBadges))
    }

    @Test
    fun `a filled text badge without an image is drawn in its slot`() {
        val text = badge("REMUX", "media source gs", image = "").copy(tagStyle = "filled")
        assertTrue(text.isDrawable())
        val m = build(CardFixtures.lotr.copy(badges = listOf(text)))
        assertTrue("img:REMUX" in m.video.flatMap { names(it) })
    }

    @Test
    fun `size art that does not match this file still leaves Big file`() {
        val m = build(CardFixtures.lotr, listOf(filter("100 GB+", "(?i)100 GB", "debrid & delivery gd")))
        assertEquals(listOf("Big file"), names(m.sizeBadges))
    }

    @Test
    fun `player rows say Big file only without a matched size badge`() {
        val big = 92_400_000_000L
        assertTrue(needsBigFileText(emptyList(), big))
        assertTrue(needsBigFileText(listOf(badge("English", "languages gl")), big))
        assertFalse(needsBigFileText(listOf(badge("Big file 50 GB+", "debrid & delivery gd")), big))
        assertFalse(needsBigFileText(emptyList(), 4_000_000_000L))
        // A matched size rule the player cannot draw (no art, not filled) must not hide Big file.
        assertTrue(needsBigFileText(listOf(badge("Big file 50 GB+", "debrid & delivery gd", image = "")), big))
    }
}

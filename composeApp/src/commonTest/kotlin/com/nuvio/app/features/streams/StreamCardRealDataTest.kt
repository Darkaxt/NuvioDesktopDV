package com.nuvio.app.features.streams

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

// Real AIOStreams output captured from the owner's addons (2026-12-15), not invented samples.
internal object RealStreams {
    val wildwoodComet = StreamItem(
        name = "🍿 4K • 🌈 DV",
        description = "🎬 Wildwood (2026) \n📀 WEB-DL ⚙️ HEVC ⏱️ 2h:10m:25s \n🎶 DD | DD+ | Atmos 🔊 2.0 | 5.1 🗣️ 🇬🇧 / 🇷🇺 " +
            "💬 🇬🇧 / 🇷🇺 \n💾 24.6 GB 📊 25.2 Mbps \n📡 DebridAccount|torbox \n⚡ Ready (PM) 🧩 Comet - Goldy ",
        behaviorHints = StreamBehaviorHints(filename = "Wildwood.2026.x265.WEB-DL.2160p.HDR-DV.mkv"),
        addonName = "AIOStreams",
        addonId = "aio",
    )
    val wildwoodOrion = StreamItem(
        name = "🍿 4K • 🌈 DV",
        description = "🎬 Wildwood (2026) \n📀 WEB-DL ⚙️ HEVC \n🎶 DD+ | Atmos 🔊 5.1 🗣️ 🇬🇧 💬 🇬🇧 / 🇪🇸 \n" +
            "💾 24.8 GB 📊 25.4 Mbps \n🏷️ BTM 📡 thepiratebay \n⚡ Ready (PM) 🧩 Orion ",
        addonName = "AIOStreams",
        addonId = "aio",
    )
    val goblinMeteor = StreamItem(
        name = "🎫 1080p",
        description = "🎬 So What's Wrong With Getting Reborn As A Goblin 🍂 S01 📼 E11 \n📀 WEB-DL ⚙️ AVC \n" +
            "🎶 AAC 🔊 2.0 \n💾 1.12 GB 📊 6.24 Mbps \n🏷️ Unfucked 🎭 Crunchyroll \n⚡ Ready (PM) 🧩 Meteor - Midnight ",
        behaviorHints = StreamBehaviorHints(
            filename = "[Unfucked] So What's Wrong with Getting Reborn as a Goblin - S01E11 (1080p CR WEB-DL).mkv",
        ),
        addonName = "AIOStreams",
        addonId = "aio",
    )
    val goblinEasynews = StreamItem(
        name = "🎫 1080p",
        description = "🎬 So What's Wrong With Getting Reborn As A Goblin 🍂 S01 📼 E11 \n📀 WEB-DL ⚙️ AVC ⏱️ 23m:40s \n" +
            "🎶 AAC 🗣️ 🇯🇵 💬 🇬🇧 / 🇪🇸 / 🇸🇦 / 🇩🇪 / 🇫🇷 / 🇮🇩 / 🇮🇹 / 🇲🇾 / 🇵🇹 / 🇷🇺 / 🇨🇳 \n" +
            "💾 1.12 GB 📊 6.33 Mbps 🕰️ 13h \n🏷️ Unfucked 📡 Easynews 🎭 Crunchyroll \n⚡ Ready (EN) ☁️ Usenet 🧩 Easynews Search ",
        behaviorHints = StreamBehaviorHints(
            filename = "[Unfucked].So.What's.Wrong.with.Getting.Reborn.as.a.Goblin.-.S01E11.(1080p.CR.WEB-DL).mkv",
        ),
        addonName = "AIOStreams",
        addonId = "aio",
    )
}

class StreamCardRealDataTest {
    private fun badge(name: String, group: String) =
        StreamBadge(name = name, imageURL = "https://example.test/${name.lowercase()}.webp", group = group)

    private fun filter(name: String, pattern: String, group: String) = CompiledStreamBadgeFilter(
        name = name,
        badge = badge(name, group),
        regex = compileBadgeRegex(pattern)!!,
    )

    private fun fields(stream: StreamItem) = StreamCardFieldsReader.read(stream, StreamCardFormatterKind.NUVIODV_STANDARD)

    private fun names(items: List<CardItem>) = items.map {
        when (it) {
            is CardItem.Badge -> "img:" + it.badge.name
            is CardItem.Text -> it.text
        }
    }

    @Test
    fun `audio values without a badge stay beside the badged ones`() {
        val atmos = filter("Atmos", "(?i)atmos", "audio ga")
        val surround = filter("5.1", "5\\.1", "audio channels gc")
        val stream = RealStreams.wildwoodComet.copy(badges = listOf(atmos.badge, surround.badge))
        val m = StreamCardModelBuilder.build(stream, fields(stream), listOf(atmos, surround))

        assertEquals(listOf("DD", "DD+", "img:Atmos", "2.0", "img:5.1"), names(m.audio.single()))
    }

    @Test
    fun `a debrid account is not an indexer`() {
        assertNull(fields(RealStreams.wildwoodComet).indexer)
        assertEquals("thepiratebay", fields(RealStreams.wildwoodOrion).indexer)
    }

    @Test
    fun `a video tag at the end of the filename is not a release group`() {
        assertNull(fields(RealStreams.wildwoodComet).group)
        assertEquals("BTM", fields(RealStreams.wildwoodOrion).group)
    }

    @Test
    fun `the inner addon drops its preset name and the puzzle prefix`() {
        val m = StreamCardModelBuilder.build(RealStreams.goblinMeteor, fields(RealStreams.goblinMeteor), emptyList())
        assertEquals("Meteor", (m.innerAddon as CardItem.Text).text)
    }

    @Test
    fun `the same release from another addon fills missing languages, subtitles and duration`() {
        val index = StreamReleaseIndex.from(
            listOf(RealStreams.goblinMeteor, RealStreams.goblinEasynews, RealStreams.wildwoodOrion),
            StreamCardFormatterKind.NUVIODV_STANDARD,
        )
        val enriched = index.enrich(fields(RealStreams.goblinMeteor))

        assertEquals(listOf("🇯🇵"), enriched.audioLangs)
        assertEquals(11, enriched.subLangs.size)
        assertEquals("23m:40s", enriched.duration)
        // Facts about this copy are never borrowed.
        assertNull(enriched.indexer)
        assertNull(enriched.age)
        assertEquals("PM", enriched.service)
        assertEquals("Meteor - Midnight", enriched.innerAddon)
    }

    @Test
    fun `a release of another size is not used to fill gaps`() {
        val bigger = RealStreams.goblinEasynews.copy(description = RealStreams.goblinEasynews.description!!.replace("1.12 GB", "2.40 GB"))
        val index = StreamReleaseIndex.from(listOf(RealStreams.goblinMeteor, bigger), StreamCardFormatterKind.NUVIODV_STANDARD)
        val enriched = index.enrich(fields(RealStreams.goblinMeteor))

        assertEquals(emptyList(), enriched.subLangs)
        assertNull(enriched.duration)
    }
}

package com.nuvio.app.features.streams

import com.nuvio.app.features.debrid.DebridProviders
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Fixtures are the owner's AIOStreams formatter output ("NuvioDV standard") used in the design lab.
internal object CardFixtures {
    val lotr = StreamItem(
        name = "🍿 4K • 🌈 DV • 🖍️ 10bit • 🎞️ Extended",
        description = "🎬 The Lord Of The Rings The Fellowship Of The Ring (2001) \n📀 BluRay REMUX ⚙️ HEVC ⏱️ 3h 48m \n" +
            "🎶 TrueHD | Atmos 🔊 7.1 🗣️ 🇬🇧 / 🇪🇸 / 🇫🇷 / 🇩🇪 💬 🇬🇧 / 🇪🇸 \n💾 92.4 GB 📊 54.1 Mbps \n" +
            "🏷️ FraMeSToR 📡 TorrentGalaxy \n⚡ Ready (TB) 🧩 Torrentio \n",
        behaviorHints = StreamBehaviorHints(
            filename = "The.Lord.of.the.Rings.The.Fellowship.of.the.Ring.2001.Extended.2160p.UHD.BluRay.REMUX.DV.HDR.HEVC.TrueHD.Atmos.7.1-FraMeSToR.mkv",
        ),
        addonName = "AIOStreams",
        addonId = "aio",
    )
    val got = StreamItem(
        name = "🎫 1080p",
        description = "🎬 Game Of Thrones (2011) 🍂 S01 📼 E01 \n📀 WEB-DL ⚙️ AVC ⏱️ 1h 2m \n🎶 DD+ 🔊 5.1 🗣️ 🇬🇧 \n" +
            "💾 2.1 GB 📁 21.4 GB 📊 4.5 Mbps \n🏷️ NTb 📡 Knaben 🎭 HMAX \n⚡ Ready (RD) 🧩 Comet \n",
        behaviorHints = StreamBehaviorHints(filename = "Game.of.Thrones.S01E01.Winter.Is.Coming.1080p.HMAX.WEB-DL.DD5.1.H.264-NTb.mkv"),
        addonName = "AIOStreams",
        addonId = "aio",
    )
    val dune = StreamItem(
        name = "🍿 4K • 🎆 HDR10+ • ♻️ Repack",
        description = "🎬 Dune Part Two (2024) \n📀 WEB-DL ⚙️ HEVC ⏱️ 2h 46m \n🎶 DD+ | Atmos 🔊 5.1 🗣️ 🇬🇧 / 🇮🇹 💬 🇬🇧 \n" +
            "💾 24.8 GB 📊 19.9 Mbps 🌱 58 \n🏷️ FLUX 📡 1337x 🎭 AMZN \n❌ Not Ready (TB) 🧩 MediaFusion \n",
        addonName = "AIOStreams",
        addonId = "aio",
    )
    val severance = StreamItem(
        name = "🍿 4K • 🌈 DV • 🖍️ 10bit",
        description = "🎬 Severance (2022) 🍂 S02 📼 E10 \n📀 WEB-DL ⚙️ HEVC ⏱️ 1h 16m \n🎶 DD+ | Atmos 🔊 5.1 🗣️ 🇬🇧 \n" +
            "💾 9.6 GB 📊 16.8 Mbps 🕰️ 3d \n🏷️ NTb 📡 NZBgeek 🎭 ATVP \n☁️ Usenet 🧩 Newznab \n",
        addonName = "AIOStreams",
        addonId = "aio",
    )
    val torrentio = StreamItem(
        name = "Torrentio\n4k DV | HDR",
        description = "Oppenheimer.2023.2160p.UHD.BluRay.REMUX.DV.HDR.HEVC.DTS-HD.MA.5.1-WiLDCAT\n👤 211 💾 71.3 GB ⚙️ ThePirateBay\nMulti Audio / 🇬🇧 / 🇫🇷",
        behaviorHints = StreamBehaviorHints(
            filename = "Oppenheimer.2023.2160p.UHD.BluRay.REMUX.DV.HDR.HEVC.DTS-HD.MA.5.1-WiLDCAT.mkv",
            videoSize = 76_557_000_000L,
        ),
        addonName = "Torrentio",
        addonId = "torrentio",
    )
}

class StreamCardFieldsTest {
    private fun read(stream: StreamItem, kind: StreamCardFormatterKind = StreamCardFormatterKind.NUVIODV_STANDARD) =
        StreamCardFieldsReader.read(stream, kind)

    @Test
    fun `reads the formatter lines of a movie`() {
        val f = read(CardFixtures.lotr)
        assertEquals("The Lord Of The Rings The Fellowship Of The Ring (2001)", f.title)
        assertEquals("4K", f.resolution)
        assertEquals(listOf("DV", "10bit", "Extended"), f.nameTags)
        assertEquals("BluRay REMUX", f.quality)
        assertEquals("HEVC", f.encode)
        assertEquals("3h 48m", f.duration)
        assertEquals(listOf("TrueHD", "Atmos"), f.audio)
        assertEquals(listOf("7.1"), f.channels)
        assertEquals(listOf("🇬🇧", "🇪🇸", "🇫🇷", "🇩🇪"), f.audioLangs)
        assertEquals(listOf("🇬🇧", "🇪🇸"), f.subLangs)
        assertEquals("92.4 GB", f.size)
        assertEquals("54.1 Mbps", f.bitrate)
        assertEquals("FraMeSToR", f.group)
        assertEquals("TorrentGalaxy", f.indexer)
        assertEquals(true, f.ready)
        assertEquals("TB", f.service)
        assertEquals("Torrentio", f.innerAddon)
        assertEquals("MKV", f.container)
    }

    @Test
    fun `reads season, folder size and network of an episode`() {
        val f = read(CardFixtures.got)
        assertEquals("Game Of Thrones (2011)", f.title)
        assertEquals("S01 · E01", f.seasonEpisode)
        assertEquals("1080p", f.resolution)
        assertEquals("21.4 GB", f.folderSize)
        assertEquals("HMAX", f.network)
        assertEquals("Knaben", f.indexer)
    }

    @Test
    fun `reads not ready with its service`() {
        val f = read(CardFixtures.dune)
        assertEquals(false, f.ready)
        assertEquals("TB", f.service)
        assertEquals("58", f.seeders)
        assertEquals(listOf("HDR10+", "Repack"), f.nameTags)
    }

    @Test
    fun `reads the usenet stream type and keeps age off the visual tags`() {
        val f = read(CardFixtures.severance)
        assertEquals("Usenet", f.type)
        assertEquals("3d", f.age)
        assertEquals(listOf("DV", "10bit"), f.nameTags)
    }

    @Test
    fun `a dotted run of video and audio tags is not a release group`() {
        fun group(tag: String) = read(CardFixtures.dune.copy(description = CardFixtures.dune.description!!.replace("🏷️ FLUX", "🏷️ $tag"))).group
        assertNull(group("dl.dual.ddp5.1.atmos"))
        assertNull(group("dl.hdr.h.265.master5.mkv"))
        assertEquals("YTS.MX", group("YTS.MX"))
        assertEquals("D-Z0N3", group("D-Z0N3"))
    }

    @Test
    fun `reads a plain torrentio stream`() {
        val f = read(CardFixtures.torrentio)
        assertEquals("4K", f.resolution)
        assertEquals("BluRay REMUX", f.quality)
        assertEquals("211", f.seeders)
        assertEquals("ThePirateBay", f.indexer)
        assertEquals(listOf("Multi", "🇬🇧", "🇫🇷"), f.audioLangs)
        assertEquals("71.3 GB", f.size)
        assertEquals("WiLDCAT", f.group)
        assertEquals(listOf("DV", "HDR"), f.nameTags)
        assertNull(f.innerAddon)
    }

    @Test
    fun `nuvio debrid formatted stream uses facts and cache status`() {
        val stream = StreamItem(
            name = "4K RD Instant",
            description = "Movie.2020.2160p.WEB-DL.DV.HEVC-GRP.mkv",
            addonName = "Torrentio",
            addonId = "torrentio",
            debridCacheStatus = StreamDebridCacheStatus(
                providerId = DebridProviders.REAL_DEBRID_ID,
                providerName = "Real-Debrid",
                state = StreamDebridCacheState.CACHED,
            ),
        )
        val f = read(stream)
        assertEquals("4K", f.resolution)
        assertEquals("WEB-DL", f.quality)
        assertEquals(true, f.ready)
        assertEquals("RD", f.service)
    }

    @Test
    fun `none formatter ignores the description markers`() {
        val f = read(CardFixtures.dune, StreamCardFormatterKind.NONE)
        assertNull(f.seeders)
        assertNull(f.indexer)
        assertNull(f.ready)
        assertTrue(f.resolution == "4K")
    }
}

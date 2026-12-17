package com.nuvio.app.features.player

import com.nuvio.app.features.streams.StreamBadge
import kotlin.test.Test
import kotlin.test.assertEquals

class PlayerBadgeOrderTest {
    private fun badge(name: String, group: String) = StreamBadge(name = name, imageURL = "https://example.com/$name.png", group = group)

    @Test
    fun playerShowsMediaFactsVideoThenAudioAndLeavesSourceBadgesOut() {
        val matched = listOf(
            badge("Cached", "debrid & delivery 1"),
            badge("EN", "languages 2"),
            badge("Atmos", "audio 3"),
            badge("REMUX", "media source 4"),
            badge("HEVC", "video codec 5"),
            badge("4K", "resolution 6"),
            badge("DV", "hdr 7"),
            badge("7.1", "audio channels 8"),
            badge("Usenet", "delivery 9"),
            badge("NF", "streaming service 10"),
            badge("MKV", "container 11"),
            badge("IMAX", "edition 12"),
        )
        val shown = orderPlayerBadges(matched)
        assertEquals(listOf("4K", "DV", "REMUX", "HEVC", "IMAX", "Atmos", "7.1", "EN"), shown.map { it.name })
        assertEquals(
            listOf("video", "video", "video", "video", "video", "audio", "audio", "audio"),
            shown.map { playerBadgeSection(it) },
        )
    }

    @Test
    fun audioCodecGroupIsAudioNotVideo() {
        val shown = orderPlayerBadges(
            listOf(
                badge("AAC", "Audio codec 1"),
                badge("IMAX", "edition 2"),
                badge("HEVC", "Video codec 3"),
            ),
        )
        assertEquals(listOf("HEVC", "IMAX", "AAC"), shown.map { it.name })
        assertEquals(listOf("video", "video", "audio"), shown.map { playerBadgeSection(it) })
    }
}

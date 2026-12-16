package com.nuvio.app.features.streams

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StreamBadgeSlotsTest {
    private fun pack(url: String, name: String = "") = StreamBadgeImport(
        sourceUrl = url,
        displayName = name,
        filters = listOf(StreamBadgeFilter(id = "1", name = "4K", pattern = "2160p")),
    )

    private val a = pack("https://x/a.json", "Glass")
    private val b = pack("https://x/b.json", "Neon")
    private val c = pack("https://x/c.json", "Gold")

    @Test
    fun `choosing a stream list pack makes it active and keeps the player's own pack`() {
        val slots = StreamBadgeSlots(StreamBadgeRules(), playerSource = "", showInPlayer = false)
            .withListPack(a)
            .withPlayerPack(b)
            .withListPack(c)

        assertEquals("https://x/c.json", slots.listImport?.sourceUrl)
        assertEquals("https://x/b.json", slots.playerOwnImport?.sourceUrl)
        assertEquals(PlayerBadgeMode.OWN_PACK, slots.playerMode)
        assertEquals(setOf("https://x/b.json", "https://x/c.json"), slots.rules.imports.map { it.sourceUrl }.toSet())
    }

    @Test
    fun `at most two packs are kept and an unused one is dropped`() {
        val slots = StreamBadgeSlots(StreamBadgeRules(), "", false)
            .withListPack(a)
            .withPlayerPack(b)
            .withPlayerSameAsList()

        assertEquals(listOf("https://x/a.json"), slots.rules.imports.map { it.sourceUrl })
        assertEquals(PlayerBadgeMode.SAME_AS_LIST, slots.playerMode)
        assertEquals("", slots.playerSource)
    }

    @Test
    fun `player off hides player badges and drops the player's own pack`() {
        val slots = StreamBadgeSlots(StreamBadgeRules(), "", false)
            .withListPack(a)
            .withPlayerPack(b)
            .withPlayerOff()

        assertEquals(PlayerBadgeMode.OFF, slots.playerMode)
        assertFalse(slots.showInPlayer)
        assertEquals(listOf("https://x/a.json"), slots.rules.imports.map { it.sourceUrl })
    }

    @Test
    fun `choosing the stream list pack for the player means same as list`() {
        val slots = StreamBadgeSlots(StreamBadgeRules(), "", false).withListPack(a).withPlayerPack(a)

        assertEquals(PlayerBadgeMode.SAME_AS_LIST, slots.playerMode)
        assertTrue(slots.showInPlayer)
        assertEquals(1, slots.rules.imports.size)
    }

    @Test
    fun `promoting the player's pack to the stream list makes the player follow the list`() {
        val slots = StreamBadgeSlots(StreamBadgeRules(), "", false)
            .withListPack(a)
            .withPlayerPack(b)
            .withListPack(b)

        assertEquals("https://x/b.json", slots.listImport?.sourceUrl)
        assertEquals(PlayerBadgeMode.SAME_AS_LIST, slots.playerMode)
        assertEquals(listOf("https://x/b.json"), slots.rules.imports.map { it.sourceUrl })
    }

    @Test
    fun `a player pack chosen before any list pack becomes the list pack too`() {
        val slots = StreamBadgeSlots(StreamBadgeRules(), "", false).withPlayerPack(b)

        assertEquals("https://x/b.json", slots.listImport?.sourceUrl)
        assertEquals(PlayerBadgeMode.SAME_AS_LIST, slots.playerMode)
    }

    @Test
    fun `removing the stream list pack clears both slots`() {
        val slots = StreamBadgeSlots(StreamBadgeRules(), "", false)
            .withListPack(a)
            .withPlayerPack(b)
            .withoutListPack()

        assertNull(slots.listImport)
        assertEquals(PlayerBadgeMode.OFF, slots.playerMode)
        assertTrue(slots.rules.imports.isEmpty())
    }

    @Test
    fun `stored setups with three packs keep the active and the player's pack`() {
        val stored = StreamBadgeRules(
            imports = listOf(a.copy(isActive = false), b.copy(isActive = false), c.copy(isActive = true)),
        )
        val slots = StreamBadgeSlots(stored, playerSource = "https://x/b.json", showInPlayer = true).pruned()

        assertEquals("https://x/c.json", slots.listImport?.sourceUrl)
        assertEquals("https://x/b.json", slots.playerOwnImport?.sourceUrl)
        assertEquals(setOf("https://x/b.json", "https://x/c.json"), slots.rules.imports.map { it.sourceUrl }.toSet())
    }

    @Test
    fun `a stored player source that no longer exists falls back to same as list`() {
        val slots = StreamBadgeSlots(StreamBadgeRules(imports = listOf(a)), "https://x/gone.json", true).pruned()

        assertEquals("", slots.playerSource)
        assertEquals(PlayerBadgeMode.SAME_AS_LIST, slots.playerMode)
    }

    @Test
    fun `normalizing past the limit keeps the active pack`() {
        val rules = StreamBadgeRules(imports = listOf(a.copy(isActive = false), b.copy(isActive = false), c)).normalized()

        assertEquals(STREAM_BADGE_IMPORT_LIMIT, rules.imports.size)
        assertEquals("https://x/c.json", rules.activeImport?.sourceUrl)
    }

    @Test
    fun `stored and migrated packs keep every pack`() {
        val rules = StreamBadgeRules(imports = listOf(a.copy(isActive = false), b.copy(isActive = false), c)).normalized(limit = Int.MAX_VALUE)

        assertEquals(3, rules.imports.size)
        assertEquals("https://x/c.json", rules.activeImport?.sourceUrl)
    }

    @Test
    fun `pack labels prefer the catalog name and fall back to the URL file`() {
        assertEquals("Glass", a.label)
        assertEquals("FR-Badges/badges", pack("https://raw.githubusercontent.com/farizmohd70/FR-Badges/main/badges.json").label)
        assertEquals("xperience-app.com/7e2dd228", pack("https://xperience-app.com/badges/7e2dd228.json").label)
    }

    @Test
    fun `choosing the pack a slot already shows keeps every stored pack`() {
        val stored = StreamBadgeSlots(StreamBadgeRules(imports = listOf(a.copy(isActive = true), b, c)), "", true)
        val refreshedA = a.copy(filters = a.filters + StreamBadgeFilter(id = "2", name = "HDR", pattern = "hdr"))

        val samePlayer = stored.withPlayerPack(refreshedA)
        val sameList = stored.withListPack(refreshedA)

        listOf(samePlayer, sameList).forEach { slots ->
            assertEquals(listOf("https://x/a.json", "https://x/b.json", "https://x/c.json"), slots.rules.imports.map { it.sourceUrl })
            assertEquals(2, slots.listImport?.filters?.size)
            assertEquals(PlayerBadgeMode.SAME_AS_LIST, slots.playerMode)
        }
    }
}

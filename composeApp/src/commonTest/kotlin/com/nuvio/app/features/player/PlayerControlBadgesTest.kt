package com.nuvio.app.features.player

import com.nuvio.app.features.streams.BadgeTemplates
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlayerControlBadgesTest {
    private val pack = BadgeTemplates.parsePack(
        """
        {"font":"anton","capRatio":0.75,"slots":{
          "AUDIO":{"kind":"plate","h":96,"bigTop":40,"bigH":30,"bigColor":"#f0f0f0","left":"a.l.png","mid":"a.m.png",
                   "right":"a.r.png","leftW":12,"rightW":6,"textX":24,"textR":48}}}
        """.trimIndent(),
        base = "https://example.test/t/",
    )

    @Test
    fun `a label the pack has no badge for gets the card's template chip measured for the native rows`() {
        val look = pack.playerLook("Big file", null)!!
        assertEquals("BIG FILE", look.text)
        assertEquals("anton", look.font)
        assertEquals("#f0f0f0", look.color)
        assertTrue(look.plate)
        assertEquals("https://example.test/t/a.m.png", look.mid)
        // 16 px rows: the 96 px source badge scales by 1/6.
        assertEquals(2f, look.leftWidth)
        assertEquals(1f, look.rightWidth)
        assertEquals(4f, look.textStart)
        assertEquals(5f, look.capHeight)
        assertEquals(5f / 0.75f, look.fontSize)
    }

    @Test
    fun `a font the app does not bundle falls back to the default lettering`() {
        val unknown = pack.copy(font = "comic_sans")
        assertEquals("", unknown.playerLook("DD+", null)!!.font)
    }
}

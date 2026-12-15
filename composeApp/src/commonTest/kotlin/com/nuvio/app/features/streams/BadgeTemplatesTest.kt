package com.nuvio.app.features.streams

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BadgeTemplatesTest {
    private val pack = """
        {"pack":"master-master-clapperboard","font":"anton","capRatio":0.72,
         "slots":{
          "AUDIO":{"kind":"plate","h":96,"bigTop":40,"bigH":30,"bigColor":"#f0f0f0",
                   "left":"master-master-clapperboard/AUDIO.left.png","mid":"master-master-clapperboard/AUDIO.mid.png",
                   "right":"master-master-clapperboard/AUDIO.right.png","leftW":12,"rightW":10,"textX":6,"textR":8},
          "LANG":{"kind":"text","h":40,"bigTop":8,"bigH":24,"bigColor":"#ffcc00"},
          "NOPE":{"kind":"plate","h":10,"bigTop":1,"bigH":5,"bigColor":"#fff"}
         },
         "extra":"ignored"}
    """.trimIndent()

    @Test
    fun `a pack template is read with its slots and image urls resolved against the template base`() {
        val t = BadgeTemplates.parsePack(pack, base = "https://example.test/t/")
        assertEquals("anton", t.font)
        val audio = t.slot(StreamBadgeSlot.AUDIO)!!
        assertTrue(audio.isPlate)
        assertEquals("https://example.test/t/master-master-clapperboard/AUDIO.left.png", audio.left)
        assertEquals(0xFFF0F0F0, audio.bigColorArgb)
        assertEquals(0xFFFFCC00, t.slot(StreamBadgeSlot.LANG)!!.bigColorArgb)
        assertNull(t.slot(StreamBadgeSlot.CODEC))
    }

    @Test
    fun `a patterned plate's long strip is read with its shape, and a plate without one has none`() {
        val withStrip = pack.replace(
            "\"textX\":6,\"textR\":8}",
            "\"textX\":6,\"textR\":8,\"strip\":\"master-master-clapperboard/AUDIO-s.png\",\"stripW\":1920,\"stripH\":90}",
        )
        val audio = BadgeTemplates.parsePack(withStrip, base = "https://example.test/t/").slot(StreamBadgeSlot.AUDIO)!!
        assertEquals("https://example.test/t/master-master-clapperboard/AUDIO-s.png", audio.strip)
        assertEquals(1920f / 90f, audio.stripAspect)
        val plain = BadgeTemplates.parsePack(pack, base = "").slot(StreamBadgeSlot.AUDIO)!!
        assertNull(plain.strip)
        assertNull(plain.stripAspect)
    }

    @Test
    fun `a strip's period is scaled to the drawn height, and a plate without one has none`() {
        val withStrip = pack.replace(
            "\"textX\":6,\"textR\":8}",
            "\"textX\":6,\"textR\":8,\"strip\":\"s.png\",\"stripW\":1920,\"stripH\":96,\"stripPeriod\":20}",
        )
        val audio = BadgeTemplates.parsePack(withStrip, base = "").slot(StreamBadgeSlot.AUDIO)!!
        // 24dp for 96px: a quarter
        assertEquals(5f, audio.metrics(imageHeightDp = 24f, capRatio = 0.72f).stripPeriodDp)
        val plain = BadgeTemplates.parsePack(pack, base = "").slot(StreamBadgeSlot.AUDIO)!!
        assertNull(plain.metrics(imageHeightDp = 24f, capRatio = 0.72f).stripPeriodDp)
    }

    @Test
    fun `the middle of a striped chip is widened to whole periods so the stripes meet the right edge`() {
        assertEquals(50, wholePeriods(widthPx = 41, periodPx = 10f))
        assertEquals(40, wholePeriods(widthPx = 40, periodPx = 10f))
        // a fractional period rounds the total, never the period, so the phase error stays under a pixel
        assertEquals(32, wholePeriods(widthPx = 30, periodPx = 10.8f))
        assertEquals(11, wholePeriods(widthPx = 0, periodPx = 10.8f))
    }

    @Test
    fun `a plate slot without its images is not used`() {
        val t = BadgeTemplates.parsePack(pack, base = "https://example.test/t/")
        assertEquals(setOf(StreamBadgeSlot.AUDIO, StreamBadgeSlot.LANG), t.slots.keys)
    }

    @Test
    fun `a slot the pack has no template for takes the pack's general look`() {
        val t = BadgeTemplates.parsePack(pack, base = "")
        assertEquals(t.slot(StreamBadgeSlot.AUDIO), t.lookFor(StreamBadgeSlot.FLAGS))
        // a label with no slot at all (release group, inner addon, service)
        assertEquals(t.slot(StreamBadgeSlot.AUDIO), t.lookFor(null))
        assertEquals(t.slot(StreamBadgeSlot.LANG), t.lookFor(StreamBadgeSlot.LANG))
    }

    @Test
    fun `the index maps a pack url to its template file`() {
        val index = BadgeTemplates.parseIndex("""{"packs":{"https://x.test/a.json":"a.json"}}""")
        assertEquals("a.json", index["https://x.test/a.json"])
        assertNull(index["https://x.test/b.json"])
    }

    @Test
    fun `metrics scale the source pixels to the drawn height`() {
        val t = BadgeTemplates.parsePack(pack, base = "")
        val m = t.slot(StreamBadgeSlot.AUDIO)!!.metrics(imageHeightDp = 24f, capRatio = t.capRatio)
        // 24dp for 96px: a quarter
        assertEquals(3f, m.leftDp)
        assertEquals(2.5f, m.rightDp)
        assertEquals(1.5f, m.textStartDp)
        assertEquals(2f, m.textEndDp)
        assertEquals(10f, m.capTopDp)
        assertEquals(7.5f, m.capHeightDp)
        // the font size whose cap height is 7.5dp
        assertEquals(7.5f / 0.72f, m.fontSizeDp, 0.001f)
    }
}

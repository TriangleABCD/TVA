package com.tva.engine.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SrtParserTest {

    @Test
    fun `parse handles SRT and WebVTT with HTML tags and binary-searches active cue`() {
        val raw = """
            WEBVTT

            00:00:01.000 --> 00:00:04.500
            <i>I'm going to have to science the shit out of this.</i>

            00:00:10.000 --> 00:00:14.000
            Let's grow potatoes on Mars.
        """.trimIndent()

        val cues = SrtParser.parse(raw)
        assertEquals(2, cues.size)
        assertEquals(1_000L, cues[0].startMs)
        assertEquals(4_500L, cues[0].endMs)
        assertEquals("I'm going to have to science the shit out of this.", cues[0].text)

        assertEquals(1, SrtParser.findActiveCue(cues, 2_500L)?.index)
        assertNull(SrtParser.findActiveCue(cues, 7_000L))
        assertEquals(2, SrtParser.findActiveCue(cues, 12_000L)?.index)

        val bilingual = cues.map { it.copy(translatedText = "我得用科学搞定这件事。") }
        val srt = SrtParser.toSrt(bilingual, bilingual = true)
        assertTrue(srt.contains("00:00:01,000 --> 00:00:04,500"))
        assertTrue(srt.contains("我得用科学搞定这件事。"))
        assertTrue(srt.contains("Let's grow potatoes on Mars."))
    }
}

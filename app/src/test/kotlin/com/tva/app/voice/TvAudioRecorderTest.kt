package com.tva.app.voice

import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class TvAudioRecorderTest {

    @Test
    fun `encodePcm16ToWav writes valid 44-byte RIFF WAVE header and preserves PCM payload`() {
        val pcm = ByteArray(320) { (it % 127).toByte() }
        val wav = TvAudioRecorder.encodePcm16ToWav(pcm, sampleRate = 16_000, channels = 1)

        assertEquals(44 + pcm.size, wav.size)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
        assertEquals("fmt ", String(wav, 12, 4, Charsets.US_ASCII))
        assertEquals("data", String(wav, 36, 4, Charsets.US_ASCII))

        val buf = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(36 + pcm.size, buf.getInt(4)) // ChunkSize
        assertEquals(16, buf.getInt(16)) // Subchunk1Size (PCM)
        assertEquals(1.toShort(), buf.getShort(20)) // AudioFormat (PCM = 1)
        assertEquals(1.toShort(), buf.getShort(22)) // NumChannels
        assertEquals(16_000, buf.getInt(24)) // SampleRate
        assertEquals(32_000, buf.getInt(28)) // ByteRate (16000 * 1 * 16 / 8)
        assertEquals(2.toShort(), buf.getShort(32)) // BlockAlign
        assertEquals(16.toShort(), buf.getShort(34)) // BitsPerSample
        assertEquals(pcm.size, buf.getInt(40)) // Subchunk2Size

        for (i in pcm.indices) {
            assertEquals(pcm[i], wav[44 + i])
        }
    }
}

package com.tva.engine.playback

import com.tva.core.model.SubtitleCue
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PlaybackProbeAndTimelineSyncTest {

    private lateinit var server: MockWebServer
    private lateinit var probe: PlaybackProbe
    private val syncManager = TimelineSyncManager()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        probe = PlaybackProbe(OkHttpClient())
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `probeL1 verifies m3u8 playlist and resolves first media segment`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/vnd.apple.mpegurl")
                .setBody(
                    """
                    #EXTM3U
                    #EXT-X-VERSION:3
                    #EXTINF:6.0,
                    seg001.ts
                    """.trimIndent(),
                ),
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .addHeader("Content-Type", "video/mp2t")
                .setBody("FAKE_TS_BYTES"),
        )

        val result = probe.probeL1(server.url("/vod/index.m3u8").toString())
        assertTrue(result.playable)
        assertTrue(result.isHls)
        assertTrue(result.resolvedSegmentUrl.endsWith("/vod/seg001.ts"))
    }

    @Test
    fun `probeL1 fails when m3u8 segment returns 404`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("#EXTM3U\n#EXTINF:5.0,\ndead.ts\n"),
        )
        server.enqueue(MockResponse().setResponseCode(404))

        val result = probe.probeL1(server.url("/dead/index.m3u8").toString())
        assertFalse(result.playable)
        assertEquals(404, result.httpCode)
    }

    @Test
    fun `extractSpoilerFreeWindow never leaks cues after currentPositionMs`() {
        val cues = listOf(
            SubtitleCue(1, 10_000, 14_000, "我们先检查一下时间线"),
            SubtitleCue(2, 50_000, 55_000, "刚才进门的是莫比乌斯"),
            SubtitleCue(3, 61_000, 65_000, "剧透：其实幕后黑手是康！"),
        )

        val safe = syncManager.extractSpoilerFreeWindow(cues, positionMs = 60_000, lookbackMs = 60_000)
        assertEquals(2, safe.size)
        assertTrue(safe.none { it.text.contains("剧透") })
    }

    @Test
    fun `estimateSubtitleOffsetMs detects intro duration difference between sources`() {
        val sourceCues = listOf(
            SubtitleCue(1, 100_000, 104_000, "为了神圣时间线，我们必须立刻行动"),
        )
        val targetCues = listOf(
            SubtitleCue(1, 132_000, 136_000, "为了神圣时间线，我们必须立刻行动！"),
        )

        val delta = syncManager.estimateSubtitleOffsetMs(
            sourceCues = sourceCues,
            targetCues = targetCues,
            currentPositionMs = 105_000,
        )
        assertEquals(32_000L, delta)
    }
}

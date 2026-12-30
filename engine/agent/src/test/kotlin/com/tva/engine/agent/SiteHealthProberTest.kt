package com.tva.engine.agent

import com.tva.core.model.SiteConfig
import com.tva.core.model.TvBoxConfig
import com.tva.engine.playback.PlaybackProbe
import com.tva.engine.tvbox.CmsSiteClient
import com.tva.engine.tvbox.SourcePruner
import com.tva.engine.tvbox.TvBoxConfigParser
import com.tva.engine.tvbox.TvBoxSourceManager
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SiteHealthProberTest {

    private lateinit var server: MockWebServer
    private lateinit var prober: SiteHealthProber

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val okHttp = OkHttpClient()
        val pruner = SourcePruner()
        val cmsClient = CmsSiteClient(okHttp, pruner)
        val sourceManager = TvBoxSourceManager(okHttp, TvBoxConfigParser(), cmsClient)
        prober = SiteHealthProber(sourceManager, PlaybackProbe(okHttp), pruner)
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `auditConfig probes real HLS streams, ranks healthy site first, and prunes dead or gambling sites`() = runTest {
        val goodM3u8 = server.url("/stream/good.m3u8").toString()
        val deadM3u8 = server.url("/stream/dead.m3u8").toString()

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/good_api") && path.contains("ac=list") ->
                        MockResponse().setBody("""{"code":1,"class":[{"type_id":1,"type_name":"电影"}]}""")

                    path.startsWith("/good_api") && path.contains("ids=1") ->
                        MockResponse().setBody(
                            """{"code":1,"list":[{"vod_id":1,"vod_name":"测试片","vod_play_from":"4K蓝光","vod_play_url":"HD${'$'}$goodM3u8"}]}""",
                        )

                    path.startsWith("/good_api") ->
                        MockResponse().setBody("""{"code":1,"list":[{"vod_id":1,"vod_name":"测试片"}]}""")

                    path == "/stream/good.m3u8" ->
                        MockResponse()
                            .addHeader("Content-Type", "application/vnd.apple.mpegurl")
                            .setBody("#EXTM3U\n#EXTINF:5.0,\nchunk0.ts\n")

                    path == "/stream/chunk0.ts" ->
                        MockResponse().setResponseCode(206).setBody("TS_DATA")

                    path.startsWith("/dead_api") && path.contains("ids=2") ->
                        MockResponse().setBody(
                            """{"code":1,"list":[{"vod_id":2,"vod_name":"死链片","vod_play_from":"线路1","vod_play_url":"HD${'$'}$deadM3u8"}]}""",
                        )

                    path.startsWith("/dead_api") ->
                        MockResponse().setResponseCode(500)

                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val config = TvBoxConfig(
            sites = listOf(
                SiteConfig("spam", "澳门葡京影院", 1, server.url("/good_api").toString()),
                SiteConfig("dead", "已失效站点", 1, server.url("/dead_api").toString()),
                SiteConfig("good", "高速蓝光站", 1, server.url("/good_api").toString()),
            ),
        )

        val outcome = prober.auditConfig(config)
        assertEquals(1, outcome.healthyCount)
        assertEquals(2, outcome.prunedCount)
        assertEquals("good", outcome.prunedConfig.sites.single().key)
        assertTrue(outcome.avgHealthScore >= 75f)
    }
}

package com.tva.engine.agent

import com.tva.core.database.dao.LivePlaylistDao
import com.tva.core.database.dao.QuickJsSpiderDao
import com.tva.core.database.dao.SiteHealthDao
import com.tva.core.database.dao.TimelineSnapshotDao
import com.tva.core.database.dao.WatchHistoryDao
import com.tva.core.database.entity.LivePlaylistEntity
import com.tva.core.database.entity.QuickJsSpiderEntity
import com.tva.core.database.entity.SiteHealthEntity
import com.tva.core.database.entity.TimelineSnapshotEntity
import com.tva.core.database.entity.WatchHistoryEntity
import com.tva.core.model.LiveChannel
import com.tva.core.model.LiveChannelLine
import com.tva.core.model.LlmConfig
import com.tva.engine.playback.PlaybackProbe
import com.tva.engine.tvbox.CmsSiteClient
import com.tva.engine.tvbox.DomSanitizer
import com.tva.engine.tvbox.EpgClient
import com.tva.engine.tvbox.IptvPlaylistParser
import com.tva.engine.tvbox.QuickJsSpiderAssertionReport
import com.tva.engine.tvbox.QuickJsSpiderEngine
import com.tva.engine.tvbox.QuickJsSpiderRunner
import com.tva.engine.tvbox.SourcePruner
import com.tva.engine.tvbox.TvBoxConfigParser
import com.tva.engine.tvbox.TvBoxSourceManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class M3LiveAndSpiderSelfHealTest {

    private lateinit var server: MockWebServer
    private lateinit var okHttp: OkHttpClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        okHttp = OkHttpClient()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `LiveTvManager prunes dead lines and dead channels while keeping fastest reachable lines`() = runTest {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/alive.m3u8" -> MockResponse()
                    .setResponseCode(200)
                    .addHeader("Content-Type", "application/vnd.apple.mpegurl")
                    .setBody("#EXTM3U\n#EXTINF:6,\n/seg.ts\n")
                "/seg.ts" -> MockResponse().setResponseCode(200).setBody("TSDATA")
                else -> MockResponse().setResponseCode(404).setBody("Not Found")
            }
        }

        val probe = PlaybackProbe(okHttp)
        val liveDao = InMemoryLivePlaylistDao()
        val parser = TvBoxConfigParser()
        val cms = CmsSiteClient(okHttp, SourcePruner())
        val sourceMgr = TvBoxSourceManager(okHttp, parser, cms)
        val timelineMgr = SacredTimelineManager(
            snapshotDao = DummySnapshotDao(),
            siteHealthDao = DummySiteHealthDao(),
            watchHistoryDao = DummyWatchHistoryDao(),
            sourceManager = sourceMgr,
            healthProber = SiteHealthProber(sourceMgr, probe, SourcePruner()),
        )
        val liveManager = LiveTvManager(
            livePlaylistDao = liveDao,
            sourceManager = sourceMgr,
            timelineManager = timelineMgr,
            playlistParser = IptvPlaylistParser(),
            epgClient = EpgClient(okHttp),
            playbackProbe = probe,
            llmClient = OpenAiCompatibleClient(okHttp),
        )

        val channels = listOf(
            LiveChannel(
                id = "cctv1",
                name = "CCTV-1",
                groupName = "央视频道",
                lines = listOf(
                    LiveChannelLine(url = server.url("/dead.m3u8").toString(), label = "线路1(死链)"),
                    LiveChannelLine(url = server.url("/alive.m3u8").toString(), label = "线路2(可用)"),
                ),
            ),
            LiveChannel(
                id = "dead_tv",
                name = "失效频道",
                groupName = "综合频道",
                lines = listOf(
                    LiveChannelLine(url = server.url("/gone.m3u8").toString(), label = "线路1"),
                ),
            ),
        )

        val (cleaned, prunedLines) = liveManager.probeAndCleanChannelList(channels)
        assertEquals(1, cleaned.size)
        assertEquals("CCTV-1", cleaned[0].name)
        assertEquals(1, cleaned[0].lines.size)
        assertTrue(cleaned[0].lines[0].url.endsWith("/alive.m3u8"))
        assertEquals(2, prunedLines)
    }

    @Test
    fun `QuickJsSpiderSelfHealWorkflow retries on assertion failure saves on 3-pass and supports rollback`() = runTest {
        var llmCalls = 0
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path?.contains("/chat/completions") == true) {
                    llmCalls++
                    val code = if (llmCalls == 1) {
                        "```javascript\nfunction homeContent(){ return {list:[]}; }\n```"
                    } else {
                        "```javascript\n// FIXED_V2\nfunction homeContent(){ return {list:[{vod_id:'1',vod_name:'A'}]}; }\nfunction searchContent(k){ return {list:[{vod_id:'1',vod_name:k}]}; }\nfunction detailContent(id){ return {list:[{vod_id:id,vod_play_from:'主线',vod_play_url:'正片\$https://cdn.example/1.m3u8'}]}; }\nfunction playerContent(f,id){ return {url:id}; }\n```"
                    }
                    val escaped = code.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")
                    return MockResponse()
                        .setResponseCode(200)
                        .addHeader("Content-Type", "application/json")
                        .setBody("""{"choices":[{"message":{"role":"assistant","content":"$escaped"}}]}""")
                }
                return MockResponse().setResponseCode(404)
            }
        }

        val spiderDao = InMemoryQuickJsSpiderDao()
        val oldScript = "// OLD_BROKEN_SCRIPT\nfunction homeContent(){ return {}; }"
        spiderDao.upsert(
            QuickJsSpiderEntity(
                siteKey = "demo_site",
                version = 1,
                scriptCode = oldScript,
                previousScriptCode = null,
                updatedAtEpochMs = 1L,
                lastHealNote = "初始脚本",
            ),
        )

        val scriptedRunner = object : QuickJsSpiderRunner {
            override suspend fun runSelfHealAssertions(
                siteKey: String,
                allowedDomain: String,
                scriptCode: String,
                testKeyword: String,
            ): QuickJsSpiderAssertionReport {
                return if (scriptCode.contains("FIXED_V2")) {
                    QuickJsSpiderAssertionReport(
                        homePassed = true,
                        searchPassed = true,
                        playUrlPassed = true,
                        samplePlayUrl = "https://cdn.example/1.m3u8",
                    )
                } else {
                    QuickJsSpiderAssertionReport(
                        homePassed = false,
                        searchPassed = false,
                        playUrlPassed = false,
                        errorDetail = "homeContent 返回空列表",
                    )
                }
            }
        }

        val workflow = QuickJsSpiderSelfHealWorkflow(
            spiderDao = spiderDao,
            domSanitizer = DomSanitizer(okHttp),
            spiderEngine = QuickJsSpiderEngine(okHttp),
            playbackProbe = PlaybackProbe(okHttp),
            llmClient = OpenAiCompatibleClient(okHttp),
        )

        val cfg = LlmConfig(
            baseUrl = server.url("/v1").toString().trimEnd('/'),
            apiKey = "sk-test-smart",
            fastModel = "fast-m",
            smartModel = "smart-m",
        )

        val healRes = workflow.selfHeal(
            config = cfg,
            siteKey = "demo_site",
            targetUrl = "https://example.com/",
            allowedDomain = "example.com",
            fallbackRawHtml = "<html><body><div class='card'><a href='/v/1'>流浪地球2</a></div></body></html>",
            runnerOverride = scriptedRunner,
            verifyPlayUrlWithProbe = false,
        )

        assertTrue(healRes.success)
        assertEquals(2, healRes.newVersion)
        assertEquals(2, llmCalls) // Attempt 1 failed -> Attempt 2 succeeded!
        assertTrue(healRes.diffText.contains("- // OLD_BROKEN_SCRIPT"))
        assertTrue(healRes.diffText.contains("+ // FIXED_V2"))

        // 24h cooldown blocks immediate unforced repeat heal
        val cooldownRes = workflow.selfHeal(
            config = cfg,
            siteKey = "demo_site",
            targetUrl = "https://example.com/",
            allowedDomain = "example.com",
            fallbackRawHtml = "<html><body></body></html>",
            runnerOverride = scriptedRunner,
            forceRun = false,
        )
        assertFalse(cooldownRes.success)
        assertTrue(cooldownRes.summary.contains("24 小时"))

        // Rollback restores previous script version cleanly
        val rolled = workflow.rollbackSpider("demo_site").getOrNull()
        assertNotNull(rolled)
        assertEquals(oldScript, rolled?.scriptCode)
        assertEquals(3, rolled?.version)
    }

    @Test
    fun `QuickJsSpiderSelfHealWorkflow discards patch when assertions fail on all attempts`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"choices":[{"message":{"role":"assistant","content":"function homeContent(){return {};}"}}]}"""),
        )
        val spiderDao = InMemoryQuickJsSpiderDao()
        val original = "// ORIGINAL_SAFE"
        spiderDao.upsert(QuickJsSpiderEntity("s1", 1, original, null, 1L, "ok"))

        val alwaysFailRunner = object : QuickJsSpiderRunner {
            override suspend fun runSelfHealAssertions(
                siteKey: String,
                allowedDomain: String,
                scriptCode: String,
                testKeyword: String,
            ) = QuickJsSpiderAssertionReport(false, false, false, errorDetail = "全部断言失败")
        }

        val workflow = QuickJsSpiderSelfHealWorkflow(
            spiderDao = spiderDao,
            domSanitizer = DomSanitizer(okHttp),
            spiderEngine = QuickJsSpiderEngine(okHttp),
            playbackProbe = PlaybackProbe(okHttp),
            llmClient = OpenAiCompatibleClient(okHttp),
        )
        val cfg = LlmConfig(
            baseUrl = server.url("/v1").toString().trimEnd('/'),
            apiKey = "sk-test",
            fastModel = "m",
            smartModel = "m",
        )
        val res = workflow.selfHeal(
            config = cfg,
            siteKey = "s1",
            targetUrl = "https://example.com/",
            allowedDomain = "example.com",
            fallbackRawHtml = "<html><body>test</body></html>",
            runnerOverride = alwaysFailRunner,
            maxAttempts = 1,
        )
        assertFalse(res.success)
        // Original stored spider MUST remain untouched
        assertEquals(original, spiderDao.get("s1")?.scriptCode)
        assertEquals(1, spiderDao.get("s1")?.version)
    }

    private class InMemoryLivePlaylistDao : LivePlaylistDao {
        private val state = MutableStateFlow<LivePlaylistEntity?>(null)
        override fun observeActive(): Flow<LivePlaylistEntity?> = state
        override suspend fun getActive(): LivePlaylistEntity? = state.value
        override suspend fun upsert(entity: LivePlaylistEntity) { state.value = entity }
    }

    private class InMemoryQuickJsSpiderDao : QuickJsSpiderDao {
        private val map = LinkedHashMap<String, QuickJsSpiderEntity>()
        private val flow = MutableStateFlow<List<QuickJsSpiderEntity>>(emptyList())
        override fun observeAll(): Flow<List<QuickJsSpiderEntity>> = flow
        override suspend fun getAll(): List<QuickJsSpiderEntity> = map.values.toList()
        override suspend fun get(siteKey: String): QuickJsSpiderEntity? = map[siteKey]
        override suspend fun upsert(entity: QuickJsSpiderEntity) {
            map[entity.siteKey] = entity
            flow.value = map.values.toList()
        }
    }

    private class DummySnapshotDao : TimelineSnapshotDao {
        override fun observeAll(): Flow<List<TimelineSnapshotEntity>> = MutableStateFlow(emptyList())
        override fun observeActive(): Flow<TimelineSnapshotEntity?> = MutableStateFlow(null)
        override suspend fun getActive(): TimelineSnapshotEntity? = null
        override suspend fun getRecent(limit: Int): List<TimelineSnapshotEntity> = emptyList()
        override suspend fun clearActiveFlags() = Unit
        override suspend fun insert(entity: TimelineSnapshotEntity): Long = 1L
        override suspend fun markActive(versionId: Long) = Unit
    }

    private class DummySiteHealthDao : SiteHealthDao {
        override fun observeAll(): Flow<List<SiteHealthEntity>> = MutableStateFlow(emptyList())
        override suspend fun upsertAll(items: List<SiteHealthEntity>) = Unit
        override suspend fun clearAll() = Unit
    }

    private class DummyWatchHistoryDao : WatchHistoryDao {
        override fun observeRecent(limit: Int): Flow<List<WatchHistoryEntity>> = MutableStateFlow(emptyList())
        override suspend fun upsert(item: WatchHistoryEntity) = Unit
        override suspend fun deleteByKey(mediaKey: String) = Unit
        override suspend fun clearAll() = Unit
    }
}

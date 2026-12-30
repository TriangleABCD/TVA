package com.tva.engine.agent

import com.tva.core.database.dao.SubtitleCacheDao
import com.tva.core.database.entity.SubtitleCacheEntity
import com.tva.core.model.LlmConfig
import com.tva.core.model.SiteConfig
import com.tva.core.model.SubtitleCue
import com.tva.engine.playback.TimelineSyncManager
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class M2AiWorkflowsTest {

    private lateinit var server: MockWebServer
    private lateinit var llmClient: OpenAiCompatibleClient
    private lateinit var sourceManager: TvBoxSourceManager
    private lateinit var llmConfig: LlmConfig

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val okHttp = OkHttpClient()
        llmClient = OpenAiCompatibleClient(okHttp)
        sourceManager = TvBoxSourceManager(okHttp, TvBoxConfigParser(), CmsSiteClient(okHttp, SourcePruner()))
        llmConfig = LlmConfig(
            baseUrl = server.url("/v1").toString(),
            apiKey = "sk-test",
            fastModel = "deepseek-chat",
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `fuzzySearch infers title and verifies playable hits from CMS site`() = runTest {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.endsWith("/chat/completions") -> MockResponse().setBody(
                        """
                        {"choices":[{"message":{"role":"assistant","content":"{\"titles\":[\"火星救援\"],\"explanation\":\"宇航员滞留火星种土豆正是《火星救援》\"}"}}]}
                        """.trimIndent(),
                    )
                    path.startsWith("/cms") && path.contains("wd=") -> MockResponse().setBody(
                        """{"code":1,"list":[{"vod_id":42,"vod_name":"火星救援","vod_remarks":"4K蓝光"}]}""",
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val workflow = AiMediaDiscoveryWorkflow(llmClient, sourceManager)
        val sites = listOf(SiteConfig("s1", "蓝光站", 1, server.url("/cms").toString()))
        val res = workflow.fuzzySearch(llmConfig, "男主困在火星种土豆的电影", sites).getOrThrow()

        assertEquals(listOf("火星救援"), res.inferredTitles)
        assertEquals(1, res.playableHits.size)
        assertEquals("火星救援", res.playableHits[0].title)
    }

    @Test
    fun `recommendForScene filters out unavailable air recommendations`() = runTest {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.endsWith("/chat/completions") -> MockResponse().setBody(
                        """
                        {"choices":[{"message":{"role":"assistant","content":"{\"summary\":\"今晚轻松解压\",\"recommendations\":[{\"title\":\"功夫\",\"reason\":\"经典无厘头喜剧\"},{\"title\":\"根本不存在的冷门片\",\"reason\":\"空气片\"}]}"}}]}
                        """.trimIndent(),
                    )
                    path.startsWith("/cms") && path.contains("%E5%8A%9F%E5%A4%AB") -> MockResponse().setBody(
                        """{"code":1,"list":[{"vod_id":7,"vod_name":"功夫","vod_remarks":"1080P"}]}""",
                    )
                    path.startsWith("/cms") -> MockResponse().setBody("""{"code":1,"list":[]}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val workflow = AiMediaDiscoveryWorkflow(llmClient, sourceManager)
        val sites = listOf(SiteConfig("s1", "蓝光站", 1, server.url("/cms").toString()))
        val rec = workflow.recommendForScene(llmConfig, "90分钟下饭", "轻松喜剧", sites).getOrThrow()

        assertEquals(1, rec.items.size)
        assertEquals("功夫", rec.items[0].title)
        assertEquals("经典无厘头喜剧", rec.items[0].reasonTag)
    }

    @Test
    fun `spoilerFreeCompanion physically excludes future subtitles from prompt`() = runTest {
        var capturedPrompt = ""
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                capturedPrompt = request.body.readUtf8()
                return MockResponse().setBody(
                    """
                    {"choices":[{"message":{"role":"assistant","content":"{\"answer\":\"刚才出场的是主角的老搭档。\",\"followUpChips\":[\"他俩以前发生过什么？\"]}"}}]}
                    """.trimIndent(),
                )
            }
        }

        val workflow = SpoilerFreeCompanionWorkflow(llmClient, TimelineSyncManager())
        val cues = listOf(
            SubtitleCue(1, 30_000, 35_000, "老搭档推门走了进来"),
            SubtitleCue(2, 90_000, 95_000, "超级大剧透：老搭档其实在结尾背叛了所有人"),
        )

        val answer = workflow.ask(
            config = llmConfig,
            mediaTitle = "测试悬疑剧",
            episodeName = "第3集",
            positionMs = 60_000L,
            loadedSubtitles = cues,
            question = "刚进门的人是谁？",
        ).getOrThrow()

        assertTrue(capturedPrompt.contains("老搭档推门走了进来"))
        assertFalse("Future subtitle must NEVER reach LLM!", capturedPrompt.contains("超级大剧透"))
        assertEquals("刚才出场的是主角的老搭档。", answer.answer)
        assertEquals(1, answer.followUpChips.size)
    }

    @Test
    fun `subtitleAiEngine translates with cache hit on second run and detects mid-roll ads`() = runTest {
        var llmCalls = 0
        val fakeCache = mutableMapOf<String, SubtitleCacheEntity>()
        val cacheDao = object : SubtitleCacheDao {
            override suspend fun get(cacheKey: String): SubtitleCacheEntity? = fakeCache[cacheKey]
            override suspend fun put(entity: SubtitleCacheEntity) {
                fakeCache[entity.cacheKey] = entity
            }
        }

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                llmCalls++
                val body = request.body.readUtf8()
                return if (body.contains("中插创意广告")) {
                    MockResponse().setBody(
                        """{"choices":[{"message":{"role":"assistant","content":"[{\"startMs\":120000,\"endMs\":160000,\"reason\":\"感冒灵中插广告\"}]"}}]}""",
                    )
                } else {
                    MockResponse().setBody(
                        """{"choices":[{"message":{"role":"assistant","content":"{\"1\":\"我们必须活下去。\",\"2\":\"准备种土豆吧。\"}"}}]}""",
                    )
                }
            }
        }

        val engine = SubtitleAiEngine(llmClient, cacheDao, OkHttpClient())
        val cues = listOf(
            SubtitleCue(1, 1_000, 3_000, "We have to survive."),
            SubtitleCue(2, 4_000, 6_000, "Let's grow potatoes."),
        )

        val first = engine.translateToBilingual(llmConfig, "m1", "火星救援", cues).getOrThrow()
        assertEquals("我们必须活下去。", first[0].translatedText)
        assertEquals(1, llmCalls)

        // Second call MUST hit Room cache with 0 additional LLM calls!
        val second = engine.translateToBilingual(llmConfig, "m1", "火星救援", cues).getOrThrow()
        assertEquals("我们必须活下去。", second[0].translatedText)
        assertEquals(1, llmCalls)

        // Mid-roll ad detection
        val adCues = listOf(
            SubtitleCue(1, 10_000, 15_000, "正常剧情台词一"),
            SubtitleCue(2, 118_000, 120_000, "小剧场时间到了"),
            SubtitleCue(3, 121_000, 135_000, "999感冒灵暖暖的很贴心，扫码领优惠券"),
            SubtitleCue(4, 155_000, 160_000, "上京东官方旗舰店下单立减"),
            SubtitleCue(5, 165_000, 170_000, "回到正片剧情"),
        )
        val ads = engine.detectMidRollAds(llmConfig, adCues)
        assertEquals(1, ads.size)
        assertEquals(120_000L, ads[0].startMs)
        assertEquals(160_000L, ads[0].endMs)
    }
}

package com.tva.engine.agent

import com.tva.core.model.LlmConfig
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AutoSubtitleSearchEngineTest {

    private lateinit var server: MockWebServer
    private lateinit var okHttp: OkHttpClient
    private lateinit var engine: AutoSubtitleSearchEngine

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        okHttp = OkHttpClient()
        engine = AutoSubtitleSearchEngine(okHttp, OpenAiCompatibleClient(okHttp))
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `parseMediaMeta cleanly extracts movie titles seasons and episodes`() {
        val movie = engine.parseMediaMeta("星际穿越 4K蓝光国语", "HD国语")
        assertEquals("星际穿越", movie.cleanTitle)
        assertEquals(1, movie.season)
        assertNull(movie.episode)

        val cnSeries = engine.parseMediaMeta("漫长的季节", "第02集")
        assertEquals("漫长的季节", cnSeries.cleanTitle)
        assertEquals(1, cnSeries.season)
        assertEquals(2, cnSeries.episode)

        val multiSeason = engine.parseMediaMeta("三体 第二季 [1080P]", "EP05")
        assertEquals("三体", multiSeason.cleanTitle)
        assertEquals(2, multiSeason.season)
        assertEquals(5, multiSeason.episode)

        val sxe = engine.parseMediaMeta("绝命毒师", "S03E09")
        assertEquals("绝命毒师", sxe.cleanTitle)
        assertEquals(3, sxe.season)
        assertEquals(9, sxe.episode)
    }

    @Test
    fun `searchSubtitles resolves Douban to IMDb to OpenSubtitles v3 and ranks Chinese before English`() = runTest {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/j/subject_suggest") -> MockResponse()
                        .setResponseCode(200)
                        .setBody("""[{"title":"星际穿越","sub_title":"Interstellar","year":"2014","episode":"","type":"movie"}]""")

                    path.startsWith("/suggestion/x/") -> MockResponse()
                        .setResponseCode(200)
                        .setBody("""{"d":[{"id":"tt0816692","l":"Interstellar","qid":"movie","y":2014}]}""")

                    path == "/subtitles/movie/tt0816692.json" -> MockResponse()
                        .setResponseCode(200)
                        .setBody(
                            """
                            {
                              "subtitles": [
                                {"id":"1","url":"https://subs.test/en1.srt","lang":"eng"},
                                {"id":"2","url":"https://subs.test/fr1.srt","lang":"fre"},
                                {"id":"3","url":"https://subs.test/zh1.srt","lang":"zho"},
                                {"id":"4","url":"https://subs.test/zh2.srt","lang":"chi"}
                              ]
                            }
                            """.trimIndent(),
                        )

                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val base = server.url("").toString().trimEnd('/')
        val res = engine.searchSubtitles(
            rawTitle = "星际穿越 4K",
            episodeName = "正片",
            doubanBaseUrl = base,
            imdbBaseUrl = base,
            openSubBaseUrl = base,
        ).getOrThrow()

        assertEquals("tt0816692", res.imdbId)
        assertNull(res.episode)
        assertEquals(3, res.candidates.size) // French filtered out; 2 Chinese + 1 English kept
        assertEquals("中文 1", res.candidates[0].langLabel)
        assertEquals("https://subs.test/zh1.srt", res.candidates[0].url)
        assertEquals("中文 2", res.candidates[1].langLabel)
        assertEquals("英文 1", res.candidates[2].langLabel)
    }

    @Test
    fun `searchSubtitles uses Fast LLM fallback for Chinese-only Douban title and hits series episode endpoint`() = runTest {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/j/subject_suggest") -> MockResponse()
                        .setResponseCode(200)
                        .setBody("""[{"title":"漫长的季节","sub_title":"漫长的季节","year":"2023","episode":"12","type":"movie"}]""")

                    path.contains("/chat/completions") -> MockResponse()
                        .setResponseCode(200)
                        .setBody("""{"choices":[{"message":{"role":"assistant","content":"The Long Season"}}]}""")

                    path.startsWith("/suggestion/x/The%20Long%20Season") -> MockResponse()
                        .setResponseCode(200)
                        .setBody("""{"d":[{"id":"tt27591290","l":"The Long Season","qid":"tvSeries","y":2023}]}""")

                    path == "/subtitles/series/tt27591290:1:2.json" -> MockResponse()
                        .setResponseCode(200)
                        .setBody("""{"subtitles":[{"id":"9","url":"https://subs.test/long_s1e2.srt","lang":"zho"}]}""")

                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val base = server.url("").toString().trimEnd('/')
        val res = engine.searchSubtitles(
            rawTitle = "漫长的季节",
            episodeName = "第2集",
            llmConfig = LlmConfig(baseUrl = "$base/v1", apiKey = "sk-test", fastModel = "deepseek-chat"),
            doubanBaseUrl = base,
            imdbBaseUrl = base,
            openSubBaseUrl = base,
        ).getOrThrow()

        assertEquals("tt27591290", res.imdbId)
        assertEquals(1, res.season)
        assertEquals(2, res.episode)
        assertEquals(1, res.candidates.size)
        assertTrue(res.candidates.first().url.endsWith("/long_s1e2.srt"))
    }
}

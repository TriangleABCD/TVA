package com.tva.engine.agent

import com.tva.core.model.LlmConfig
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class V12VoiceAndSuggestTest {

    private lateinit var server: MockWebServer
    private lateinit var okHttp: OkHttpClient
    private lateinit var asrClient: DeepSeekAsrClient
    private lateinit var suggestClient: SearchSuggestClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        okHttp = OkHttpClient()
        asrClient = DeepSeekAsrClient(okHttp)
        suggestClient = SearchSuggestClient(okHttp)
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `transcribeWav hits DeepSeek official tools asr endpoint and trims trailing punctuation`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"request_id":"req_123","text":"流浪地球2。","duration_ms":2100}"""),
        )

        val base = server.url("/deepseek/v1").toString().trimEnd('/')
        val dummyWav = ByteArray(128) { 0x11 }
        val result = asrClient.transcribeWav(
            config = LlmConfig(baseUrl = base, apiKey = "sk-ds-test"),
            wavBytes = dummyWav,
        ).getOrThrow()

        assertEquals("流浪地球2", result)
        val req = server.takeRequest()
        assertEquals("/deepseek/v1/tools/asr", req.path)
        assertEquals("Bearer sk-ds-test", req.getHeader("Authorization"))
        val bodyStr = req.body.readUtf8()
        assertTrue(bodyStr.contains("name=\"file\"; filename=\"speech.wav\""))
        assertTrue(!bodyStr.contains("name=\"model\""))
    }

    @Test
    fun `transcribeWav falls back to OpenAI audio transcriptions for non-DeepSeek providers`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"text":"漫长的季节！"}"""),
        )

        val base = server.url("/siliconflow/v1").toString().trimEnd('/')
        val dummyWav = ByteArray(128) { 0x22 }
        val result = asrClient.transcribeWav(
            config = LlmConfig(baseUrl = base, apiKey = "sk-sf-test"),
            wavBytes = dummyWav,
        ).getOrThrow()

        assertEquals("漫长的季节", result)
        val req = server.takeRequest()
        assertEquals("/siliconflow/v1/audio/transcriptions", req.path)
        val bodyStr = req.body.readUtf8()
        assertTrue(bodyStr.contains("FunAudioLLM/SenseVoiceSmall"))
    }

    @Test
    fun `transcribeWav rejects unconfigured key or empty audio`() = runTest {
        val noKey = asrClient.transcribeWav(
            config = LlmConfig(baseUrl = "https://api.deepseek.com/v1", apiKey = ""),
            wavBytes = ByteArray(100),
        )
        assertTrue(noKey.isFailure)

        val tinyWav = asrClient.transcribeWav(
            config = LlmConfig(baseUrl = "https://api.deepseek.com/v1", apiKey = "sk-test"),
            wavBytes = ByteArray(44),
        )
        assertTrue(tinyWav.isFailure)
    }

    @Test
    fun `SearchSuggestClient parses Pinyin initial suggestions and falls back on hot rank error`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "code": "A00000",
                      "data": [
                        {"name": "流浪地球2"},
                        {"name": "流浪地球"},
                        {"name": "流浪地球2"}
                      ]
                    }
                    """.trimIndent(),
                ),
        )
        val base = server.url("").toString().trimEnd('/')
        val suggestions = suggestClient.fetchSuggestions("lldq", suggestBaseUrl = base)
        assertEquals(listOf("流浪地球2", "流浪地球"), suggestions)

        val req = server.takeRequest()
        assertEquals("/?if=mobile&key=lldq", req.path)

        server.enqueue(MockResponse().setResponseCode(500))
        val fallbackHot = suggestClient.fetchHotKeywords(hotRankBaseUrl = base)
        assertEquals(SearchSuggestClient.FALLBACK_HOT_WORDS, fallbackHot)
    }
}

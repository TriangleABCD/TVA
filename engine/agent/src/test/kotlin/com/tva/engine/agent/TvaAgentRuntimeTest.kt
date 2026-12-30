package com.tva.engine.agent

import com.tva.core.model.AgentEvent
import com.tva.core.model.LlmConfig
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TvaAgentRuntimeTest {

    private lateinit var server: MockWebServer
    private lateinit var runtime: TvaAgentRuntime

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val client = OpenAiCompatibleClient(OkHttpClient())
        runtime = TvaAgentRuntime(client)
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `agent executes whitelisted tool call and returns final answer`() = runTest {
        // Turn 1: model requests tool call
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "choices": [{
                    "message": {
                      "role": "assistant",
                      "content": "",
                      "tool_calls": [{
                        "id": "call_1",
                        "type": "function",
                        "function": {
                          "name": "ping_timeline",
                          "arguments": "{\"target\":\"demo\"}"
                        }
                      }]
                    }
                  }],
                  "usage": {"prompt_tokens": 50, "completion_tokens": 20}
                }
                """.trimIndent(),
            ),
        )

        // Turn 2: model returns final answer after seeing tool output
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "choices": [{
                    "message": {
                      "role": "assistant",
                      "content": "神圣时间线正常，演示源延迟 42ms。"
                    }
                  }],
                  "usage": {"prompt_tokens": 90, "completion_tokens": 18}
                }
                """.trimIndent(),
            ),
        )

        val pingTool = object : TvaTool {
            override val name = "ping_timeline"
            override val displayLabel = "探测时间线"
            override val description = "Ping demo timeline"
            override val parametersSchema: JsonObject = buildJsonObject {
                put("type", "object")
            }

            override suspend fun execute(argumentsJson: String): Result<String> =
                Result.success("""{"ok":true,"latencyMs":42}""")
        }

        val config = LlmConfig(
            baseUrl = server.url("/v1").toString(),
            apiKey = "sk-test",
            fastModel = "test-model",
            maxSteps = 4,
        )

        val events = runtime.run(
            config = config,
            systemPrompt = "You are TVA.",
            userPrompt = "检查演示源",
            allowedTools = listOf(pingTool),
        ).toList()

        assertTrue(events.any { it is AgentEvent.ToolStarted && it.toolName == "ping_timeline" })
        assertTrue(events.any { it is AgentEvent.ToolFinished && it.success })
        val finalAnswer = events.filterIsInstance<AgentEvent.FinalAnswer>().single()
        assertEquals("神圣时间线正常，演示源延迟 42ms。", finalAnswer.content)
        assertEquals(140, finalAnswer.promptTokens)
        assertEquals(38, finalAnswer.completionTokens)
    }

    @Test
    fun `agent blocks tool outside workflow whitelist and respects maxSteps`() = runTest {
        val unauthorizedCall = """
            {
              "choices": [{
                "message": {
                  "role": "assistant",
                  "content": "",
                  "tool_calls": [{
                    "id": "call_bad",
                    "type": "function",
                    "function": {
                      "name": "delete_everything",
                      "arguments": "{}"
                    }
                  }]
                }
              }]
            }
        """.trimIndent()

        server.enqueue(MockResponse().setResponseCode(200).setBody(unauthorizedCall))
        server.enqueue(MockResponse().setResponseCode(200).setBody(unauthorizedCall))

        val config = LlmConfig(
            baseUrl = server.url("/v1").toString(),
            apiKey = "sk-test",
            fastModel = "test-model",
            maxSteps = 2,
        )

        val events = runtime.run(
            config = config,
            systemPrompt = "You are TVA.",
            userPrompt = "try forbidden tool",
            allowedTools = emptyList(),
        ).toList()

        assertTrue(events.any { it is AgentEvent.ToolFinished && !it.success && it.brief.contains("未授权") })
        assertTrue(events.last() is AgentEvent.Failed)
    }
}

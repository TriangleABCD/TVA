package com.tva.engine.agent

import com.tva.core.model.AgentMessage
import com.tva.core.model.AgentRole
import com.tva.core.model.AgentToolCall
import com.tva.core.model.LlmConfig
import com.tva.core.network.LlmHttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import javax.inject.Inject
import javax.inject.Singleton

data class LlmTurnResult(
    val content: String,
    val toolCalls: List<AgentToolCall>,
    val promptTokens: Int,
    val completionTokens: Int,
)

data class LlmConnectionCheckResult(
    val ok: Boolean,
    val latencyMs: Long,
    val modelReply: String = "",
    val errorMessage: String = "",
)

/**
 * Provider-agnostic OpenAI Chat Completions client (works with DeepSeek, OpenAI,
 * Gemini OpenAI-compat, Qwen, SiliconFlow, Ollama, etc.).
 */
@Singleton
class OpenAiCompatibleClient @Inject constructor(
    @param:LlmHttpClient private val httpClient: OkHttpClient,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    suspend fun chatCompletion(
        config: LlmConfig,
        messages: List<AgentMessage>,
        tools: List<TvaTool> = emptyList(),
        useSmartModel: Boolean = false,
        temperature: Double = 0.3,
    ): Result<LlmTurnResult> = withContext(Dispatchers.IO) {
        runCatching {
            require(config.isConfigured) { "尚未配置 LLM API Key 或模型地址" }

            val model = if (useSmartModel && config.smartModel.isNotBlank()) {
                config.smartModel
            } else {
                config.fastModel
            }

            val payload = buildJsonObject {
                put("model", model)
                put("temperature", temperature)
                put(
                    "messages",
                    buildJsonArray {
                        messages.forEach { msg -> add(encodeMessage(msg)) }
                    },
                )
                if (tools.isNotEmpty()) {
                    put(
                        "tools",
                        buildJsonArray {
                            tools.forEach { tool ->
                                add(
                                    buildJsonObject {
                                        put("type", "function")
                                        put(
                                            "function",
                                            buildJsonObject {
                                                put("name", tool.name)
                                                put("description", tool.description)
                                                put("parameters", tool.parametersSchema)
                                            },
                                        )
                                    },
                                )
                            }
                        },
                    )
                    put("tool_choice", "auto")
                }
            }

            val endpoint = "${config.baseUrl.trimEnd('/')}/chat/completions"
            val request = Request.Builder()
                .url(endpoint)
                .header("Authorization", "Bearer ${config.apiKey}")
                .header("Content-Type", "application/json")
                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()

            httpClient.newCall(request).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val snippet = rawBody.take(300)
                    error("LLM HTTP ${response.code}: $snippet")
                }
                parseCompletion(rawBody)
            }
        }
    }

    suspend fun testConnection(config: LlmConfig): LlmConnectionCheckResult {
        val start = System.currentTimeMillis()
        val result = chatCompletion(
            config = config,
            messages = listOf(
                AgentMessage(AgentRole.SYSTEM, "Reply concisely in Chinese within 15 characters."),
                AgentMessage(AgentRole.USER, "TVA时间线自检，请回复：神圣时间线已连通"),
            ),
            temperature = 0.0,
        )
        val latency = (System.currentTimeMillis() - start).coerceAtLeast(1L)
        return result.fold(
            onSuccess = {
                LlmConnectionCheckResult(
                    ok = true,
                    latencyMs = latency,
                    modelReply = it.content.ifBlank { "OK" },
                )
            },
            onFailure = {
                LlmConnectionCheckResult(
                    ok = false,
                    latencyMs = latency,
                    errorMessage = it.message ?: it.javaClass.simpleName,
                )
            },
        )
    }

    private fun encodeMessage(msg: AgentMessage): JsonObject = buildJsonObject {
        put(
            "role",
            when (msg.role) {
                AgentRole.SYSTEM -> "system"
                AgentRole.USER -> "user"
                AgentRole.ASSISTANT -> "assistant"
                AgentRole.TOOL -> "tool"
            },
        )
        put("content", msg.content)
        if (msg.role == AgentRole.TOOL && !msg.toolCallId.isNullOrBlank()) {
            put("tool_call_id", msg.toolCallId)
        }
        if (msg.role == AgentRole.ASSISTANT && msg.toolCalls.isNotEmpty()) {
            put(
                "tool_calls",
                buildJsonArray {
                    msg.toolCalls.forEach { tc ->
                        add(
                            buildJsonObject {
                                put("id", tc.id)
                                put("type", "function")
                                put(
                                    "function",
                                    buildJsonObject {
                                        put("name", tc.name)
                                        put("arguments", tc.argumentsJson)
                                    },
                                )
                            },
                        )
                    }
                },
            )
        }
    }

    private fun parseCompletion(rawBody: String): LlmTurnResult {
        val root = json.parseToJsonElement(rawBody).jsonObject
        val choices = root["choices"]?.jsonArray.orEmpty()
        require(choices.isNotEmpty()) { "LLM returned empty choices" }

        val messageObj = choices.first().jsonObject["message"]?.jsonObject
            ?: error("LLM choice missing message object")

        val content = messageObj["content"]?.let { elem ->
            if (elem is JsonPrimitive) elem.contentOrNull.orEmpty() else ""
        }.orEmpty()

        val toolCalls = (messageObj["tool_calls"] as? JsonArray)?.mapNotNull { item ->
            val obj = item.jsonObject
            val id = obj["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val fn = obj["function"]?.jsonObject ?: return@mapNotNull null
            val name = fn["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val args = fn["arguments"]?.jsonPrimitive?.contentOrNull ?: "{}"
            AgentToolCall(id = id, name = name, argumentsJson = args)
        }.orEmpty()

        val usage = root["usage"] as? JsonObject
        val promptTokens = usage?.get("prompt_tokens")?.jsonPrimitive?.intOrNull ?: 0
        val completionTokens = usage?.get("completion_tokens")?.jsonPrimitive?.intOrNull ?: 0

        return LlmTurnResult(
            content = content,
            toolCalls = toolCalls,
            promptTokens = promptTokens,
            completionTokens = completionTokens,
        )
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}

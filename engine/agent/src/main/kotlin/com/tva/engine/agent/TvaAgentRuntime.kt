package com.tva.engine.agent

import com.tva.core.model.AgentEvent
import com.tva.core.model.AgentMessage
import com.tva.core.model.AgentRole
import com.tva.core.model.LlmConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Bounded on-device ReAct tool-calling runtime for TVA Agent.
 * Enforces max step limit and explicit per-workflow tool whitelist isolation.
 */
@Singleton
class TvaAgentRuntime @Inject constructor(
    private val llmClient: OpenAiCompatibleClient,
) {
    fun run(
        config: LlmConfig,
        systemPrompt: String,
        userPrompt: String,
        allowedTools: List<TvaTool> = emptyList(),
        useSmartModel: Boolean = false,
        maxStepsOverride: Int? = null,
    ): Flow<AgentEvent> = flow {
        if (!config.isConfigured) {
            emit(AgentEvent.Failed("请先通过手机 TemPad 或设置页配置 LLM API Key", recoverable = true))
            return@flow
        }

        val maxSteps = (maxStepsOverride ?: config.maxSteps).coerceIn(1, 10)
        val toolMap = allowedTools.associateBy { it.name }
        val conversation = mutableListOf(
            AgentMessage(AgentRole.SYSTEM, systemPrompt),
            AgentMessage(AgentRole.USER, userPrompt),
        )

        var totalPromptTokens = 0
        var totalCompletionTokens = 0

        for (step in 1..maxSteps) {
            emit(AgentEvent.Thinking("时间管家思考中 ($step/$maxSteps)…"))

            val turnResult = llmClient.chatCompletion(
                config = config,
                messages = conversation,
                tools = allowedTools,
                useSmartModel = useSmartModel,
            ).getOrElse { ex ->
                emit(AgentEvent.Failed(ex.message ?: "模型调用失败", recoverable = true))
                return@flow
            }

            totalPromptTokens += turnResult.promptTokens
            totalCompletionTokens += turnResult.completionTokens

            if (turnResult.toolCalls.isEmpty()) {
                emit(
                    AgentEvent.FinalAnswer(
                        content = turnResult.content.trim(),
                        promptTokens = totalPromptTokens,
                        completionTokens = totalCompletionTokens,
                    ),
                )
                return@flow
            }

            conversation += AgentMessage(
                role = AgentRole.ASSISTANT,
                content = turnResult.content,
                toolCalls = turnResult.toolCalls,
            )

            for (call in turnResult.toolCalls) {
                val tool = toolMap[call.name]
                if (tool == null) {
                    emit(AgentEvent.ToolFinished(call.name, success = false, brief = "工具未授权"))
                    conversation += AgentMessage(
                        role = AgentRole.TOOL,
                        toolCallId = call.id,
                        toolName = call.name,
                        content = """{"error":"Tool '${call.name}' is not in the workflow whitelist."}""",
                    )
                    continue
                }

                emit(AgentEvent.ToolStarted(tool.name, tool.displayLabel))
                val toolOutput = tool.execute(call.argumentsJson)
                toolOutput.fold(
                    onSuccess = { resultStr ->
                        emit(AgentEvent.ToolFinished(tool.name, success = true, brief = resultStr.take(80)))
                        conversation += AgentMessage(
                            role = AgentRole.TOOL,
                            toolCallId = call.id,
                            toolName = tool.name,
                            content = resultStr,
                        )
                    },
                    onFailure = { err ->
                        val msg = err.message ?: "执行异常"
                        emit(AgentEvent.ToolFinished(tool.name, success = false, brief = msg.take(80)))
                        conversation += AgentMessage(
                            role = AgentRole.TOOL,
                            toolCallId = call.id,
                            toolName = tool.name,
                            content = """{"error":${escapeJson(msg)}}""",
                        )
                    },
                )
            }
        }

        emit(AgentEvent.Failed("已达到最大推理步数上限 ($maxSteps)，任务自动中止以保护 Token 额度"))
    }

    private fun escapeJson(value: String): String =
        "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""
}

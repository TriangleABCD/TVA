package com.tva.core.model

import kotlinx.serialization.Serializable

@Serializable
data class LlmConfig(
    val baseUrl: String = "https://api.deepseek.com/v1",
    val apiKey: String = "",
    val fastModel: String = "deepseek-chat",
    val smartModel: String = "deepseek-chat",
    val maxSteps: Int = 6,
    val dailyTokenBudget: Long = 200_000L,
) {
    val isConfigured: Boolean
        get() = baseUrl.isNotBlank() && apiKey.isNotBlank() && fastModel.isNotBlank()
}

@Serializable
enum class AgentRole {
    SYSTEM,
    USER,
    ASSISTANT,
    TOOL,
}

@Serializable
data class AgentToolCall(
    val id: String,
    val name: String,
    val argumentsJson: String,
)

@Serializable
data class AgentMessage(
    val role: AgentRole,
    val content: String = "",
    val toolCallId: String? = null,
    val toolName: String? = null,
    val toolCalls: List<AgentToolCall> = emptyList(),
)

sealed interface AgentEvent {
    data class Thinking(val summary: String) : AgentEvent
    data class ToolStarted(val toolName: String, val displayLabel: String) : AgentEvent
    data class ToolFinished(val toolName: String, val success: Boolean, val brief: String) : AgentEvent
    data class FinalAnswer(
        val content: String,
        val promptTokens: Int = 0,
        val completionTokens: Int = 0,
    ) : AgentEvent

    data class Failed(val reason: String, val recoverable: Boolean = true) : AgentEvent
}

@Serializable
data class StatusPillMessage(
    val id: Long,
    val icon: String,
    val text: String,
    val isWarning: Boolean = false,
)

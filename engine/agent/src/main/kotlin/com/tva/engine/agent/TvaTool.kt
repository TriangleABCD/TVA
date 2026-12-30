package com.tva.engine.agent

import kotlinx.serialization.json.JsonObject

/**
 * Contract for an on-device tool callable by the TVA Agent ReAct runtime.
 */
interface TvaTool {
    val name: String
    val displayLabel: String
    val description: String
    val parametersSchema: JsonObject
    suspend fun execute(argumentsJson: String): Result<String>
}

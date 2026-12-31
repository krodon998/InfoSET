package me.rerere.ai.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import me.rerere.ai.provider.Model
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart

@Serializable
data class Tool(
    val name: String,
    val description: String,
    val parameters: () -> InputSchema? = { null },
    val systemPrompt: (model: Model, messages: List<UIMessage>) -> String = { _, _ -> "" },
    val needsApproval: (JsonElement) -> Boolean = { false },
    val safeToRetryAfterUnavailable: Boolean = false,
    val runtimeKey: String? = null,
    @kotlinx.serialization.Transient
    val executionPolicy: ((JsonElement) -> ToolExecutionPolicy)? = null,
    /** Per-request guidance, kept separate from the tool schema and shared system prompt. */
    @kotlinx.serialization.Transient
    val requestWorkflowPrompt: (messages: List<UIMessage>) -> String = { "" },
    val execute: suspend (JsonElement) -> List<UIMessagePart>,
) {
    /** Resolve the actual target's recovery policy without executing it. */
    fun executionPolicyFor(input: JsonElement): ToolExecutionPolicy = runCatching {
        executionPolicy?.invoke(input) ?: ToolExecutionPolicy(
            runtimeKey ?: name,
            safeToRetryAfterUnavailable && !needsApproval(input),
        )
    }.getOrDefault(ToolExecutionPolicy(runtimeKey ?: name, false))
}

data class ToolExecutionPolicy(
    val runtimeKey: String,
    val autoRetryAllowed: Boolean,
)

class ToolUnavailableException(
    val toolKey: String,
    val safeReason: String,
    val autoRetryAllowed: Boolean = false,
) : IllegalStateException(safeReason)

@Serializable
sealed class InputSchema {
    @Serializable
    @SerialName("object")
    data class Obj(
        val properties: JsonObject,
        val required: List<String>? = null,
    ) : InputSchema()
}

package me.rerere.rikkahub.data.runtime

import kotlinx.serialization.Serializable
import me.rerere.ai.provider.WirePrefixEvidence

/** Safe diagnostic only. Never a body, credential, source ID, request ID or cache key. */
@Serializable
internal data class MemoryWireDiagnostic(
    val relation: String,
    val route: String,
    val cacheMode: String,
    val commonChars: Int? = null,
    val priorChars: Int? = null,
    val currentChars: Int? = null,
    val firstDifference: String? = null,
    val sameTools: Boolean? = null,
    val sampleLimited: Boolean = false,
    val boundary: String = "UNOBSERVED",
) {
    companion object {
        private val relations = setOf("ACTUAL_MODEL_UNKNOWN", "FIRST_OR_PROCESS_RESTART", "ROUTE_CHANGED",
            "UNKNOWN_TURN", "SAME_TURN", "CROSS_TURN")
        private val routes = setOf("OPENAI_RESPONSES", "CHATGPT_RESPONSES", "DEEPSEEK_CHAT", "OTHER_GATEWAY")
        private val modes = setOf("EXPLICIT_NO_BREAKPOINT_SENT", "EXPLICIT_12H_SENT", "EXPLICIT_30M_SENT",
            "EXPLICIT_MIXED_SENT", "OTHER_OPTIONS_SENT", "DEEPSEEK_AUTOMATIC", "API_DEFAULT", "UNCONFIRMED_DEFAULT")
        private val differences = setOf("REQUEST_OPTIONS", "TOOLS_CHANGED", "RUNTIME_STATE", "SYNTHETIC_CONTEXT",
            "SYSTEM", "DEVELOPER", "USER_HISTORY", "ASSISTANT_HISTORY", "TOOL_HISTORY", "REASONING",
            "ATTACHMENT", "LIMIT_REACHED", "IDENTICAL", "APPENDED", "REMOVED_SUFFIX", "OTHER")
        private val boundaries = setOf("UNOBSERVED", "NO_PREVIOUS_ENDPOINT", "PREVIOUS_ENDPOINT_ABSENT",
            "PREVIOUS_ENDPOINT_PRESENT", "PREVIOUS_ENDPOINT_OLDER")
        fun from(e: WirePrefixEvidence?): MemoryWireDiagnostic? = e?.let {
            MemoryWireDiagnostic(it.relation, it.route, it.cacheMode, it.commonTextChars, it.previousTextChars,
                it.currentTextChars, it.changeKind ?: it.firstChangedInputKind, it.sameTools, it.limited,
                it.eligibleBoundary).safe()
        }
    }

    /** Apply fixed allowlists even to migrated/restored local diagnostics. */
    fun safe(): MemoryWireDiagnostic = copy(
        relation = relation.takeIf { it in relations } ?: "UNKNOWN",
        route = route.takeIf { it in routes } ?: "UNKNOWN",
        cacheMode = cacheMode.takeIf { it in modes } ?: "UNKNOWN",
        commonChars = commonChars?.takeIf { it in 0..1_048_576 },
        priorChars = priorChars?.takeIf { it in 0..1_048_576 },
        currentChars = currentChars?.takeIf { it in 0..1_048_576 },
        firstDifference = firstDifference?.takeIf { it in differences },
        boundary = boundary.takeIf { it in boundaries } ?: "UNOBSERVED",
    )
}

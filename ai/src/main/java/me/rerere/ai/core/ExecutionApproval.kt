package me.rerere.ai.core

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Only the current dispatch inherits this decision, never the next tool or a stored message. */
class ExecutionApproval(val approved: Boolean) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<ExecutionApproval>
}

/** A standing grant was removed after planning and before dispatch. No operation has started. */
class ToolApprovalRequiredException : IllegalStateException("Tool approval required")

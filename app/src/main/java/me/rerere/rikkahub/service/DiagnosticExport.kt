package me.rerere.rikkahub.service

import me.rerere.rikkahub.data.runtime.RuntimeExecutionWaitingException

/** Copy troubleshooting metadata without raw messages, provider bodies, paths, or credentials. */
internal fun ChatError.diagnosticText(): String = buildString {
    appendLine("InfoSET diagnostic v2")
    appendLine("timestampEpochMs: $timestamp")
    appendLine("diagnosticId: $id")
    conversationId?.let { appendLine("conversationId: $it") }
    runtimeTaskId?.let { appendLine("runtimeTaskId: $it") }
    activeModel?.let { model ->
        appendLine("providerId: ${model.providerId}")
        appendLine("modelId: ${model.modelId}")
    }
    val causeChain = generateSequence(error) { it.cause }.take(8).toList()
    causeChain.forEachIndexed { i, cause ->
        appendLine("exception[$i]: ${cause.javaClass.name}")
        extractHttpStatus(cause.message)?.let { appendLine("httpStatus[$i]: $it") }
        cause.stackTrace.take(24).forEach { appendLine("  at ${it.className}.${it.methodName}:${it.lineNumber}") }
        if (cause is RuntimeExecutionWaitingException) {
            val execution = cause.execution
            appendLine("dependencyTaskId: ${execution.taskId}")
            appendLine("operation: ${execution.operation}")
            appendLine("status: ${execution.status}")
            appendLine("attemptEpoch: ${execution.attemptEpoch}")
            appendLine("policyVersion: ${execution.routingSnapshot.policyVersion}")
            appendLine("poolVersion: ${execution.routingSnapshot.candidatePoolVersion}")
            appendLine("candidateCount: ${execution.routingSnapshot.candidates.size}")
            execution.waitingReason?.safeCode()?.let { appendLine("waitingReason: $it") }
            cause.failedAttempts.sortedBy { it.sequence }.takeLast(24).forEach { attempt ->
                appendLine("attempt: ${attempt.sequence} ${attempt.providerId}/${attempt.modelId} ${attempt.status}")
                attempt.failureReason?.safeCode()?.let { appendLine("failure: $it") }
                extractHttpStatus(attempt.failureDetail)?.let { appendLine("httpStatus: $it") }
                appendLine("startedAt: ${attempt.startedAt}; endedAt: ${attempt.endedAt ?: "pending"}")
            }
        }
    }
    runtimeDiagnostic?.lineSequence()?.take(80)?.forEach { line ->
        val trimmed = line.trim()
        val key = trimmed.substringBefore(':')
        val value = trimmed.substringAfter(':', "").trim()
        when {
            key in setOf("operation", "status", "waitingReason", "requiredCapability", "policyVersion", "poolVersion") ->
                value.safeCode()?.let { appendLine("parent.$key: $it") }
            trimmed.startsWith("#") -> {
                val safe = trimmed.substringBefore(" detail=").substringBefore(" fallback=")
                if (safe.matches(Regex("#[0-9]+ [0-9a-fA-F-]{36}/[0-9a-fA-F-]{36} [A-Z_]+(?: failure=[A-Za-z_]+)?"))) {
                    appendLine("parent.attempt: $safe")
                    extractHttpStatus(trimmed)?.let { appendLine("parent.httpStatus: $it") }
                }
            }
        }
    }
    appendLine("Raw exception messages and provider payloads omitted from copy.")
}
private fun String.safeCode(): String? = takeIf { it.matches(Regex("[A-Za-z0-9_:-]{1,100}")) }
internal fun extractHttpStatus(message: String?): String? =
    message?.let { Regex("(?i)(?:HTTP(?:/1\\.1|/2)?|status(?:Code)?)\\s*[:=]?\\s*([1-5][0-9]{2})\\b").find(it)?.groupValues?.get(1) }

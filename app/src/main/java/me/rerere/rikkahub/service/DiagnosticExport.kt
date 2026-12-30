package me.rerere.rikkahub.service

import me.rerere.rikkahub.data.runtime.RuntimeExecutionWaitingException
import me.rerere.ai.provider.providers.openai.OfficialResponsesFailure
import me.rerere.ai.provider.providers.openai.isSafeOfficialTextParam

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
    if (error is me.rerere.rikkahub.data.ai.mcp.SafeMcpDiagnosticException) {
        appendLine(error.receipt.safeText())
        return@buildString
    }
    val causeChain = generateSequence(error) { it.cause }.take(8).toList()
    causeChain.forEachIndexed { i, cause ->
        appendLine("exception[$i]: ${cause.javaClass.name}")
        extractHttpStatus(cause.message)?.let { appendLine("httpStatus[$i]: $it") }
        if (cause is me.rerere.ai.provider.providers.openai.OfficialTextHttpFailure) {
            cause.safeErrorCode?.let { appendLine("providerErrorCode[$i]: $it") }
            cause.safeParam?.let { appendLine("providerParam[$i]: $it") }
            cause.missingScope?.let { appendLine("missingScope[$i]: $it") }
        }
        if (cause is OfficialResponsesFailure) {
            appendLine("providerEvent[$i]: ${cause.event}")
            cause.safeErrorCode?.let { appendLine("providerErrorCode[$i]: $it") }
            cause.safeParam?.let { appendLine("providerParam[$i]: $it") }
        }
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
                extractOfficialTextCode(attempt.failureDetail)?.let { appendLine("providerErrorCode: $it") }
                appendOfficialResponseFields(attempt.failureDetail, "")
                extractOfficialMissingScope(attempt.failureDetail)?.let { appendLine("missingScope: $it") }
                if (execution.operation == me.rerere.rikkahub.data.datastore.ModelOperation.COMPRESSION)
                    safeCompressionReceipts(attempt.failureDetail).forEach { appendLine("compression.attempt[${attempt.sequence}]: $it") }
                appendLine("startedAt: ${attempt.startedAt}; endedAt: ${attempt.endedAt ?: "pending"}")
            }
        }
    }
    val compression = causeChain.any { it is me.rerere.rikkahub.data.ai.CompressionUnknownDispatchException } ||
        runtimeDiagnostic?.lineSequence()?.any { it.trim() == "operation: COMPRESSION" } == true
    if (error is me.rerere.rikkahub.data.ai.CompressionUnknownDispatchException) {
        safeCompressionReceipts(error.message).forEach { appendLine("compression.uncertain: $it") }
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
                    extractOfficialTextCode(trimmed)?.let { appendLine("parent.providerErrorCode: $it") }
                    appendOfficialResponseFields(trimmed, "parent.")
                    extractOfficialMissingScope(trimmed)?.let { appendLine("parent.missingScope: $it") }
                    if (compression && causeChain.none { it is RuntimeExecutionWaitingException }) {
                        val seq = safe.substringBefore(' ')
                        safeCompressionReceipts(trimmed.substringAfter(" detail=", ""))
                            .forEach { appendLine("compression.parent[$seq]: $it") }
                    }
                }
            }
        }
    }
    appendLine("Raw exception messages and provider payloads omitted from copy.")
}
private fun String.safeCode(): String? = takeIf { it.matches(Regex("[A-Za-z0-9_:-]{1,100}")) }
internal fun extractHttpStatus(message: String?): String? =
    message?.let { Regex("(?i)(?:HTTP(?:/1\\.1|/2)?|status(?:Code)?)\\s*[:=]?\\s*([1-5][0-9]{2})\\b").find(it)?.groupValues?.get(1) }

/** Compression recovery emits controlled fields. Copy only a finite set of numeric values,
 * known enums and receipt terms, never the surrounding exception/provider/prompt text. */
private fun safeCompressionReceipts(detail: String?): List<String> {
    if (detail.isNullOrBlank() || "compression_" !in detail && "preset=" !in detail) return emptyList()
    val numericKeys = setOf("call", "inputEstimate", "outputLimit", "context", "target", "configuredOutputLimit")
    val passes = setOf("SUMMARY", "FORMAT_RETRY", "OUTPUT_RETRY", "COMPACT", "COMPACT_OUTPUT_RETRY")
    val effort = setOf("AUTO", "OFF", "NONE", "MINIMAL", "LOW", "MEDIUM", "HIGH", "XHIGH", "MAX")
    val finishes = setOf("stop", "length", "max_tokens", "max_output_tokens", "end_turn", "stop_sequence",
        "completed", "success", "incomplete", "failed", "content_filter", "tool_calls", "tool_use",
        "safety", "blocked", "recitation", "missing", "unknown", "incomplete:max_tokens",
        "incomplete:max_output_tokens", "incomplete:content_filter")
    val failureCategories = listOf("context_length_exceeded", "authentication_failed", "insufficient balance",
        "rate limit", "model unavailable", "network timeout", "network connection failure",
        "response_missing_message", "compression_context_policy", "request_or_response_failure")
    val head = detail.substringBefore("; calls=")
    val pieces = listOf(head) + detail.substringAfter("; calls=", "").split('|').takeLast(12)
    return pieces.mapNotNull { piece ->
        val fields = linkedMapOf<String, String>()
        Regex("""\b([A-Za-z]+)=([A-Za-z0-9_:-]{1,32})(?=\s|[),;]|$)""")
            .findAll(piece).forEach { match ->
                val (key, value) = match.destructured
                val allowed = when (key) {
                    in numericKeys -> value.toLongOrNull()?.let { it in 0L..1_000_000_000L } == true
                    "preset" -> value.matches(Regex("[0-9a-f]{16}"))
                    "pass" -> value in passes
                    "requestedEffort" -> value in effort
                    "finish" -> value in finishes
                    "usage" -> value == "unknown"
                    else -> false
                }
                if (allowed) fields[key] = value
            }
        // Per-call entries encode the enum as the token immediately following call=N.
        Regex("""\bcall=\d{1,6}\s+([A-Z_]{3,24})\b""").find(piece)?.groupValues?.get(1)
            ?.takeIf { it in passes }?.let { fields["pass"] = it }
        Regex("""\busage\(([^)]{1,180})\)""").find(piece)?.groupValues?.get(1)?.split(',')
            ?.forEach { token ->
                val key = token.substringBefore('=')
                val value = token.substringAfter('=', "")
                if (key in setOf("input", "output", "reasoning", "cache", "write", "total") &&
                    (value == "unknown" || value.toLongOrNull()?.let { it in 0L..1_000_000_000L } == true))
                    fields["usage.$key"] = value
            }
        failureCategories.firstOrNull { category ->
            Regex("""\bcompression_provider\s+[A-Za-z0-9_]+\s+""" + Regex.escape(category) + """(?:\s|$)""").containsMatchIn(piece)
        }?.let { fields["failure"] = it.replace(' ', '_') }
        fields.takeIf { it.isNotEmpty() }?.entries?.joinToString(" ") { (key, value) -> "$key=$value" }
    }.distinct().take(13)
}

/** Runtime wraps the transport failure into an attempt record. Only copy the same official
 * code whitelist from our controlled error envelope, never an arbitrary upstream code. */
internal fun extractOfficialTextCode(detail: String?): String? =
    detail?.let {
        Regex("""$officialReceipt · ([a-z_]{1,64})：""")
            .find(it)?.groupValues?.get(1)?.takeIf { code -> me.rerere.ai.provider.providers.openai.isSafeOfficialTextErrorCode(code) }
    }

internal fun extractOfficialMissingScope(detail: String?): String? =
    detail?.let {
        Regex("""(?:OfficialTextHttpFailure:\s*HTTP|DiscountedProcessingException:\s*Flex：HTTP) (?:401|403)[^\n]{0,200}权限（(api\.responses\.write|api\.chat_completions\.write)）""")
            .find(it)?.groupValues?.get(1)
    }

private const val officialReceipt =
    """(?:(?:OfficialTextHttpFailure: |DiscountedProcessingException: Flex：)HTTP [1-5][0-9]{2}|(?:OfficialResponsesFailure: |DiscountedProcessingException: Flex：)Responses (?:response\.failed|error))"""

private fun StringBuilder.appendOfficialResponseFields(detail: String?, prefix: String) {
    if (detail == null) return
    val receipt = Regex("""$officialReceipt(?: · [a-z_]{1,64})?：""").find(detail) ?: return
    if ("Responses " in receipt.value) {
        appendLine("${prefix}providerEvent: " + receipt.value.substringAfter("Responses ").substringBefore(' ').substringBefore('：'))
    }
    val param = detail.substring(receipt.range.last + 1).substringAfter(" param=", "").substringBefore(' ')
    if (isSafeOfficialTextParam(param)) appendLine("${prefix}providerParam: $param")
}

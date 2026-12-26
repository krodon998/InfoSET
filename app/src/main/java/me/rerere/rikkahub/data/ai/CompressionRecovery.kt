package me.rerere.rikkahub.data.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import me.rerere.ai.core.TokenUsage

internal const val SUMMARY_MARKER = "[Summary of previous conversation]"
internal val summarySections = listOf(
    "User Goals", "Key Context", "Decisions and Conclusions", "Tool Results and Artifacts",
    "Errors and Resolutions", "Open Items", "Current State",
)

internal enum class CompressionPass { SUMMARY, FORMAT_RETRY, OUTPUT_RETRY, COMPACT, COMPACT_OUTPUT_RETRY }

internal class CompressionOutputInterrupted(detail: String = "") : IllegalStateException("compression_output_truncated $detail".trim())

internal fun compressionOutputInterrupted(reason: String?, completionTokens: Int? = null, outputLimit: Int? = null): Boolean {
    val outcome = reason?.lowercase()?.trim()
    return outcome?.removePrefix("incomplete:") in setOf("length", "max_tokens", "max_output_tokens") ||
        (outcome.isNullOrBlank() && outputLimit != null && (completionTokens ?: 0) >= outputLimit)
}

internal fun compressionUnsuccessfulFinish(reason: String?): Boolean {
    val value = reason?.lowercase()?.trim() ?: return false
    return value.startsWith("incomplete") || value in setOf(
        "failed", "content_filter", "safety", "blocked", "recitation", "cancelled", "error"
    )
}

/** Allow-list receipt terms only; a vendor may echo private text in an arbitrary field. */
internal fun compressionReceiptDiagnostic(reason: String?, usage: TokenUsage?): String {
    val finish = reason?.lowercase()?.takeIf {
        it in setOf("incomplete:max_tokens", "incomplete:max_output_tokens", "incomplete:content_filter") ||
        it in setOf("stop", "length", "max_tokens", "max_output_tokens", "end_turn",
            "stop_sequence", "completed", "success", "incomplete", "failed", "content_filter",
            "tool_calls", "tool_use", "safety", "blocked", "recitation")
    } ?: if (reason.isNullOrBlank()) "missing" else "unknown"
    return "finish=$finish " + (usage?.let {
        "usage(input=${it.promptTokens},output=${it.completionTokens},reasoning=${it.reasoningTokens}," +
            "cache=${if (it.cacheReadReported == true) it.cachedTokens.toString() else "unknown"}," +
            "write=${if (it.cacheWriteReported == true) it.cacheWriteTokens.toString() else "unknown"},total=${it.totalTokens})"
    } ?: "usage=unknown")
}

private val translatedSections = listOf(
    listOf("用户目标", "目标"), listOf("关键背景", "关键上下文"),
    listOf("已做决定与结论", "决策与结论", "决定与结论"),
    listOf("工具结果与产物", "工具结果和产物"), listOf("错误与解决方案", "错误与解决"),
    listOf("待处理事项", "待办事项", "未完成事项"), listOf("当前状态"),
)

/** Accept presentation differences only. Never fill a missing section with generated text. */
internal fun normalizeCheckpoint(raw: String): String? {
    val lines = raw.trim().removePrefix("\uFEFF").trim().lines().toMutableList()
    if (lines.size > 2 && lines.first().lowercase() in setOf("```", "```md", "```markdown", "```text") &&
        lines.last().trim() == "```") {
        lines.removeAt(lines.lastIndex)
        lines.removeAt(0)
    }
    val body = Array(summarySections.size) { mutableListOf<String>() }
    var index = -1
    var marker = false
    for (line in lines) {
        val trimmed = line.trim()
        if (trimmed.isBlank()) continue
        val name = trimmed.trimStart('#').trim().trim('*').trim().trimEnd(':', '：').trim().trim('*')
            .replace(Regex("""^[1-7][.)、：:]\s*"""), "").trim()
        if (name.equals(SUMMARY_MARKER, true) || name == "[之前对话摘要]" || name == "[对话摘要]") {
            if (marker || index >= 0) return null
            marker = true
            continue
        }
        val section = summarySections.indices.firstOrNull {
            name.equals(summarySections[it], true) || name in translatedSections[it]
        }
        if (section != null) {
            if (section != index + 1) return null
            index = section
        } else {
            if (index < 0) return null
            body[index].add(line.trimEnd())
        }
    }
    if (body.any { it.isEmpty() }) return null
    return buildString {
        append(SUMMARY_MARKER)
        for ((i, title) in summarySections.withIndex()) {
            append("\n## ").append(title).append('\n').append(body[i].joinToString("\n"))
        }
    }
}

internal fun compressionContextRejected(detail: String): Boolean =
    listOf("context_length_exceeded", "maximum context length", "context window exceeded",
        "input is too long", "prompt is too long", "too many input tokens", "request entity too large",
        "context length exceeded", "超出上下文", "上下文长度超限").any { detail.contains(it, true) }

/** A sent request may have completed even if its response was lost. Never replay it automatically. */
internal class CompressionUnknownDispatchException(detail: String, val runtimeTaskId: String? = null) :
    IllegalStateException("compression_unknown_dispatch $detail")

/** Recognize status only at the transport-generated prefix, never words in a remote body. */
internal fun compressionDispatchAmbiguous(error: Throwable): Boolean {
    val message = error.message.orEmpty()
    val status = Regex("""^(?:Failed to get response: ([45]\d\d)(?:\s|$)|Provider request failed \(([45]\d\d)\)$)""")
        .find(message)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }?.toIntOrNull()
    // 408/409 can conceal an in-flight request. A 5xx can occur after a charge.
    // A parsed "rate limit" or "context too long" body on its own is not proof of rejection.
    return status == null || status !in 400..499 || status in setOf(408, 409)
}

/** Only permit known classifications and numeric HTTP status into durable diagnostic facts. */
internal fun compressionProviderFailureDetail(error: Throwable): String {
    val detail = error.message.orEmpty()
    val type = error.javaClass.simpleName
    val status = Regex("""(?i)\b(?:failed to get response|http(?: error)?|status(?: code)?|code)\s*[:= ]+([45]\d\d)\b""")
        .find(detail)?.groupValues?.get(1)
    val category = when {
        compressionContextRejected(detail) || status == "413" -> "context_length_exceeded"
        status in setOf("401", "403") || detail.contains("unauthorized", true) -> "authentication_failed"
        status == "402" || detail.contains("insufficient balance", true) -> "insufficient balance"
        status == "429" || detail.contains("rate limit", true) -> "rate limit"
        detail.contains("model", true) &&
            (detail.contains("not found", true) || detail.contains("unavailable", true)) -> "model unavailable"
        error is java.net.SocketTimeoutException || detail.contains("timeout", true) ||
            detail.contains("timed out", true) -> "network timeout"
        error is java.io.IOException -> "network connection failure"
        detail.contains("choices is null", true) || detail.contains("message is null", true) ->
            "response_missing_message"
        detail.contains("后台任务收到聊天上下文") -> "compression_context_policy"
        else -> "request_or_response_failure"
    }
    return buildString {
        append("compression_provider ").append(type).append(' ').append(category)
        status?.let { append(" HTTP ").append(it) }
    }
}

/** Keep every character of the selected prefix. Prefer message or line boundaries over splitting a line. */
internal fun compressionEnd(text: String, start: Int, budget: Int): Int {
    var end = start
    var lastLine = start
    var lastMessage = start
    var units = 0L
    while (end < text.length) {
        val cp = text.codePointAt(end)
        val width = Character.charCount(cp)
        units += if (cp < 128) 1 else 4 * width
        if (units > 4L * budget) break
        end += width
        if (cp == 10) {
            lastLine = end
            if (text.startsWith("[user]\n", end) || text.startsWith("[assistant]\n", end)) lastMessage = end
        }
    }
    if (end == text.length) return end
    val half = start + (end - start) / 2
    return when {
        lastMessage > half -> lastMessage
        lastLine > half -> lastLine
        else -> end
    }
}

/** Run inside a single selected route. No intermediate checkpoint can be committed to chat. */
internal suspend fun recoverCompression(
    transcript: String,
    contextLength: Int,
    maxOutputTokens: Int?,
    instructionTokens: Int,
    estimate: (String) -> Int,
    requestedOutputLimit: Int? = null,
    summaryTargetTokens: Int = 1_600,
    generate: suspend (text: String, output: Int, pass: CompressionPass) -> String,
): String {
    check(transcript.isNotBlank()) { "compression_empty_source" }
    val window = contextLength.takeIf { it > 0 } ?: 65536
    val configuredMaximum = maxOutputTokens?.takeIf { it > 0 } ?: 8192
    // User request allowance is distinct from the desired visible summary length.
    val ceiling = minOf(configuredMaximum, requestedOutputLimit?.coerceAtLeast(0) ?: Int.MAX_VALUE,
        131_072, window / 3, window - instructionTokens - 1024)
    val target = summaryTargetTokens.coerceIn(256, 3_072)
    val compactThreshold = minOf(3_072, target + maxOf(256, target / 4))
    var output = if (requestedOutputLimit != null) ceiling else minOf(ceiling, 8192)
    fun availableInput() = window - output - instructionTokens - 512
    check(output >= 256 && availableInput() >= 512) { "compression_window_small" }
    var offset = 0
    var rolling = ""
    var chunkLimit = 96000
    var reductions = 0
    var calls = 0
    var formatRetryUsed = false
    var outputRecoveries = 0
    suspend fun call(text: String, pass: CompressionPass): String {
        currentCoroutineContext().ensureActive()
        check(++calls <= 24) { "compression_call_limit" }
        return generate(text, output, pass)
    }
    while (offset < transcript.length) {
        currentCoroutineContext().ensureActive()
        val prior = if (rolling.isEmpty()) "" else "[previous summary]\n$rolling\n[continued transcript]\n"
        val remaining = minOf(chunkLimit, availableInput() - estimate(prior))
        check(remaining >= 256) { "compression_window_small" }
        val end = compressionEnd(transcript, offset, remaining)
        check(end > offset) { "compression_window_small" }
        val input = prior + transcript.substring(offset, end)
        var compacting = false
        try {
            val raw = call(input, if (outputRecoveries > 0) CompressionPass.OUTPUT_RETRY else CompressionPass.SUMMARY)
            var valid = normalizeCheckpoint(raw)
            if (valid == null && !formatRetryUsed) {
                // Never repair a structurally incomplete draft from itself; repeat the same evidence once.
                formatRetryUsed = true
                val retry = call(input, CompressionPass.FORMAT_RETRY)
                valid = normalizeCheckpoint(retry)
                if (valid == null) error(if (retry.isBlank()) "compression_empty_response" else "compression_invalid_format")
            }
            if (valid == null) error(if (raw.isBlank()) "compression_empty_response" else "compression_invalid_format")
            if (estimate(valid) > compactThreshold) {
                // Only compact a validated draft, never re-send original evidence to trim it.
                compacting = true
                val compact = "[previous summary]\n$valid"
                check(estimate(compact) <= availableInput()) { "compression_oversize" }
                val reply = try {
                    call(compact, CompressionPass.COMPACT)
                } catch (failure: CompressionOutputInterrupted) {
                    // This is a separate short draft, not the original transcript.
                    // Permit one recovery, using only the configured ceiling.
                    if (outputRecoveries >= 3) throw failure
                    outputRecoveries++
                    output = ceiling
                    check(estimate(compact) <= availableInput()) { "compression_oversize" }
                    call(compact, CompressionPass.COMPACT_OUTPUT_RETRY)
                }
                valid = normalizeCheckpoint(reply) ?: error("compression_invalid_format")
                check(estimate(valid) <= 3072) { "compression_oversize" }
            }
            rolling = valid
            offset = end
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            if (compacting || failure is CompressionUnknownDispatchException) throw failure
            val consumed = estimate(transcript.substring(offset, end))
            if (failure is CompressionOutputInterrupted) {
                // A shorter material slice can reduce total generation/reasoning without
                // discarding any evidence. Offset does not advance until a validated result.
                if (outputRecoveries >= 3) throw failure
                val first = outputRecoveries == 0
                outputRecoveries++
                if (output < ceiling) {
                    output = ceiling
                } else if (consumed > 512) {
                    chunkLimit = minOf(chunkLimit, consumed / 2)
                } else if (!first) throw failure
                // Small evidence gets one concise retry at the same cap, not endless replays.
                continue
            }
            // A smaller request is useful only for explicit input overflow, never auth/network.
            if (reductions >= 3 || !compressionContextRejected(failure.message.orEmpty()) || consumed <= 512) throw failure
            reductions++
            chunkLimit = minOf(chunkLimit, consumed / 2)
        }
    }
    return rolling
}

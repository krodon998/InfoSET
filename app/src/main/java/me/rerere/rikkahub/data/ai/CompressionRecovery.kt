package me.rerere.rikkahub.data.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal const val SUMMARY_MARKER = "[Summary of previous conversation]"
internal val summarySections = listOf(
    "User Goals", "Key Context", "Decisions and Conclusions", "Tool Results and Artifacts",
    "Errors and Resolutions", "Open Items", "Current State",
)

internal enum class CompressionPass { SUMMARY, FORMAT_RETRY, COMPACT }

internal class CompressionOutputInterrupted(detail: String = "") : IllegalStateException("compression_output_truncated $detail".trim())

internal fun compressionOutputInterrupted(reason: String?): Boolean = reason?.lowercase() in setOf(
    "length", "max_tokens", "max_output_tokens",
)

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
    generate: suspend (text: String, output: Int, pass: CompressionPass) -> String,
): String {
    check(transcript.isNotBlank()) { "compression_empty_source" }
    val window = contextLength.takeIf { it > 0 } ?: 65536
    val output = minOf(maxOutputTokens?.takeIf { it > 0 } ?: 8192, 8192, window / 3)
    // Reserve room for the format-retry instruction and provider framing.
    val room = window - output - instructionTokens - 512
    check(output >= 256 && room >= 512) { "compression_window_small" }
    var offset = 0
    var rolling = ""
    var limit = minOf(room, 96000)
    var reductions = 0
    var calls = 0
    var formatRetryUsed = false
    suspend fun call(text: String, pass: CompressionPass): String {
        currentCoroutineContext().ensureActive()
        check(++calls <= 24) { "compression_call_limit" }
        return generate(text, output, pass)
    }
    while (offset < transcript.length) {
        currentCoroutineContext().ensureActive()
        val prior = if (rolling.isEmpty()) "" else "[previous summary]\n$rolling\n[continued transcript]\n"
        val remaining = limit - estimate(prior)
        check(remaining >= 256) { "compression_window_small" }
        val end = compressionEnd(transcript, offset, remaining)
        check(end > offset) { "compression_window_small" }
        val input = prior + transcript.substring(offset, end)
        val raw = try {
            call(input, CompressionPass.SUMMARY)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            if (failure is CompressionOutputInterrupted) {
                if (formatRetryUsed) throw failure
                formatRetryUsed = true
                // Hidden reasoning may consume the output allowance. Replay only this chunk,
                // once, asking for a shorter complete summary.
                call(input, CompressionPass.FORMAT_RETRY)
            } else {
                // A smaller request is useful only for explicit input overflow, never auth/network.
                if (reductions >= 3 || !compressionContextRejected(failure.message.orEmpty())) throw failure
                val consumed = estimate(transcript.substring(offset, end))
                if (consumed <= 512) throw failure
                reductions++
                limit = estimate(prior) + consumed / 2
                continue
            }
        }
        var valid = normalizeCheckpoint(raw)
        if (valid == null && !formatRetryUsed) {
            // A malformed draft may omit facts. Retry the exact evidence, not the malformed draft.
            formatRetryUsed = true
            val retry = call(input, CompressionPass.FORMAT_RETRY)
            valid = normalizeCheckpoint(retry)
            if (valid == null) error(if (retry.isBlank()) "compression_empty_response" else "compression_invalid_format")
        }
        if (valid == null) error(if (raw.isBlank()) "compression_empty_response" else "compression_invalid_format")
        if (estimate(valid) > 3072) {
            // Compact only the validated draft once. Never bill another pass over the complete transcript.
            check(estimate(valid) <= room) { "compression_oversize" }
            valid = normalizeCheckpoint(call("[previous summary]\n$valid", CompressionPass.COMPACT))
                ?: error("compression_invalid_format")
            check(estimate(valid) <= 3072) { "compression_oversize" }
        }
        rolling = valid
        offset = end
    }
    return rolling
}

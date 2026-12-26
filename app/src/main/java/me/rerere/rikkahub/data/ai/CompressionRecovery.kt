package me.rerere.rikkahub.data.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal const val SUMMARY_MARKER = "[Summary of previous conversation]"
internal val summarySections = listOf(
    "User Goals", "Key Context", "Decisions and Conclusions", "Tool Results and Artifacts",
    "Errors and Resolutions", "Open Items", "Current State",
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
    generate: suspend (text: String, output: Int, repair: Boolean) -> String,
): String {
    check(transcript.isNotBlank()) { "compression_empty_source" }
    val window = contextLength.takeIf { it > 0 } ?: 65536
    val output = minOf(maxOutputTokens?.takeIf { it > 0 } ?: 8192, 8192, window / 3)
    val room = window - output - instructionTokens - 384
    check(output >= 256 && room >= 512) { "compression_window_small" }
    var offset = 0
    var rolling = ""
    var limit = minOf(room, 96000)
    var reductions = 0
    var calls = 0
    while (offset < transcript.length) {
        currentCoroutineContext().ensureActive()
        val prior = if (rolling.isEmpty()) "" else "[previous summary]\n$rolling\n[continued transcript]\n"
        val remaining = limit - estimate(prior)
        check(remaining >= 256 && ++calls <= 24) { "compression_window_small" }
        val end = compressionEnd(transcript, offset, remaining)
        check(end > offset) { "compression_window_small" }
        val raw = try {
            generate(prior + transcript.substring(offset, end), output, false)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            // A smaller request is useful only for explicit input overflow, never for auth/network errors.
            if (reductions >= 3 || !compressionContextRejected(failure.message.orEmpty())) throw failure
            val consumed = estimate(transcript.substring(offset, end))
            if (consumed <= 512) throw failure
            reductions++
            limit = estimate(prior) + consumed / 2
            continue
        }
        check(raw.isNotBlank()) { "compression_empty_response" }
        var valid = normalizeCheckpoint(raw) ?: error("compression_invalid_format")
        if (estimate(valid) > 3072) {
            // Compact only the validated draft once. Never bill another pass over the complete transcript.
            check(estimate(valid) <= room) { "compression_oversize" }
            currentCoroutineContext().ensureActive()
            valid = normalizeCheckpoint(generate("[previous summary]\n$valid", output, true))
                ?: error("compression_invalid_format")
            check(estimate(valid) <= 3072) { "compression_oversize" }
        }
        rolling = valid
        offset = end
    }
    return rolling
}

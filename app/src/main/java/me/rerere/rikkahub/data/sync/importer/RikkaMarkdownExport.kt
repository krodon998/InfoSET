package me.rerere.rikkahub.data.sync.importer

import java.security.MessageDigest
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.ui.UIMessagePart

internal data class RikkaMarkdownExport(val title: String, val window: String, val rows: List<ArchiveInputMessage>)

internal fun archiveSha256(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(Locale.ROOT, it) }

private val rikkaToolHeader = Regex("""^\*\*Tool\*\*: `([^`]+)`$""")
private val rikkaToolCallId = Regex("""^- Call ID: `([^`]*)`$""")
private val rikkaToolImage = Regex("""^!\[Tool Image]\((.+)\)$""")
private val rikkaToolDocument = Regex("""^\[Document: (.+)]\((.+)\)$""")
private val rikkaToolVideo = Regex("""^\[Video]\((.+)\)$""")
private val rikkaToolAudio = Regex("""^\[Audio]\((.+)\)$""")

private data class ParsedTool(val part: UIMessagePart.Tool, val nextIndex: Int)

private fun fencedBlock(lines: List<String>, start: Int, language: String): Pair<String, Int>? {
    val opening = lines.getOrNull(start)?.trim() ?: return null
    val marker = opening.takeWhile { it == '`' || it == '~' }
    if (marker.length < 3 || marker.any { it != marker.first() }) return null
    if (opening.removePrefix(marker).trim() != language) return null
    var index = start + 1
    while (index < lines.size) {
        val candidate = lines[index].trim()
        if (candidate.length >= marker.length && candidate.all { it == marker.first() }) {
            return lines.subList(start + 1, index).joinToString("\n") to (index + 1)
        }
        index++
    }
    return null
}

private fun parseRikkaTool(lines: List<String>, start: Int): ParsedTool? {
    val tool = rikkaToolHeader.matchEntire(lines.getOrNull(start).orEmpty()) ?: return null
    var index = start + 1
    val callId = rikkaToolCallId.matchEntire(lines.getOrNull(index).orEmpty())?.groupValues?.get(1).orEmpty()
    if (callId.isNotEmpty() || rikkaToolCallId.matches(lines.getOrNull(index).orEmpty())) index++
    if (lines.getOrNull(index) != "Input:") return null
    index++
    val input = fencedBlock(lines, index, "json") ?: return null
    index = input.second

    val output = mutableListOf<UIMessagePart>()
    if (lines.getOrNull(index) == "Output:") {
        index++
        while (index < lines.size) {
            val line = lines[index]
            if (line.isBlank() || rikkaToolHeader.matches(line)) break

            val text = fencedBlock(lines, index, "text")
            if (text != null) {
                output += UIMessagePart.Text(text.first)
                index = text.second
                continue
            }

            if (line.startsWith(">")) {
                val reasoning = mutableListOf<String>()
                while (index < lines.size && lines[index].startsWith(">")) {
                    reasoning += lines[index].removePrefix(">").removePrefix(" ")
                    index++
                }
                val archivedAt = kotlin.time.Instant.fromEpochMilliseconds(0)
                output += UIMessagePart.Reasoning(
                    reasoning = reasoning.joinToString("\n"),
                    createdAt = archivedAt,
                    finishedAt = archivedAt,
                )
                continue
            }

            val image = rikkaToolImage.matchEntire(line)
            if (image != null) {
                output += UIMessagePart.Image(image.groupValues[1])
                index++
                continue
            }
            val document = rikkaToolDocument.matchEntire(line)
            if (document != null) {
                output += UIMessagePart.Document(url = document.groupValues[2], fileName = document.groupValues[1])
                index++
                continue
            }
            val video = rikkaToolVideo.matchEntire(line)
            if (video != null) {
                output += UIMessagePart.Video(video.groupValues[1])
                index++
                continue
            }
            val audio = rikkaToolAudio.matchEntire(line)
            if (audio != null) {
                output += UIMessagePart.Audio(audio.groupValues[1])
                index++
                continue
            }

            val plain = mutableListOf<String>()
            while (index < lines.size && lines[index].isNotBlank() &&
                !rikkaToolHeader.matches(lines[index]) &&
                fencedBlock(lines, index, "text") == null &&
                !lines[index].startsWith(">") &&
                rikkaToolImage.matchEntire(lines[index]) == null &&
                rikkaToolDocument.matchEntire(lines[index]) == null &&
                rikkaToolVideo.matchEntire(lines[index]) == null &&
                rikkaToolAudio.matchEntire(lines[index]) == null
            ) {
                plain += lines[index]
                index++
            }
            if (plain.isNotEmpty()) output += UIMessagePart.Text(plain.joinToString("\n"))
        }
    }
    while (index < lines.size && lines[index].isBlank()) index++
    return ParsedTool(
        UIMessagePart.Tool(
            toolCallId = callId,
            toolName = tool.groupValues[1],
            input = input.first,
            output = output,
        ),
        index,
    )
}

/**
 * Restore the structured Tool parts emitted by RikkaHub's Markdown exporter.
 * Text outside tool blocks remains ordinary message text, so imported history can use the same gear-card renderer
 * without treating the Markdown scaffolding itself as chat content.
 */
internal fun parseRikkaMarkdownParts(body: String): List<UIMessagePart> {
    if (body.isEmpty()) return emptyList()
    val lines = body.replace("\r\n", "\n").lines()
    val parts = mutableListOf<UIMessagePart>()
    val text = mutableListOf<String>()

    fun flushText() {
        val value = text.joinToString("\n").trim('\n')
        if (value.isNotEmpty()) parts += UIMessagePart.Text(value)
        text.clear()
    }

    var index = 0
    while (index < lines.size) {
        val parsed = parseRikkaTool(lines, index)
        if (parsed == null) {
            text += lines[index]
            index++
        } else {
            flushText()
            parts += parsed.part
            index = parsed.nextIndex
        }
    }
    flushText()
    return parts.ifEmpty { listOf(UIMessagePart.Text(body)) }
}

/** Reads the Markdown emitted by ChatExportSheet. The export header clock is never a message clock. */
internal fun parseRikkaMarkdown(
    text: String, filename: String, hash: String, zone: ZoneId, locale: Locale,
): RikkaMarkdownExport {
    val lines = text.trimStart('\uFEFF').replace("\r\n", "\n").lines()
    require(lines.first().startsWith("# ")) { "文件缺少 RikkaHub 窗口标题" }
    val title = lines.first().removePrefix("# ").trim()
    // Current exports include a per-message timestamp; legacy RikkaHub exports used **User**:/ **Assistant**:.
    // The export banner is a file export time, never a message timestamp.
    val header = Regex("""^\*\*(User|Assistant)\*\*(?: · \*(.+)\*)?:$""")
    val formats = listOf(locale, Locale.CHINA, Locale.US, Locale.UK).distinct()
        .map { DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM).withLocale(it) } +
        listOf(DateTimeFormatter.ISO_LOCAL_DATE_TIME, DateTimeFormatter.ofPattern("yyyy-M-d H:mm:ss"))
    var active: MatchResult? = null
    var start = 0
    var fence: String? = null
    var separator = -1
    val rows = mutableListOf<ArchiveInputMessage>()
    var legacyIdentityContent: String? = null
    fun finish(end: Int) {
        val match = active ?: return
        val sourceTime = match.groupValues.getOrNull(2)?.takeIf(String::isNotBlank)
        val localTime = sourceTime?.let { raw ->
            formats.firstNotNullOfOrNull { format ->
                runCatching { LocalDateTime.parse(raw, format) }.getOrNull()
            } ?: error("无法识别原始消息时间：$raw。请指定导出的语言地区。")
        }
        val sequence = rows.size + 1L
        val body = lines.subList(start, end).joinToString("\n").trim('\n')
        if (legacyIdentityContent == null) legacyIdentityContent = body
        val parts = parseRikkaMarkdownParts(body)
        val visibleText = parts.filterIsInstance<UIMessagePart.Text>().joinToString("\n\n") { it.text }
        rows += ArchiveInputMessage(
            sequence = sequence,
            role = match.groupValues[1].lowercase(Locale.ROOT),
            content = visibleText,
            sourceMessageId = sequence.toString(),
            occurredAt = localTime?.atZone(zone)?.toInstant()?.toEpochMilli(),
            timePrecision = if (localTime == null) "UNKNOWN" else "EXACT",
            sourceTime = sourceTime,
            parentId = rows.lastOrNull()?.sourceMessageId,
            metadata = buildJsonObject {
                put("filename", filename)
                put("sha256", hash)
                put("timezone", zone.id)
            },
            toolRefs = parts.filterIsInstance<UIMessagePart.Tool>()
                .map { it.toolCallId.ifBlank { it.toolName } },
            parts = parts,
        )
    }
    for (i in 1 until lines.size) {
        val line = lines[i]
        val token = line.trimStart().takeWhile { it == '`' || it == '~' }
        val open = fence
        if (open != null) {
            if (line.trim().all { it == open.first() } && line.trim().length >= open.length) fence = null
            continue
        }
        if (token.length >= 3 && token.all { it == token.first() }) {
            fence = token
            separator = -1
            continue
        }
        if (line == "---") {
            separator = i
        } else if (line.isNotBlank()) {
            val match = header.matchEntire(line)
            if (match != null && (active == null || separator >= start)) {
                finish(separator)
                active = match
                start = i + 1
            }
            separator = -1
        }
    }
    finish(if (separator >= start) separator else lines.size)
    require(rows.isNotEmpty()) { "未找到 RikkaHub 导出的消息" }
    val first = rows.first()
    // Keep the pre-structured-import identity byte-for-byte so a file already imported by an older build
    // still resolves to the same stable window after Tool blocks become first-class parts.
    val identity = listOf(title, first.role, first.sourceTime.orEmpty(), requireNotNull(legacyIdentityContent))
        .joinToString("") { "${it.length}:$it" }
    return RikkaMarkdownExport(title, archiveSha256(identity.toByteArray(Charsets.UTF_8)), rows)
}

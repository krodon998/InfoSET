package me.rerere.rikkahub.data.sync.importer

import java.security.MessageDigest
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal data class RikkaMarkdownExport(val title: String, val window: String, val rows: List<ArchiveInputMessage>)

internal fun archiveSha256(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(Locale.ROOT, it) }

/** Reads the Markdown emitted by ChatExportSheet. The export header clock is never a message clock. */
internal fun parseRikkaMarkdown(
    text: String, filename: String, hash: String, zone: ZoneId, locale: Locale,
): RikkaMarkdownExport {
    val lines = text.trimStart('\uFEFF').replace("\r\n", "\n").lines()
    require(lines.first().startsWith("# ")) { "文件缺少 RikkaHub 窗口标题" }
    val title = lines.first().removePrefix("# ").trim()
    val header = Regex("""^\*\*(User|Assistant)\*\* · \*(.+)\*:$""")
    val formats = listOf(locale, Locale.CHINA, Locale.US, Locale.UK).distinct()
        .map { DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM).withLocale(it) } +
        listOf(DateTimeFormatter.ISO_LOCAL_DATE_TIME, DateTimeFormatter.ofPattern("yyyy-M-d H:mm:ss"))
    var active: MatchResult? = null
    var start = 0
    var fence: String? = null
    var separator = -1
    val rows = mutableListOf<ArchiveInputMessage>()
    fun finish(end: Int) {
        val match = active ?: return
        val sourceTime = match.groupValues[2]
        val localTime = formats.firstNotNullOfOrNull { format ->
            runCatching { LocalDateTime.parse(sourceTime, format) }.getOrNull()
        } ?: error("无法识别原始消息时间：$sourceTime。请指定导出的语言地区。")
        val sequence = rows.size + 1L
        rows += ArchiveInputMessage(sequence, match.groupValues[1].lowercase(Locale.ROOT),
            lines.subList(start, end).joinToString("\n").trim('\n'), sequence.toString(),
            localTime.atZone(zone).toInstant().toEpochMilli(), "EXACT", sourceTime,
            parentId = rows.lastOrNull()?.sourceMessageId,
            metadata = buildJsonObject { put("filename", filename); put("sha256", hash); put("timezone", zone.id) })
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
    val identity = listOf(title, first.role, first.sourceTime.orEmpty(), first.content)
        .joinToString("") { "${it.length}:$it" }
    return RikkaMarkdownExport(title, archiveSha256(identity.toByteArray(Charsets.UTF_8)), rows)
}

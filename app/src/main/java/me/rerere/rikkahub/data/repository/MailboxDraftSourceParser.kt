package me.rerere.rikkahub.data.repository

import java.time.LocalDate
import java.time.ZoneId
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal data class ParsedMailboxDraftSource(
    val title: String,
    val body: String,
    val writtenAt: Long?,
    val authorLabel: String?,
    val externalId: String,
    val contentHash: String,
    val metadata: kotlinx.serialization.json.JsonObject,
)

private val mailboxDraftWritten = Regex("""^>\s*写于[：:]\s*(\d{4}-\d{2}-\d{2})\s*$""")
private val mailboxDraftAuthor = Regex("""^>\s*作者[：:]\s*(.+?)\s*$""")
private val mailboxDraftOpenHint = Regex("""^>\s*(?:打开时间|开启时间|开启日|开启日期)[：:]\s*(.+?)\s*$""")

/**
 * Generic Markdown letter parser. It understands semantic header metadata and never uses a repository path
 * as object identity. Unknown metadata stays outside the body only while it is part of the leading quote block.
 */
internal fun parseMailboxDraftMarkdown(
    text: String,
    fallbackTitle: String = "未命名草稿",
    zone: ZoneId = ZoneId.of("Asia/Shanghai"),
): ParsedMailboxDraftSource {
    val normalized = text.trimStart('\uFEFF').replace("\r\n", "\n")
    val lines = normalized.lines()
    val firstContent = lines.indexOfFirst { it.isNotBlank() }
    require(firstContent >= 0) { "Draft source is empty" }

    val heading = lines[firstContent].trim()
    val title = heading.takeIf { it.startsWith("# ") }?.removePrefix("# ")?.trim()
        ?.takeIf(String::isNotEmpty) ?: fallbackTitle.trim().ifBlank { "未命名草稿" }
    var index = if (heading.startsWith("# ")) firstContent + 1 else firstContent
    while (index < lines.size && lines[index].isBlank()) index++

    var writtenDate: String? = null
    var author: String? = null
    var openHint: String? = null
    while (index < lines.size && lines[index].trimStart().startsWith(">")) {
        val line = lines[index].trim()
        mailboxDraftWritten.matchEntire(line)?.let { writtenDate = it.groupValues[1] }
        mailboxDraftAuthor.matchEntire(line)?.let { author = it.groupValues[1].trim() }
        mailboxDraftOpenHint.matchEntire(line)?.let { openHint = it.groupValues[1].trim() }
        index++
    }
    while (index < lines.size && lines[index].isBlank()) index++
    val body = lines.drop(index).joinToString("\n").trim()
    require(body.isNotBlank()) { "Draft source has no letter body" }

    val writtenAt = writtenDate?.let {
        LocalDate.parse(it).atStartOfDay(zone).toInstant().toEpochMilli()
    }
    val semanticIdentity = listOf(title, writtenDate.orEmpty(), author.orEmpty())
        .joinToString("") { "${it.length}:$it" }
    val metadata = buildJsonObject {
        writtenDate?.let { put("writtenDate", it) }
        author?.let { put("author", it) }
        openHint?.let { put("openHint", it) }
    }
    return ParsedMailboxDraftSource(
        title = title,
        body = body,
        writtenAt = writtenAt,
        authorLabel = author,
        externalId = mailboxContentHash("mailbox-draft-source:$semanticIdentity"),
        contentHash = mailboxContentHash(normalized),
        metadata = metadata,
    )
}

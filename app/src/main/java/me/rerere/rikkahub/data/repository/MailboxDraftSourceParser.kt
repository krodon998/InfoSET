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
    val recipientLabel: String?,
    val externalId: String,
    val contentHash: String,
    val metadata: kotlinx.serialization.json.JsonObject,
)

private val mailboxDraftWritten = Regex("""^>\s*写于[：:]\s*(\d{4}-\d{2}-\d{2})\s*$""")
private val mailboxDraftAuthor = Regex("""^>\s*(?:作者|寄件人|From)[：:]\s*(.+?)\s*$""", RegexOption.IGNORE_CASE)
private val mailboxDraftRecipient = Regex("""^>\s*(?:收件人|致|To)[：:]\s*(.+?)\s*$""", RegexOption.IGNORE_CASE)
private val mailboxDraftOpenHint = Regex("""^>\s*(?:打开时间|开启时间|开启日|开启日期)[：:]\s*(.+?)\s*$""")

/**
 * Generic Markdown letter parser. It understands semantic header metadata and never uses a repository path
 * as object identity. Only recognized leading metadata is removed; a real opening blockquote stays in the body.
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
    var recipient: String? = null
    var openHint: String? = null
    while (index < lines.size && lines[index].trimStart().startsWith(">")) {
        val line = lines[index].trim()
        when {
            mailboxDraftWritten.matches(line) -> writtenDate = mailboxDraftWritten.matchEntire(line)!!.groupValues[1]
            mailboxDraftAuthor.matches(line) -> author = mailboxDraftAuthor.matchEntire(line)!!.groupValues[1].trim()
            mailboxDraftRecipient.matches(line) -> recipient = mailboxDraftRecipient.matchEntire(line)!!.groupValues[1].trim()
            mailboxDraftOpenHint.matches(line) -> openHint = mailboxDraftOpenHint.matchEntire(line)!!.groupValues[1].trim()
            else -> break // A genuine opening blockquote is part of the original letter, not metadata.
        }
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
        recipient?.let { put("recipient", it) }
        openHint?.let { put("openHint", it) }
    }
    return ParsedMailboxDraftSource(
        title = title,
        body = body,
        writtenAt = writtenAt,
        authorLabel = author,
        recipientLabel = recipient,
        externalId = mailboxContentHash("mailbox-draft-source:$semanticIdentity"),
        contentHash = mailboxContentHash(normalized),
        metadata = metadata,
    )
}

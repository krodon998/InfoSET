package me.rerere.rikkahub.data.sync.importer

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID
import kotlin.uuid.Uuid
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.ArchiveTimePrecision
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessageAnnotation
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.withStablePartIds
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.data.archive.unwrapGitHubArchiveQuoteEnvelope
import me.rerere.rikkahub.data.repository.GitHubTextFile

internal enum class GitHubArchiveKind(val folder: String, val frontend: String) {
    DEEPSEEK("C端精选原文", "DeepSeek"), RIKKAHUB("RikkaHub原文", "RikkaHub")
}

internal object GitHubArchiveMarkdown {
    private val fileLink = Regex("""\]\(([^()/]+\.md)\)""")
    private val volumeName = Regex("""^(\d+)[A-Z]?-.*\.md$""")
    private val dayHeading = Regex("""^## (\d{4}-\d\d-\d\d)$""")
    private val timedSpeaker = Regex("""^### (隐|小D（旧回复）) · (\d\d:\d\d) · #(\d+)$""")
    private val speaker = Regex("""^\*\*(隐|Aire)\*\*：$""")
    private val beijing = ZoneId.of("Asia/Shanghai")

    fun index(text: String): Map<String, List<String>> =
        text.lineSequence().filter { it.startsWith('|') }.flatMap { line ->
            fileLink.findAll(line).map { it.groupValues[1] }
        }.distinct().groupBy { path ->
            requireNotNull(volumeName.matchEntire(path)) { "未识别的归档卷名" }.groupValues[1]
        }.also { require(it.isNotEmpty()) { "未找到原窗口索引" } }

    fun candidateIndexes(paths: Set<String>): List<String> {
        val directories = paths.asSequence().filter { volumeName.matches(it.substringAfterLast('/')) }
            .map { it.substringBeforeLast('/', "") }.toSet()
        return paths.filter { it.substringAfterLast('/').equals("README.md", ignoreCase = true) &&
            it.substringBeforeLast('/', "") in directories }.sorted()
    }

    private data class Entry(val number: Long, val role: MessageRole, val time: Instant?,
        val path: String, val blob: String, val body: String)

    private fun parse(kind: GitHubArchiveKind, file: GitHubTextFile): List<Entry> {
        val lines = file.text.replace("\r\n", "\n").split('\n')
        val entries = mutableListOf<Entry>()
        var date: LocalDate? = null
        var active: Entry? = null
        var start = 0
        fun finish(end: Int, separator: Boolean) {
            val entry = active ?: return
            var body = lines.subList(start, end).joinToString("\n").trim('\n')
            if (separator) body = body.removeSuffix("\n---").trimEnd('\n')
            if (kind == GitHubArchiveKind.DEEPSEEK) body = unwrapGitHubArchiveQuoteEnvelope(body)
            entries += entry.copy(body = body)
            active = null
        }
        for ((i, line) in lines.withIndex()) {
            val heading = line.trimEnd()
            if (kind == GitHubArchiveKind.DEEPSEEK) {
                val day = dayHeading.matchEntire(heading)
                if (day != null && lines.asSequence().drop(i + 1).firstOrNull { it.isNotBlank() }
                        ?.let { timedSpeaker.matches(it.trimEnd()) } == true) {
                    finish(i, false)
                    date = LocalDate.parse(day.groupValues[1])
                    continue
                }
            }
            val match = (if (kind == GitHubArchiveKind.DEEPSEEK) timedSpeaker else speaker)
                .matchEntire(heading) ?: continue
            if (kind == GitHubArchiveKind.RIKKAHUB && active != null) {
                var before = i - 1
                while (before >= start && lines[before].isBlank()) before--
                if (before < start || lines[before].trim() != "---") continue
            }
            finish(i, kind == GitHubArchiveKind.RIKKAHUB)
            val timed = kind == GitHubArchiveKind.DEEPSEEK
            val time = if (timed) requireNotNull(date).atTime(LocalTime.parse(match.groupValues[2]))
                .atZone(beijing).toInstant() else null
            val number = if (timed) match.groupValues[3].toLong() else entries.size + 1L
            val role = if (match.groupValues[1] == "隐") MessageRole.USER else MessageRole.ASSISTANT
            active = Entry(number, role, time, file.path, file.sha, "")
            start = i + 1
        }
        finish(lines.size, false)
        require(entries.isNotEmpty()) { "原文中未找到可识别的消息" }
        return entries
    }

    fun conversation(
        kind: GitHubArchiveKind, window: String, files: List<GitHubTextFile>, assistantId: Uuid,
        repository: String = "krodon998/Aire-memory", collectionId: String = "$repository/${kind.folder}",
        revision: String? = null, operationId: String? = null, importedAt: Long? = null,
    ): Conversation {
        val raw = files.flatMap { parse(kind, it) }
        val entries = when (kind) {
            GitHubArchiveKind.DEEPSEEK -> raw.sortedBy { it.number }
            GitHubArchiveKind.RIKKAHUB -> raw.mapIndexed { index, entry -> entry.copy(number = index + 1L) }
        }
        require(entries.zipWithNext().all { (a, b) -> a.number < b.number }) { "窗口内消息编号重复" }
        val title = files.first().text.lineSequence().first().removePrefix("# ").substringBefore("（第 1/").trim()
        val originId = "$collectionId/$window"
        val key = "$assistantId:$originId"
        val nodes = entries.mapIndexed { i, entry ->
            val number = entry.number.toString()
            val messageParts = if (kind == GitHubArchiveKind.RIKKAHUB) {
                parseRikkaMarkdownParts(entry.body)
            } else {
                listOf(UIMessagePart.Text(entry.body))
            }
            val message = UIMessage(
                id = uuid("$key/message/$number"), role = entry.role,
                parts = messageParts,
                createdAt = kotlin.time.Instant.fromEpochMilliseconds(entry.time?.toEpochMilli() ?: 0)
                    .toLocalDateTime(TimeZone.currentSystemDefault()),
                annotations = listOf(UIMessageAnnotation.ArchiveOrigin(
                    source = "github", frontend = kind.frontend, sourceConversationId = originId,
                    sourceConversationTitle = title, sourceMessageId = number, sourceNodeId = number,
                    sourceParentNodeId = entries.getOrNull(i - 1)?.number?.toString(),
                    sourceChildNodeIds = listOfNotNull(entries.getOrNull(i + 1)?.number?.toString()),
                    selectedBranch = true, sourceOrder = entry.number,
                    sourceTime = entry.time?.toString(), sourceTimeEpochMillis = entry.time?.toEpochMilli(),
                    sourceTimePrecision = if (entry.time == null) ArchiveTimePrecision.UNKNOWN else ArchiveTimePrecision.EXACT,
                    metadata = buildJsonObject {
                        put("repository", repository)
                        put("path", entry.path)
                        put("blob", entry.blob)
                        revision?.let { put("revision", it) }
                        operationId?.let { put("batch", it) }
                        importedAt?.let { put("importedAt", it) }
                    },
                )),
            ).withStablePartIds()
            MessageNode(id = uuid("$key/node/$number"), messages = listOf(message))
        }
        return Conversation(id = uuid(key), assistantId = assistantId, title = title, messageNodes = nodes,
            createAt = entries.first().time ?: Instant.EPOCH, updateAt = entries.last().time ?: Instant.EPOCH)
    }

    private fun uuid(key: String): Uuid = Uuid.parse(UUID.nameUUIDFromBytes(key.toByteArray()).toString())
}

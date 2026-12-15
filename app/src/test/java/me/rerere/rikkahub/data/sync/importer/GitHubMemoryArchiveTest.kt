package me.rerere.rikkahub.data.sync.importer

import kotlin.uuid.Uuid
import me.rerere.ai.ui.ArchiveTimePrecision
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.archive.archiveOrigin
import me.rerere.rikkahub.data.archive.normalizeGitHubArchiveMarkdownEnvelope
import me.rerere.rikkahub.data.repository.GitHubTextFile
import org.junit.Assert.*
import org.junit.Test

class GitHubMemoryArchiveTest {
    @org.junit.Test fun bulkFilePlanPreservesModeAndConfinesPathsToTheBinding() {
        val rows = listOf(kotlinx.serialization.json.buildJsonObject {
            put("path", kotlinx.serialization.json.JsonPrimitive("old"))
            put("sha", kotlinx.serialization.json.JsonPrimitive("fixture-blob"))
            put("mode", kotlinx.serialization.json.JsonPrimitive("100755"))
            put("type", kotlinx.serialization.json.JsonPrimitive("blob"))
        })
        fun move(source: String, destination: String) = me.rerere.rikkahub.data.repository.GitFileChange("move", source, destination)
        val plan = me.rerere.rikkahub.data.repository.planGitFileChanges(rows, listOf(move("old","new/file")), "notes")
        val inserted = plan[1] as kotlinx.serialization.json.JsonObject
        org.junit.Assert.assertEquals(kotlinx.serialization.json.JsonPrimitive("notes/new/file"), inserted["path"])
        org.junit.Assert.assertEquals(kotlinx.serialization.json.JsonPrimitive("100755"), inserted["mode"])
        org.junit.Assert.assertEquals(kotlinx.serialization.json.JsonPrimitive("fixture-blob"), inserted["sha"])
        org.junit.Assert.assertTrue(runCatching { me.rerere.rikkahub.data.repository.planGitFileChanges(rows, listOf(move("old","../other")), "notes") }.isFailure)
        org.junit.Assert.assertTrue(runCatching { me.rerere.rikkahub.data.repository.planGitFileChanges(rows, listOf(move("old","old/child")), "") }.isFailure)
    }

    private val assistant = Uuid.random()
    @Test fun untimedOriginalsRetainBoundariesAndStableIds() {
        val file = GitHubTextFile("01.md", "old", "# 原窗\n\n**隐**：\n\n第一行\n第二行\n\n---\n\n**Aire**：\n\n答")
        val old = GitHubArchiveMarkdown.conversation(GitHubArchiveKind.RIKKAHUB, "01", listOf(file), assistant)
        val newer = GitHubArchiveMarkdown.conversation(GitHubArchiveKind.RIKKAHUB, "01", listOf(file.copy(
            sha = "new", text = file.text + "\n\n---\n\n**隐**：\n\n追加")), assistant)
        assertEquals(old.id, newer.id)
        assertEquals(old.messageNodes.map { it.id }, newer.messageNodes.take(2).map { it.id })
        assertEquals(3, newer.messageNodes.size)
        assertNull(old.currentMessages.first().archiveOrigin!!.sourceTimeEpochMillis)
        assertEquals(ArchiveTimePrecision.UNKNOWN, old.currentMessages.first().archiveOrigin!!.sourceTimePrecision)
    }

    @Test fun deepSeekVolumesRetainOfficialOrderAndBeijingTime() {
        val files = listOf(1, 95).map { n ->
            val body = if (n == 1) "> 第一行\n>\n> > 原始引用" else "> 正文"
            GitHubTextFile("volume-$n.md", "blob", "# 原窗\n\n## 2026-07-12\n\n### 隐 · 18:35 · #$n\n\n$body")
        }
        val result = GitHubArchiveMarkdown.conversation(GitHubArchiveKind.DEEPSEEK, "01", files, assistant)
        assertEquals(listOf(1L, 95L), result.currentMessages.map { it.archiveOrigin!!.sourceOrder })
        assertEquals("2026-07-12T10:35:00Z", result.currentMessages.last().archiveOrigin!!.sourceTime)
        assertEquals("第一行\n\n> 原始引用", result.currentMessages.first().toText())

        // Rows imported before the parser fix still project without the archive quote envelope.
        val legacy = result.currentMessages.first().copy(
            parts = listOf(UIMessagePart.Text("> 第一行\n>\n> > 原始引用"))
        )
        assertEquals("第一行\n\n> 原始引用", legacy.normalizeGitHubArchiveMarkdownEnvelope().toText())
    }

    @Test fun legacyRikkaHubExportWithoutMessageTimestampsKeepsOrderTextAndTools() {
        val body = """# 🔝Aire3

*Exported on 2026-12-04 20:21:00*

**User**:

原样第一句
第二行

---
**Assistant**:

答复正文

**Tool**: `infoset_tool_directory`
- Call ID: `call-old-1`
Input:
```json
{"action":"list"}
```
Output:
```text
{"items":["archive"]}
```

---
"""
        val parsed = parseRikkaMarkdown(
            body,
            "chat-export-2026-12-04.md",
            archiveSha256(body.toByteArray()),
            java.time.ZoneId.of("Asia/Shanghai"),
            java.util.Locale.CHINA,
        )
        assertEquals(listOf("user", "assistant"), parsed.rows.map { it.role })
        assertEquals(listOf(1L, 2L), parsed.rows.map { it.sequence })
        assertEquals(listOf(null, null), parsed.rows.map { it.occurredAt })
        assertEquals(listOf("UNKNOWN", "UNKNOWN"), parsed.rows.map { it.timePrecision })
        assertEquals("原样第一句\n第二行", parsed.rows.first().content)
        assertEquals("答复正文", parsed.rows.last().content)
        val tool = parsed.rows.last().parts.filterIsInstance<UIMessagePart.Tool>().single()
        assertEquals("infoset_tool_directory", tool.toolName)
        assertEquals("call-old-1", tool.toolCallId)
        assertEquals("{\"items\":[\"archive\"]}", tool.output.filterIsInstance<UIMessagePart.Text>().single().text)
    }

    @Test fun rikkaMarkdownToolDetailsBecomeStructuredGearParts() {
        val body = """# 工具窗口

*Exported on 2026-12-05*

**Assistant** · *2025-01-02T08:02:00*:

调用前

**Tool**: `infoset_tool_directory`
- Call ID: `call-1`
Input:
```json
{
  "action": "list"
}
```
Output:
```text
{"items":["one"]}
```
> 内部说明
[Document: report.md](file:///tmp/report.md)

调用后

---
"""
        val parsed = parseRikkaMarkdown(body, "tools.md", archiveSha256(body.toByteArray()),
            java.time.ZoneId.of("Asia/Shanghai"), java.util.Locale.CHINA)
        val row = parsed.rows.single()
        assertEquals(listOf("调用前", "调用后"), row.parts.filterIsInstance<UIMessagePart.Text>().map { it.text })
        val tool = row.parts.filterIsInstance<UIMessagePart.Tool>().single()
        assertEquals("infoset_tool_directory", tool.toolName)
        assertEquals("call-1", tool.toolCallId)
        assertTrue(tool.input.contains("\"action\": \"list\""))
        assertEquals("{\"items\":[\"one\"]}", tool.output.filterIsInstance<UIMessagePart.Text>().single().text)
        assertEquals("内部说明", tool.output.filterIsInstance<UIMessagePart.Reasoning>().single().reasoning)
        assertEquals("report.md", tool.output.filterIsInstance<UIMessagePart.Document>().single().fileName)
        assertEquals(listOf("call-1"), row.toolRefs)

        val conversation = archiveInputWindow(
            assistantId = assistant, source = "rikkahub", window = parsed.window, title = parsed.title,
            rows = parsed.rows, operationId = "batch-1", importedAt = 1L,
        )
        val stored = conversation.currentMessages.single().parts.filterIsInstance<UIMessagePart.Tool>().single()
        assertEquals("infoset_tool_directory", stored.toolName)
        assertTrue(stored.partId != null)
        val githubFile = GitHubTextFile(
            "01.md",
            "blob",
            """# 原窗

**Aire**：

**Tool**: `infoset_tool_directory`
- Call ID: `call-github`
Input:
```json
{"action":"list"}
```
Output:
```text
{"items":["github"]}
```
""",
        )
        val githubArchive = GitHubArchiveMarkdown.conversation(
            GitHubArchiveKind.RIKKAHUB, "01", listOf(githubFile), assistant,
        )
        val githubTool = githubArchive.currentMessages.single().parts.filterIsInstance<UIMessagePart.Tool>().single()
        assertEquals("call-github", githubTool.toolCallId)
        assertEquals("{\"items\":[\"github\"]}", githubTool.output.filterIsInstance<UIMessagePart.Text>().single().text)
    }

    @Test fun movingAndSplittingUntimedVolumesKeepsMessageIdentityAndOrder() {
        val first = GitHubTextFile("old/01-A.md", "one", "# 窗口\n\n**隐**：\n\n第一句")
        val second = GitHubTextFile("old/01-B.md", "two", "# 窗口\n\n**Aire**：\n\n第二句")
        val files = listOf(first, second)
        val before = GitHubArchiveMarkdown.conversation(GitHubArchiveKind.RIKKAHUB, "01", files, assistant)
        val after = GitHubArchiveMarkdown.conversation(GitHubArchiveKind.RIKKAHUB, "01",
            files.map { it.copy(path = "moved/" + it.path.substringAfter('/')) }, assistant)
        assertEquals(before.id, after.id)
        assertEquals(before.messageNodes.map { it.id }, after.messageNodes.map { it.id })
        assertEquals(listOf(1L, 2L), after.currentMessages.map { it.archiveOrigin!!.sourceOrder })
        assertEquals(listOf("moved/README.md"), GitHubArchiveMarkdown.candidateIndexes(
            setOf("unrelated/README.md", "moved/README.md", "moved/01-A.md")))
    }

    @Test fun attachmentRetainsLocalClockAndIdentityAcrossRenamesAndReexport() {
        val body = """# 测试窗口

*Exported on 2026-12-01*

**User** · *2025-01-02T08:00:00*:

第一句

---
**Assistant** · *2025-01-02T08:02:00*:

第二句
---
"""
        fun parse(name: String, content: String) = parseRikkaMarkdown(content, name,
            archiveSha256(content.toByteArray()), java.time.ZoneId.of("Asia/Shanghai"), java.util.Locale.CHINA)
        val old = parse("old.md", body)
        val moved = parse("new.md", body.replace("2026-12-01", "2026-12-04"))
        assertEquals(old.window, moved.window)
        assertEquals(listOf("user", "assistant"), old.rows.map { it.role })
        assertEquals(listOf("第一句", "第二句"), old.rows.map { it.content })
        assertEquals(java.time.Instant.parse("2025-01-02T00:00:00Z").toEpochMilli(), old.rows.first().occurredAt)
        assertEquals("1", old.rows.last().parentId)
    }
}

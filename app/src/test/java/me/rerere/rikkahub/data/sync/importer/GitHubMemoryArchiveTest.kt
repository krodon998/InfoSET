package me.rerere.rikkahub.data.sync.importer

import kotlin.uuid.Uuid
import me.rerere.ai.ui.ArchiveTimePrecision
import me.rerere.rikkahub.data.archive.archiveOrigin
import me.rerere.rikkahub.data.repository.GitHubTextFile
import org.junit.Assert.*
import org.junit.Test

class GitHubMemoryArchiveTest {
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
            GitHubTextFile("volume-$n.md", "blob", "# 原窗\n\n## 2026-07-12\n\n### 隐 · 18:35 · #$n\n\n正文")
        }
        val result = GitHubArchiveMarkdown.conversation(GitHubArchiveKind.DEEPSEEK, "01", files, assistant)
        assertEquals(listOf(1L, 95L), result.currentMessages.map { it.archiveOrigin!!.sourceOrder })
        assertEquals("2026-07-12T10:35:00Z", result.currentMessages.last().archiveOrigin!!.sourceTime)
    }
}

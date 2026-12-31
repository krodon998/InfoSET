package me.rerere.rikkahub.data.sync.importer

import kotlinx.coroutines.runBlocking
import me.rerere.ai.ui.ArchiveTimePrecision
import me.rerere.ai.ui.UIMessageAnnotation
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.archive.archiveOrigin
import me.rerere.rikkahub.data.archive.cleanChatGptDisplayText
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.repository.mergeArchiveConversation
import me.rerere.rikkahub.data.search.ArchiveBrowseKind
import me.rerere.rikkahub.data.search.projectArchive
import me.rerere.rikkahub.ui.pages.chat.shouldReadImportedHistory
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.uuid.Uuid

class ChatGptExportImporterTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun `scans complete official zip and preserves windows graph time and attachments`() = runBlocking {
        val imageBytes = byteArrayOf(1, 2, 3, 4)
        val zip = archive(
            conversations = """[
              ${conversationA(includeNewBranch = true)},
              ${conversationB()}
            ]""",
            files = mapOf("file-1-photo.png" to imageBytes),
        )
        val scan = ChatGptExportImporter.scan(zip)
        assertEquals(2, scan.conversations)
        assertEquals(5, scan.messages)
        assertEquals(2, scan.attachments)
        assertEquals(2, scan.messagesWithoutExactTimestamp)

        val saved = mutableListOf<ArchiveAttachmentDescriptor>()
        val batch = ChatGptExportImporter.parse(
            zip,
            Uuid.random(),
            ArchiveAttachmentResolver { descriptor, readBytes ->
                saved += descriptor
                assertArrayEquals(imageBytes, readBytes())
                "file:///managed/${descriptor.fileName}"
            },
        )
        assertEquals(2, batch.conversations.size)
        assertEquals(1, batch.missingAttachments)
        assertEquals(listOf("photo.png"), saved.map { it.fileName })

        val first = batch.conversations.first { it.title == "Window A" }
        assertEquals(3, first.messageNodes.size)
        assertEquals(2, first.messageNodes.last().messages.size)
        val allMessages = first.messageNodes.flatMap { it.messages }
        assertEquals(4, allMessages.size)
        assertEquals(4, allMessages.map { it.id }.distinct().size)
        val root = allMessages.first { it.archiveOrigin?.sourceNodeId == "n1" }.archiveOrigin!!
        assertEquals(listOf("n3", "n4"), root.sourceBranchIds)
        assertEquals("c-a", root.sourceConversationId)
        assertEquals("n2", root.sourceChildNodeIds.single())
        val selected = allMessages.first { it.archiveOrigin?.sourceNodeId == "n3" }.archiveOrigin!!
        assertTrue(selected.selectedBranch)
        assertEquals(ArchiveTimePrecision.DATE, selected.sourceTimePrecision)
        val unknown = allMessages.first { it.archiveOrigin?.sourceNodeId == "n4" }
        assertEquals(ArchiveTimePrecision.UNKNOWN, unknown.archiveOrigin!!.sourceTimePrecision)
        val missing = unknown.parts.filterIsInstance<UIMessagePart.Document>().single()
        assertTrue(missing.url.startsWith("infoset-missing://chatgpt/"))
        assertEquals("missing", missing.metadata?.get("archive_restoration_state")?.toString()?.trim('"'))

        val projected = first.projectArchive(ArchiveBrowseKind.MESSAGE)
        assertEquals("2026-12-01", projected.first { it.messageId == allMessages.first { m -> m.archiveOrigin?.sourceNodeId == "n3" }.id.toString() }.displayTime)
        val unknownResult = projected.first { it.messageId == unknown.id.toString() }
        assertEquals("原文未标时间", unknownResult.displayTime)
        assertEquals("c-a", unknownResult.target.provenance.conversation)
        assertEquals("n4", unknownResult.target.provenance.sourceNodeId)
    }

    @Test
    fun `same zip and later zip merge idempotently while adding continuation and branch`() = runBlocking {
        val assistant = Uuid.random()
        val first = parseSingle(archive("[${conversationA(includeNewBranch = false)}]"), assistant)
        val later = parseSingle(archive("[${conversationA(includeNewBranch = true)}]"), assistant)
        assertEquals(first.id, later.id)
        val initialIds = first.messageNodes.flatMap { it.messages }.map { it.id }
        assertTrue(later.messageNodes.flatMap { it.messages }.map { it.id }.containsAll(initialIds))

        val incremental = mergeArchiveConversation(first, later)
        assertEquals(2, incremental.newMessages)
        assertEquals(2, incremental.existingMessages)
        assertEquals(4, incremental.conversation.messageNodes.flatMap { it.messages }.size)
        val repeat = mergeArchiveConversation(incremental.conversation, later)
        assertEquals(0, repeat.newMessages)
        assertEquals(4, repeat.existingMessages)
        assertEquals(4, repeat.conversation.messageNodes.flatMap { it.messages }.size)
    }

    @Test
    fun `later export enriches source metadata without changing body or downgrading time`() = runBlocking {
        val original = parseSingle(archive("[${conversationA(includeNewBranch = false)}]"), Uuid.random())
        val message = original.messageNodes.flatMap { it.messages }.first()
        val origin = message.archiveOrigin!!
        val exactOrigin = origin.copy(
            sourceTime = "2026-12-03T07:00:00Z",
            sourceTimeEpochMillis = 1_764_742_800_000L,
            sourceTimePrecision = ArchiveTimePrecision.EXACT,
            model = "gpt-enriched",
        )
        val enrichedIncoming = original.replaceMessage(
            message.copy(
                parts = listOf(UIMessagePart.Text("rewritten upstream body")),
                annotations = listOf(exactOrigin),
            )
        )
        val enriched = mergeArchiveConversation(original, enrichedIncoming).conversation
        val enrichedMessage = enriched.messageNodes.flatMap { it.messages }.first { it.id == message.id }
        assertEquals("hello", enrichedMessage.parts.filterIsInstance<UIMessagePart.Text>().single().text)
        assertEquals(ArchiveTimePrecision.EXACT, enrichedMessage.archiveOrigin!!.sourceTimePrecision)
        assertEquals("gpt-enriched", enrichedMessage.archiveOrigin!!.model)

        val degradedIncoming = enriched.replaceMessage(
            enrichedMessage.copy(
                parts = listOf(UIMessagePart.Text("another upstream rewrite")),
                annotations = listOf(
                    exactOrigin.copy(
                        sourceTime = null,
                        sourceTimeEpochMillis = null,
                        sourceTimePrecision = ArchiveTimePrecision.UNKNOWN,
                        model = null,
                    )
                ),
            )
        )
        val retained = mergeArchiveConversation(enriched, degradedIncoming).conversation
            .messageNodes.flatMap { it.messages }.first { it.id == message.id }
        assertEquals("hello", retained.parts.filterIsInstance<UIMessagePart.Text>().single().text)
        assertEquals(ArchiveTimePrecision.EXACT, retained.archiveOrigin!!.sourceTimePrecision)
        assertEquals("gpt-enriched", retained.archiveOrigin!!.model)
    }

    @Test
    fun `reimport restores selected ChatGPT windows to narration timeline`() {
        val assistant = Uuid.random()
        val selected = ChatGptExportImporter.localConversationId("gpt-selected")
        val other = ChatGptExportImporter.localConversationId("gpt-other")
        val owner = assistant.toString()
        val initial = Settings(
            timelineHiddenWindows = mapOf(
                owner to setOf(selected.toString(), other.toString()),
                "another-owner" to setOf("keep"),
            ),
        )

        val restored = restoreImportedChatGptWindowsToTimeline(initial, assistant, listOf(selected))

        assertEquals(setOf(other.toString()), restored.timelineHiddenWindows[owner])
        assertEquals(setOf("keep"), restored.timelineHiddenWindows["another-owner"])
    }

    @Test
    fun `selective ChatGPT import parses only chosen windows`() = runBlocking {
        val zip = archive(
            conversations = """[
              ${conversationA(includeNewBranch = false)},
              ${conversationB()}
            ]"""
        )
        val scan = ChatGptExportImporter.scanWindows(zip)
        assertEquals(listOf("c-a", "c-b"), scan.windows.map { it.sourceConversationId })
        assertEquals(listOf("Window A", "Window B"), scan.windows.map { it.title })
        assertEquals(listOf(2, 1), scan.windows.map { it.messages })

        val batch = ChatGptExportImporter.parse(
            file = zip,
            assistantId = Uuid.random(),
            selectedConversationIds = setOf("c-b"),
            attachmentResolver = ArchiveAttachmentResolver { _, _ -> null },
        )
        assertEquals(1, batch.conversations.size)
        assertEquals("Window B", batch.conversations.single().title)
        assertEquals(listOf("c-b"), batch.scan.sourceConversationIds)
    }

    @Test
    fun `imported history mounts as soon as local timeline reaches its start`() {
        assertTrue(shouldReadImportedHistory(pagedTimeline = true, reachedStart = true))
        assertTrue(!shouldReadImportedHistory(pagedTimeline = true, reachedStart = false))
        assertTrue(!shouldReadImportedHistory(pagedTimeline = false, reachedStart = true))
    }

    @Test
    fun `short imported CJK prose drops renderer soft wraps but preserves paragraph breaks`() {
        assertEquals("我不说，你先说！可恶。", cleanChatGptDisplayText("我不说，你先说！\n可恶。"))
        assertEquals("第一段\n\n第二段", cleanChatGptDisplayText("第一段\n\n第二段"))
        assertEquals("- 第一项\n- 第二项", cleanChatGptDisplayText("- 第一项\n- 第二项"))
    }

    @Test
    fun `ChatGPT renderer tokens are cleaned only for display and keep real urls`() {
        val raw = "前文 memcite 中段 citeturn0search0 站点 urlOpenAIhttps://openai.com/"
        assertEquals("前文  中段  站点 [OpenAI](https://openai.com/)", cleanChatGptDisplayText(raw))
    }

    @Test
    fun `parser identity is deterministic and keeps raw text unchanged`() = runBlocking {
        val zip = archive("[${conversationB()}]")
        val assistant = Uuid.random()
        val first = parseSingle(zip, assistant)
        val second = parseSingle(zip, assistant)
        assertEquals(first, second)
        val message = first.messageNodes.single().messages.single()
        assertEquals("between", message.toText())
        assertNotEquals(Uuid.random(), message.id)
        assertTrue(message.parts.all { it.partId != null })
    }

    @Test
    fun `scans current split ChatGPT export files in numeric order and ignores sidecar json`() = runBlocking {
        val zip = archive(
            conversations = null,
            files = linkedMapOf(
                "personal/conversations/conversations-001.json" to "[${conversationB()}]".encodeToByteArray(),
                "personal/conversations/conversations-000.json" to "[${conversationA(includeNewBranch = false)}]".encodeToByteArray(),
                "personal/conversations/shared_conversations.json" to "not conversation data".encodeToByteArray(),
                "personal/conversations/sectioned_conversations.json" to "also not conversation data".encodeToByteArray(),
            ),
        )

        val scan = ChatGptExportImporter.scan(zip)
        assertEquals(2, scan.conversations)
        assertEquals(3, scan.messages)
        assertEquals(listOf("c-a", "c-b"), scan.sourceConversationIds)

        val batch = ChatGptExportImporter.parse(
            zip,
            Uuid.random(),
            ArchiveAttachmentResolver { _, _ -> null },
        )
        assertEquals(listOf("Window A", "Window B"), batch.conversations.map { it.title })
    }

    @Test
    fun `rejects zip without conversations json`() {
        val zip = archive(null, mapOf("other.json" to "[]".encodeToByteArray()))
        assertThrows(IllegalStateException::class.java) { ChatGptExportImporter.scan(zip) }
    }

    private suspend fun parseSingle(file: File, assistant: Uuid) = ChatGptExportImporter.parse(
        file,
        assistant,
        ArchiveAttachmentResolver { _, _ -> null },
    ).conversations.single()

    private fun Conversation.replaceMessage(message: me.rerere.ai.ui.UIMessage): Conversation = copy(
        messageNodes = messageNodes.map { node ->
            if (node.messages.none { it.id == message.id }) node else node.copy(
                messages = node.messages.map { current -> if (current.id == message.id) message else current }
            )
        }
    )

    private fun conversationA(includeNewBranch: Boolean): String {
        val extra = if (includeNewBranch) """,
          "n3":{"id":"n3","parent":"n2","children":[],"message":{"id":"m3","author":{"role":"user"},"create_time":"2026-12-01","content":{"content_type":"text","parts":["later"]},"metadata":{}}},
          "n4":{"id":"n4","parent":"n2","children":[],"message":{"id":"m4","author":{"role":"assistant"},"create_time":null,"content":{"content_type":"multimodal_text","parts":[]},"metadata":{"attachments":[{"id":"file-missing","name":"missing.pdf","mime_type":"application/pdf"}]}}}
        """ else ""
        val children = if (includeNewBranch) "[\"n3\",\"n4\"]" else "[]"
        val current = if (includeNewBranch) "n3" else "n2"
        return """{
          "title":"Window A","create_time":1000,"update_time":1004,"conversation_id":"c-a","current_node":"$current",
          "mapping":{
            "root":{"id":"root","parent":null,"children":["n1"],"message":null},
            "n1":{"id":"n1","parent":"root","children":["n2"],"message":{"id":"m1","author":{"role":"user"},"create_time":1000,"content":{"content_type":"multimodal_text","parts":["hello",{"content_type":"image_asset_pointer","asset_pointer":"sediment://file-1","file_name":"photo.png","mime_type":"image/png"}]},"metadata":{"attachments":[{"id":"file-1","name":"photo.png","mime_type":"image/png"}]}}},
            "n2":{"id":"n2","parent":"n1","children":$children,"message":{"id":"m2","author":{"role":"assistant"},"create_time":1002,"content":{"content_type":"text","parts":["answer"]},"metadata":{"model_slug":"gpt-test"}}}
            $extra
          }
        }"""
    }

    private fun conversationB(): String = """{
      "title":"Window B","create_time":1001,"update_time":1001,"conversation_id":"c-b","current_node":"b1",
      "mapping":{"b1":{"id":"b1","parent":null,"children":[],"message":{"id":"bm1","author":{"role":"user"},"create_time":1001,"content":{"content_type":"text","parts":["between"]},"metadata":{}}}}
    }"""

    private fun archive(
        conversations: String?,
        files: Map<String, ByteArray> = emptyMap(),
    ): File {
        val file = temporaryFolder.newFile()
        ZipOutputStream(file.outputStream()).use { zip ->
            if (conversations != null) {
                zip.putNextEntry(ZipEntry("export/conversations.json"))
                zip.write(conversations.encodeToByteArray())
                zip.closeEntry()
            }
            files.forEach { (path, bytes) ->
                zip.putNextEntry(ZipEntry(path))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return file
    }
}

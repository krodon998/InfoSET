package me.rerere.rikkahub.data.db.fts

import me.rerere.rikkahub.data.repository.memoryId
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.json.*
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.ArchiveTimePrecision
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessageAnnotation
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.isHiddenFromTimeline
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.data.ai.tools.archiveBulkInsertTool
import me.rerere.rikkahub.data.ai.tools.archiveImportReceiptTool
import me.rerere.rikkahub.data.ai.tools.archiveRebuildSearchTool
import me.rerere.rikkahub.data.ai.tools.atomMergeTool
import me.rerere.rikkahub.data.ai.tools.atomSplitTool
import me.rerere.rikkahub.data.ai.tools.buildActiveMemoryRecallTools
import me.rerere.rikkahub.data.ai.tools.buildAtomicMemoryTools
import me.rerere.rikkahub.data.ai.tools.favoriteTool
import me.rerere.rikkahub.data.ai.tools.memorySegmentTool
import me.rerere.rikkahub.data.archive.ArchiveMessagePatch
import me.rerere.rikkahub.data.archive.ArchiveSnapshotStore
import me.rerere.rikkahub.data.archive.archiveOrigin
import me.rerere.rikkahub.data.archive.withoutUnchangedArchiveBatch
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.AppDatabaseFactory
import me.rerere.rikkahub.data.db.entity.ConversationEntity
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.memory.universe.UniverseActor
import me.rerere.rikkahub.data.model.ArchiveVisibilityScope
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.data.model.deleteMessage
import me.rerere.rikkahub.data.model.hideMessage
import me.rerere.rikkahub.data.model.setArchiveBatchHidden
import me.rerere.rikkahub.data.repository.AtomCandidate
import me.rerere.rikkahub.data.repository.AtomMergeService
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.data.repository.FavoriteRepository
import me.rerere.rikkahub.data.repository.FilesRepository
import me.rerere.rikkahub.data.repository.MemoryGalaxyRepository
import me.rerere.rikkahub.data.repository.MemoryRepository
import me.rerere.rikkahub.data.repository.MemorySegmentService
import me.rerere.rikkahub.data.search.ArchiveBrowseKind
import me.rerere.rikkahub.data.search.ChatAppLocalSearchProvider
import me.rerere.rikkahub.data.search.SettingsNavigationSearchProvider
import me.rerere.rikkahub.data.sync.importer.ArchiveInputMessage
import me.rerere.rikkahub.data.sync.importer.archiveInputWindow
import me.rerere.rikkahub.utils.JsonInstant
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.file.Files
import kotlin.uuid.Uuid

@RunWith(AndroidJUnit4::class)
class MessageFtsManagerTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var directory: File
    private lateinit var database: AppDatabase
    private lateinit var fts: MessageFtsManager
    private lateinit var repository: ConversationRepository
    private val scope = AppScope()
    private val secret = "vaultcanaryquartz"
    private val publicWord = "orchardcanary"
    private val assistantId = Uuid.random()

    @Before
    fun setUp() {
        directory = Files.createTempDirectory(context.cacheDir.toPath(), "message-fts-test-").toFile()
        open()
    }

    @After
    fun tearDown() {
        database.close()
        directory.deleteRecursively()
        scope.cancel()
    }

    private fun open() {
        database = AppDatabaseFactory.create(context, File(directory, "db").path)
        fts = MessageFtsManager(database)
        repository = ConversationRepository(
            database.conversationDao(),
            database.messageNodeDao(),
            database.favoriteDao(),
            database,
            FilesManager(context, FilesRepository(database.managedFileDao()), scope),
            fts,
        )
    }

    @Test(timeout = 90_000)
    fun favoriteToolKeepsAssistantOwnershipAndRollsBackBulkChanges() = runBlocking {
        val own = conversation("favorite-own", UIMessage.user("blue favorite fixture"))
        val otherAssistant = Uuid.random()
        val foreign = Conversation.ofId(Uuid.random(), assistantId = otherAssistant)
            .copy(title = "foreign favorite")
            .updateCurrentMessages(listOf(UIMessage.user("foreign favorite fixture")))
        repository.insertConversation(own)
        repository.insertConversation(foreign)

        val home = DaddyHomeRepository(database.daddyHomeDao())
        home.grant(DaddyCapability.TOOL_EXECUTE)
        home.grant(DaddyCapability.ARCHIVE_READ)
        home.grant(DaddyCapability.FAVORITES_WRITE)
        val tool = favoriteTool(
            assistantId,
            FavoriteRepository(database.favoriteDao()),
            repository,
            home,
            File(directory, "favorite-revisions"),
        )
        suspend fun invoke(input: JsonObject, using: Tool = tool): JsonObject {
            val part = using.execute(input).single() as UIMessagePart.Text
            return Json.parseToJsonElement(part.text).jsonObject
        }

        val foreignTool = favoriteTool(
            otherAssistant,
            FavoriteRepository(database.favoriteDao()),
            repository,
            home,
            File(directory, "foreign-favorite-revisions"),
        )
        val foreignFavorite = invoke(buildJsonObject {
            put("action", "add")
            put("conversationId", foreign.id.toString())
            put("nodeId", foreign.messageNodes.single().id.toString())
        }, foreignTool).getValue("favorites").jsonArray.single()
        val foreignRefKey = foreignFavorite.jsonObject.getValue("refKey").jsonPrimitive.content

        val add = invoke(buildJsonObject {
            put("action", "add")
            put("conversationId", own.id.toString())
            put("nodeId", own.messageNodes.single().id.toString())
        })
        assertEquals(1, add.getValue("favorites").jsonArray.size)

        assertTrue(runCatching {
            invoke(buildJsonObject {
                put("action", "add")
                put("conversationId", foreign.id.toString())
                put("nodeId", foreign.messageNodes.single().id.toString())
            })
        }.isFailure)

        val directory = invoke(buildJsonObject { put("action", "list") })
        assertEquals(own.id.toString(), directory.getValue("folders").jsonArray.single().jsonObject.getValue("conversationId").jsonPrimitive.content)
        assertTrue("favorites" !in directory)
        assertEquals("directory", directory.getValue("scope").jsonPrimitive.content)
        assertEquals(1, directory.getValue("favorite_total").jsonPrimitive.int)
        assertFalse(directory.getValue("has_more").jsonPrimitive.boolean)
        val scoped = invoke(buildJsonObject { put("action", "list"); put("conversationId", own.id.toString()) })
        assertEquals(1, scoped.getValue("favorites").jsonArray.size)
        val foreignScope = invoke(buildJsonObject { put("action", "list"); put("conversationId", foreign.id.toString()) })
        assertTrue(foreignScope.getValue("favorites").jsonArray.isEmpty())
        val exported = invoke(buildJsonObject { put("action", "export") })
        assertEquals("infoset-favorites-v1", exported.getValue("format").jsonPrimitive.content)
        val refKey = add.getValue("favorites").jsonArray.single().jsonObject.getValue("refKey").jsonPrimitive.content

        val removed = invoke(buildJsonObject {
            put("action", "remove")
            put("refKey", refKey)
        })
        val removeReceipt = removed.getValue("receipt").jsonPrimitive.content
        assertEquals(0, removed.getValue("favorites").jsonArray.size)

        val imported = invoke(buildJsonObject {
            put("action", "import")
            put("mode", "replace")
            put("document", exported)
        })
        val importReceipt = imported.getValue("receipt").jsonPrimitive.content
        assertEquals(1, imported.getValue("favorites").jsonArray.size)

        val undoImport = invoke(buildJsonObject {
            put("action", "rollback")
            put("receipt", importReceipt)
        })
        assertEquals(0, undoImport.getValue("favorites").jsonArray.size)

        val undoRemove = invoke(buildJsonObject {
            put("action", "rollback")
            put("receipt", removeReceipt)
        })
        assertEquals(1, undoRemove.getValue("favorites").jsonArray.size)

        val listed = invoke(buildJsonObject { put("action", "list") })
        assertEquals("directory", listed.getValue("scope").jsonPrimitive.content)
        assertEquals(1, listed.getValue("count").jsonPrimitive.int)
        assertTrue("favorites" !in listed)
        assertEquals(1, listed.getValue("favorite_total").jsonPrimitive.int)
        assertEquals(
            own.id.toString(),
            listed.getValue("folders").jsonArray.single().jsonObject.getValue("conversationId").jsonPrimitive.content
        )

        val all = invoke(buildJsonObject { put("action", "list"); put("scope", "all") })
        assertEquals(1, all.getValue("total").jsonPrimitive.int)
        assertEquals(refKey, all.getValue("favorites").jsonArray.single().jsonObject.getValue("refKey").jsonPrimitive.content)
        val exact = invoke(buildJsonObject { put("action", "list"); put("refKey", refKey) })
        assertEquals(add.getValue("favorites"), exact.getValue("favorites"))
        val foreignExact = invoke(buildJsonObject { put("action", "list"); put("refKey", foreignRefKey) })
        assertTrue(foreignExact.getValue("favorites").jsonArray.isEmpty())
        assertEquals(
            foreignFavorite,
            invoke(buildJsonObject { put("action", "list"); put("refKey", foreignRefKey) }, foreignTool)
                .getValue("favorites").jsonArray.single()
        )

        // A second owned favorite exercises continuation and a stale rollback receipt.
        val second = conversation("favorite-own-second", UIMessage.user("second favorite fixture"))
        repository.insertConversation(second)
        val secondAdd = invoke(buildJsonObject {
            put("action", "add")
            put("conversationId", second.id.toString())
            put("nodeId", second.messageNodes.single().id.toString())
        })
        val firstPage = invoke(buildJsonObject { put("action", "list"); put("scope", "all"); put("limit", 1) })
        assertEquals(2, firstPage.getValue("total").jsonPrimitive.int)
        assertEquals(1, firstPage.getValue("count").jsonPrimitive.int)
        assertTrue(firstPage.getValue("has_more").jsonPrimitive.boolean)
        val next = firstPage.getValue("next_offset").jsonPrimitive.int
        val lastPage = invoke(buildJsonObject {
            put("action", "list"); put("scope", "all"); put("limit", 1); put("offset", next)
        })
        assertEquals(2, lastPage.getValue("total").jsonPrimitive.int)
        assertEquals(1, lastPage.getValue("count").jsonPrimitive.int)
        assertFalse(lastPage.getValue("has_more").jsonPrimitive.boolean)
        assertTrue("next_offset" !in lastPage)
        assertEquals(
            secondAdd.getValue("favorites").jsonArray.map { it.jsonObject.getValue("refKey") },
            (firstPage.getValue("favorites").jsonArray + lastPage.getValue("favorites").jsonArray)
                .map { it.jsonObject.getValue("refKey") }
        )
        assertTrue(runCatching {
            invoke(buildJsonObject { put("action", "rollback"); put("receipt", importReceipt) })
        }.isFailure)
        assertEquals(2, invoke(buildJsonObject { put("action", "list"); put("scope", "all") })
            .getValue("total").jsonPrimitive.int)
        val restored = invoke(buildJsonObject {
            put("action", "rollback"); put("receipt", secondAdd.getValue("receipt"))
        })
        assertEquals(1, restored.getValue("favorites").jsonArray.size)
        assertEquals(refKey, restored.getValue("favorites").jsonArray.single().jsonObject.getValue("refKey").jsonPrimitive.content)
        assertEquals(
            foreignFavorite,
            invoke(buildJsonObject { put("action", "list"); put("refKey", foreignRefKey) }, foreignTool)
                .getValue("favorites").jsonArray.single()
        )
    }

    @Test(timeout = 90_000)
    fun openingTimelinePagePreservesAllStoredNodes() = runBlocking {
        val original = conversation("paging", *(0 until 131).map { UIMessage.user("message $it") }.toTypedArray())
        repository.insertConversation(original)
        val id = original.id
        val dao = database.messageNodeDao()
        val stored = dao.getNodesOfConversation(id.toString())
        assertTrue(repository.belongsToAssistant(id, assistantId))
        assertFalse(repository.belongsToAssistant(id, Uuid.random()))

        val latest = repository.readTimelinePage(id)
        assertEquals(original.messageNodes.takeLast(64).map { it.id }, latest.nodes.map { it.id })
        assertEquals(latest.nodes.first().id, latest.oldestNodeId)
        val older = repository.readTimelinePage(id, checkNotNull(latest.oldestNodeId))
        assertEquals(original.messageNodes.drop(3).take(64).map { it.id }, older.nodes.map { it.id })
        assertEquals(stored, dao.getNodesOfConversation(id.toString()))
    }

    @Test(timeout = 90_000)
    fun savingOnlyRewritesChangedMessages() = runBlocking {
        val apple = UIMessage.user("apple pie")
        val banana = UIMessage.assistant("banana split")
        val cherry = UIMessage.user("cherry tart")
        val conversation = conversation("first", apple, banana, cherry)
        save(conversation, insert = true)
        val before = indexedRowids()

        val durian = banana.copy(parts = UIMessage.assistant("durian cake").parts)
        val elderberry = UIMessage.assistant("elderberry jam")
        save(
            conversation.copy(
                title = "renamed",
                messageNodes = conversation.messageNodes.take(1) +
                    MessageNode.of(durian).copy(id = conversation.messageNodes[1].id) +
                    MessageNode.of(elderberry),
            ),
            insert = false,
        )
        val after = indexedRowids()

        assertEquals(before[apple.id.toString()], after[apple.id.toString()])
        assertNotEquals(before[banana.id.toString()], after[banana.id.toString()])
        assertEquals(setOf(apple.id, banana.id, elderberry.id).map { it.toString() }.toSet(), after.keys)
        assertRowidTableMatches()
        assertEquals(emptyList<String>(), fts.search("banana").map { it.messageId })
        assertEquals(emptyList<String>(), fts.search("cherry").map { it.messageId })
        val result = fts.search("durian").single()
        assertEquals(banana.id.toString(), result.messageId)
        assertEquals("renamed", result.title)
    }

    @Test(timeout = 90_000)
    fun deletingConversationKeepsOthers() = runBlocking {
        val kept = conversation("kept", UIMessage.user("shared word kept"))
        val deleted = conversation("deleted", UIMessage.user("shared word deleted"))
        save(kept, insert = true)
        save(deleted, insert = true)

        fts.deleteConversation(deleted.id.toString())

        assertEquals(listOf(kept.id.toString()), fts.search("shared").map { it.conversationId })
        assertRowidTableMatches()
    }

    @Test(timeout = 90_000)
    fun existingIndexGetsRowidTableOnOpen() = runBlocking {
        val first = conversation("first", UIMessage.user("legacy apple"))
        val second = conversation("second", UIMessage.user("legacy banana"))
        save(first, insert = true)
        save(second, insert = true)
        database.openHelper.writableDatabase.execSQL("DROP TABLE message_fts_rowid")
        database.close()

        open()
        assertRowidTableMatches()
        fts.deleteConversation(first.id.toString())
        assertEquals(listOf(second.id.toString()), fts.search("legacy").map { it.conversationId })
    }

    private fun fixture(): Conversation {
        val mixed = UIMessage.assistant(publicWord).copy(parts = listOf(
            UIMessagePart.Text(publicWord),
            UIMessagePart.Tool(
                "mail",
                "mailbox_write_letter",
                """{"unlock_at":1,"body":"mailboxsealedprobe"}""",
                listOf(UIMessagePart.Text("mailboxsealedprobe"))
            ),
            UIMessagePart.Tool(
                "draft",
                "infoset_tool_directory",
                """{"action":"execute","tool_name":"mailbox_draft","arguments":{"action":"update","body":"draftsealedprobe"}}""",
                listOf(UIMessagePart.Text("""{"body":"draftsealedprobe"}"""))
            ),
            UIMessagePart.Tool("call", "infoset_vault_read", secret, listOf(UIMessagePart.Text(secret))),
        ), translation = secret)
        val untypedResult = UIMessage(role = MessageRole.TOOL, parts = listOf(UIMessagePart.Text(secret)))
        return conversation("fixture", mixed, untypedResult)
    }

    private suspend fun assertSearchBoundary(fixture: Conversation) {
        assertTrue(repository.searchMessages(secret).isEmpty())
        assertTrue(repository.searchMessages("mailboxsealedprobe").isEmpty())
        assertTrue(repository.searchMessages("draftsealedprobe").isEmpty())
        val hit = repository.searchMessages(publicWord).single()
        assertEquals(fixture.messageNodes.first().messages.first().id.toString(), hit.messageId)
        assertTrue(hit.snippet.contains(publicWord, ignoreCase = true))
        assertFalse(hit.snippet.contains(secret))
        val local = ChatAppLocalSearchProvider(repository)
        assertTrue(local.search(assistantId.toString(), secret, 10).isEmpty())
        assertEquals(hit.snippet, local.search(assistantId.toString(), publicWord, 10).single().snippet)
        assertTrue(SettingsNavigationSearchProvider(context).search("human:user", secret, 10).isEmpty())
        val preview = repository.browseArchive(ArchiveBrowseKind.MESSAGE).single().preview
        assertTrue(preview.contains(publicWord))
        assertFalse(preview.contains(secret))
        assertFalse(preview.contains("mailboxsealedprobe"))
        assertFalse(preview.contains("draftsealedprobe"))
        database.openHelper.readableDatabase.query("SELECT text FROM message_fts").use {
            while (it.moveToNext()) {
                assertFalse(it.getString(0).contains(secret))
                assertFalse(it.getString(0).contains("draftsealedprobe"))
            }
        }
        assertRowidTableMatches()
    }

    @Test(timeout = 90_000)
    fun writesKeepPublicSiblingSearchable() = runBlocking {
        val fixture = fixture()
        // The same ID had ordinary text before its role was corrected on update.
        val last = fixture.messageNodes.last()
        val before = last.copy(messages = last.messages.map { it.copy(role = MessageRole.ASSISTANT) })
        repository.insertConversation(fixture)
        assertSearchBoundary(fixture)
        repository.updateConversation(fixture.copy(messageNodes = fixture.messageNodes.dropLast(1) + before))
        assertTrue(repository.searchMessages(secret).isNotEmpty())
        repository.updateConversation(fixture)
        assertSearchBoundary(fixture)
    }

    @Test(timeout = 90_000)
    fun hiddenMessagesStaySearchableButPermanentTombstonesArePurged() = runBlocking {
        val message = UIMessage.user("lifecyclecanary")
        val original = conversation("lifecycle", message)
        repository.insertConversation(original)

        val hidden = original.hideMessage(message.id)!!
        repository.updateConversation(hidden)
        assertEquals(message.id.toString(), repository.searchMessages("lifecyclecanary").single().messageId)
        assertEquals(message.id.toString(), repository.browseArchive(ArchiveBrowseKind.MESSAGE).single().messageId)

        val deleted = hidden.deleteMessage(message.id)!!
        repository.updateConversation(deleted)
        assertTrue(repository.searchMessages("lifecyclecanary").isEmpty())
        assertTrue(repository.browseArchive(ArchiveBrowseKind.MESSAGE).isEmpty())
    }

    @Test(timeout = 90_000)
    fun firstSearchAfterLegacyReopenDiscardsPoisonedSnippets() = runBlocking {
        val fixture = fixture()
        repository.insertConversation(fixture)
        val db = database.openHelper.writableDatabase
        val first = fixture.messageNodes.first()
        db.execSQL(
            "UPDATE message_node SET messages = ? WHERE id = ?",
            arrayOf(JsonInstant.encodeToString(first.messages), first.id.toString())
        )
        db.execSQL("UPDATE message_fts SET text = ?", arrayOf("$publicWord $secret"))
        db.execSQL("DROP TABLE message_fts_pending_vault_v1")
        database.close()
        open()
        // Search for the public word first, before any explicit rebuild or save.
        assertFalse(repository.searchMessages(publicWord).single().snippet.contains(secret))
        assertSearchBoundary(fixture)
    }

    @Test(timeout = 90_000)
    fun manualRebuildUsesCanonicalPublicText() = runBlocking {
        val fixture = fixture()
        repository.insertConversation(fixture)
        val db = database.openHelper.writableDatabase
        db.execSQL("UPDATE message_fts SET text = ?", arrayOf(secret))
        val progress = mutableListOf<Pair<Int, Int>>()
        repository.rebuildAllIndexes { current, total -> progress.add(current to total) }
        assertEquals(listOf(1 to 1), progress)
        assertSearchBoundary(fixture)
    }

    @Test(timeout = 90_000)
    fun archiveImportIsIdempotentSearchableNavigableOrderedAndAtomic() = runBlocking {
        val earlier = archiveConversation(
            sourceConversationId = "chatgpt-window-earlier",
            sourceNodeId = "node-earlier",
            sourceMessageId = "message-earlier",
            text = "archivecanaryearlier",
            epochMillis = 1_704_067_200_000L,
            sourceOrder = 1,
        )
        val later = archiveConversation(
            sourceConversationId = "chatgpt-window-later",
            sourceNodeId = "node-later",
            sourceMessageId = "message-later",
            text = "archivecanarylater",
            epochMillis = 1_704_153_600_000L,
            sourceOrder = 2,
        )

        val first = repository.mergeArchiveImport(listOf(earlier, later))
        assertEquals(2, first.newConversations)
        assertEquals(2, first.newMessages)
        assertEquals(0, first.existingMessages)

        val repeated = repository.mergeArchiveImport(listOf(earlier, later))
        assertEquals(0, repeated.newConversations)
        assertEquals(0, repeated.newMessages)
        assertEquals(2, repeated.existingMessages)
        val searchHit = repository.searchMessages("archivecanarylater").single()
        assertEquals(later.id.toString(), searchHit.conversationId)

        val timeline = repository.browseArchive(ArchiveBrowseKind.MESSAGE)
            .filter { it.provenance.source == "chatgpt" }
        assertEquals(listOf("message-later", "message-earlier"), timeline.map { it.provenance.sourceMessageId })
        val target = timeline.first().target
        assertEquals("chatgpt-window-later", target.provenance.conversation)
        assertEquals("node-later", target.provenance.sourceNodeId)
        assertEquals("message-later", target.provenance.sourceMessageId)
        assertEquals(later.id.toString(), target.localConversationId)
        assertEquals(later.messageNodes.single().currentMessage.id.toString(), target.localMessageId)

        val shouldRollback = archiveConversation(
            sourceConversationId = "chatgpt-window-rollback",
            sourceNodeId = "node-rollback",
            sourceMessageId = "message-rollback",
            text = "mustnotpersist",
            epochMillis = 1_704_240_000_000L,
            sourceOrder = 3,
        )
        val invalid = conversation("invalid", UIMessage(
            role = MessageRole.USER,
            parts = listOf(UIMessagePart.Image("data:image/png;base64,AA==")),
        ))
        assertTrue(runCatching { repository.mergeArchiveImport(listOf(shouldRollback, invalid)) }.isFailure)
        assertEquals(null, repository.getConversationById(shouldRollback.id))
        assertTrue(repository.searchMessages("mustnotpersist").isEmpty())
    }

    @Test(timeout = 120_000)
    fun bulkToolImportsThousandHistoricalMessagesAndKeepsEarlierBatchesInOrder() = runBlocking {
        val owner = Uuid.random()
        val january2025 = 1_735_689_600_000L
        val rows = (1L..1000L).map { ordinal ->
            ArchiveInputMessage(
                ordinal,
                "user",
                "archive row " + ordinal,
                occurredAt = january2025.takeIf { ordinal % 2L == 0L }
            )
        }
        fun window(input: List<ArchiveInputMessage>, batch: String) =
            archiveInputWindow(owner, "legacy", "source-window", "Original", input, batch, 10L)
        val first = window(rows.reversed(), "first")
        assertEquals(1000, repository.appendArchiveToolBatch(first, "first", 10).newMessages)
        val retry = window(rows, "retry")
        assertEquals(1000, repository.appendArchiveToolBatch(retry, "retry", 11).existingMessages)
        val receipt = requireNotNull(repository.archiveImportReceipt(owner, "first"))
        assertEquals(first.id.toString(), receipt.targetRef)
        assertEquals("inserted=1000, existing=0", receipt.detail)
        assertEquals("inserted=0, existing=1000", repository.archiveImportReceipt(owner, "retry")?.detail)
        assertEquals(null, repository.archiveImportReceipt(Uuid.random(), "first"))
        assertEquals(null, repository.archiveImportReceipt(owner, "unknown"))
        val extra = window(listOf(ArchiveInputMessage(0, "assistant", "earliest")), "earlier")
        assertEquals(1, repository.appendArchiveToolBatch(extra, "earlier", 12).newMessages)
        val archive = requireNotNull(repository.getConversationById(first.id))
        fun assertNodesEqual(stage: String, expected: List<MessageNode>, actual: List<MessageNode>?) {
            val actualNodes = actual.orEmpty()
            val commonSize = minOf(expected.size, actualNodes.size)
            val firstDiffIndex = (0 until commonSize).firstOrNull { expected[it] != actualNodes[it] }
                ?: commonSize.takeIf { expected.size != actualNodes.size }
            val detail = firstDiffIndex?.let { index ->
                val expectedNode = expected.getOrNull(index)
                val actualNode = actualNodes.getOrNull(index)
                val fields = buildList {
                    if (expectedNode == null || actualNode == null) {
                        add("presence")
                    } else {
                        if (expectedNode.id != actualNode.id) add("id")
                        if (expectedNode.messages != actualNode.messages) add("messages")
                        if (expectedNode.selectIndex != actualNode.selectIndex) add("selectIndex")
                        if (expectedNode.reactions != actualNode.reactions) add("reactions")
                        if (expectedNode.isFavorite != actualNode.isFavorite) add("isFavorite")
                    }
                }
                "firstDiffIndex=$index expectedNodeId=${expectedNode?.id} actualNodeId=${actualNode?.id} diffFields=${fields.joinToString(
                    ","
                )}"
            } ?: "firstDiffIndex=none"
            assertEquals(
                "$stage expectedNodes=${expected.size} actualNodes=${actual?.size ?: -1} $detail",
                expected,
                actual,
            )
        }
        val manuallyHidden = requireNotNull(archive.hideMessage(first.currentMessages.first().id))
        val hidden = manuallyHidden.setArchiveBatchHidden("first", true)
        assertEquals(1000, hidden.currentMessages.count { it.isHiddenFromTimeline })
        assertEquals(hidden, hidden.setArchiveBatchHidden("first", true))
        assertEquals(manuallyHidden, hidden.setArchiveBatchHidden("first", false))
        val origins = archive.currentMessages.map { requireNotNull(it.archiveOrigin) }
        assertEquals((0L..1000L).toList(), origins.map { it.sourceOrder })
        assertEquals(january2025, origins.last().sourceTimeEpochMillis)
        assertEquals(ArchiveTimePrecision.UNKNOWN, origins[1].sourceTimePrecision)
        assertEquals(null, origins[1].sourceTimeEpochMillis)
        assertEquals(
            "first",
            origins[1].metadata?.get("batch")?.let { (it as kotlinx.serialization.json.JsonPrimitive).content }
        )

        val ranged = window(
            listOf(
                ArchiveInputMessage(
                    sequence = 1001,
                    role = "assistant",
                    content = "range fixture",
                    occurredAt = january2025 + 86_400_000L,
                    timePrecision = "RANGE",
                    sourceTime = "2025-01-02",
                ),
            ),
            "range",
        )
        assertEquals(1, repository.appendArchiveToolBatch(ranged, "range", 13).newMessages)
        val archiveWithRange = requireNotNull(repository.getConversationById(first.id))
        val rangedStored = archiveWithRange.currentMessages
            .single { it.toText() == "range fixture" }
            .archiveOrigin!!
        assertEquals(ArchiveTimePrecision.RANGE, rangedStored.sourceTimePrecision)
        assertEquals(january2025 + 86_400_000L, rangedStored.sourceTimeEpochMillis)
        assertEquals("2025-01-02", rangedStored.sourceTime)
        val retainedNodeIds = setOf(extra.messageNodes.single().id, ranged.messageNodes.single().id)
        val afterFirstRollback = archiveWithRange.messageNodes.filter { it.id in retainedNodeIds }
        assertEquals(
            listOf(extra.messageNodes.single().id, ranged.messageNodes.single().id),
            afterFirstRollback.map { it.id }
        )
        assertEquals("UNCHANGED", repository.inspectArchiveRollback(owner, "first"))
        assertEquals("NO_ADDITIONS", repository.inspectArchiveRollback(owner, "retry"))
        assertEquals("NOT_FOUND", repository.inspectArchiveRollback(Uuid.random(), "first"))
        database.close()
        open()
        assertEquals("UNCHANGED", repository.inspectArchiveRollback(owner, "first"))
        val baseline = requireNotNull(repository.archiveBatchBaseline(owner, "first"))
        val editedNode = archive.messageNodes.last()
        val edited = archive.copy(messageNodes = archive.messageNodes.dropLast(1) + editedNode.copy(
            messages = listOf(editedNode.currentMessage.copy(parts = listOf(UIMessagePart.Text("later edit")))),
        ))
        assertTrue(runCatching { edited.withoutUnchangedArchiveBatch("first", baseline) }.isFailure)
        assertTrue(runCatching { manuallyHidden.withoutUnchangedArchiveBatch("first", baseline) }.isFailure)
        val snapshots = ArchiveSnapshotStore(File(directory, "snapshots"))
        val target = requireNotNull(archive.currentMessages.last().archiveOrigin).sourceMessageId
        val patch = ArchiveMessagePatch(
            target,
            content = "patchedquartz",
            source = "corrected",
            sequence = -1L,
            timePrecision = "UNKNOWN",
            parentId = "source-parent-fixed",
            childIds = listOf("source-child-fixed"),
            branchIds = listOf("branch-fixed"),
            selectedBranch = true,
            metadata = buildJsonObject { put("project", "fixture") },
        )
        assertTrue(runCatching {
            repository.changeArchivePatch(
                owner,
                first.id,
                "first",
                listOf(patch, patch.copy(sourceMessageId = "absent")),
                snapshots
            )
        }.isFailure)
        assertNodesEqual(
            "failed patch atomicity",
            archiveWithRange.messageNodes,
            repository.getConversationById(first.id)?.messageNodes
        )
        val changeId = repository.changeArchivePatch(owner, first.id, "first", listOf(patch), snapshots)
        val patched = requireNotNull(repository.getConversationById(first.id))
        assertEquals(target, patched.currentMessages.first().archiveOrigin?.sourceMessageId)
        assertEquals("corrected", patched.currentMessages.first().archiveOrigin?.source)
        assertEquals(null, patched.currentMessages.first().archiveOrigin?.sourceTimeEpochMillis)
        assertEquals("source-parent-fixed", patched.currentMessages.first().archiveOrigin?.sourceParentNodeId)
        assertEquals(listOf("source-child-fixed"), patched.currentMessages.first().archiveOrigin?.sourceChildNodeIds)
        assertEquals(listOf("branch-fixed"), patched.currentMessages.first().archiveOrigin?.sourceBranchIds)
        assertEquals(true, patched.currentMessages.first().archiveOrigin?.selectedBranch)
        assertTrue(repository.searchMessages("patchedquartz").isNotEmpty())
        database.close()
        open()
        repository.changeArchivePatch(owner, first.id, changeId, null, snapshots)
        assertNodesEqual(
            "single patch undo after restart",
            archiveWithRange.messageNodes,
            repository.getConversationById(first.id)?.messageNodes
        )
        assertTrue(repository.searchMessages("patchedquartz").isEmpty())
        val group = "fixture-corrected"
        val firstGroup = repository.changeArchivePatch(
            owner,
            first.id,
            "first",
            listOf(ArchiveMessagePatch(target, maintenanceGroup = group)),
            snapshots
        )
        val extraTarget = requireNotNull(extra.currentMessages.single().archiveOrigin).sourceMessageId
        val secondGroup = repository.changeArchivePatch(
            owner,
            first.id,
            "earlier",
            listOf(ArchiveMessagePatch(extraTarget, maintenanceGroup = group)),
            snapshots
        )
        database.close()
        open()
        val grouped = requireNotNull(repository.getConversationById(first.id))
        val local = UIMessage.user("local fixture")
        val mixed = grouped.copy(messageNodes = grouped.messageNodes + MessageNode.of(local))
        val one = ArchiveVisibilityScope.Message(grouped.currentMessages.last().id)
        val oneHidden = mixed.setArchiveBatchHidden("first", true, one)
        assertEquals(1, oneHidden.currentMessages.count { it.isHiddenFromTimeline })
        val allHidden = oneHidden.setArchiveBatchHidden("first", true, ArchiveVisibilityScope.Window)
        assertEquals(grouped.currentMessages.size, allHidden.currentMessages.count { it.isHiddenFromTimeline })
        assertFalse(allHidden.currentMessages.last().isHiddenFromTimeline)
        assertEquals(oneHidden, allHidden.setArchiveBatchHidden("first", false, ArchiveVisibilityScope.Window))
        assertEquals(mixed, oneHidden.setArchiveBatchHidden("first", false, one))
        val sourceScope = ArchiveVisibilityScope.Source("legacy")
        assertEquals(grouped.currentMessages.size, mixed.setArchiveBatchHidden("first", true, sourceScope)
            .currentMessages.count { it.isHiddenFromTimeline })
        assertEquals(mixed, mixed.setArchiveBatchHidden("first", true, ArchiveVisibilityScope.Source("absent")))
        val groupHidden = grouped.setArchiveBatchHidden("first", true, ArchiveVisibilityScope.Group(group))
        assertEquals(setOf(target, extraTarget), groupHidden.currentMessages.filter { it.isHiddenFromTimeline }
            .map { requireNotNull(it.archiveOrigin).sourceMessageId }.toSet())
        assertEquals(grouped, groupHidden.setArchiveBatchHidden("earlier", false, ArchiveVisibilityScope.Group(group)))
        repository.changeArchivePatch(owner, first.id, secondGroup, null, snapshots)
        repository.changeArchivePatch(owner, first.id, firstGroup, null, snapshots)
        assertNodesEqual(
            "maintenance group undo",
            archiveWithRange.messageNodes,
            repository.getConversationById(first.id)?.messageNodes
        )
        val rollback = repository.changeArchiveRollback(owner, "first", false, snapshots)
        assertEquals(rollback, repository.changeArchiveRollback(owner, "first", false, snapshots))
        assertEquals("archive_rollback", repository.archiveImportReceipt(owner, rollback)?.action)
        assertEquals("ROLLED_BACK", repository.inspectArchiveRollback(owner, "first"))
        assertTrue(runCatching { repository.changeArchiveRollback(Uuid.random(), "first", true, snapshots) }.isFailure)
        assertNodesEqual(
            "first batch rollback",
            afterFirstRollback,
            repository.getConversationById(first.id)?.messageNodes
        )
        assertTrue(repository.searchMessages("archive").isEmpty())
        assertTrue(repository.searchMessages("earliest").isNotEmpty())
        database.close()
        open()
        val restored = repository.changeArchiveRollback(owner, "first", true, snapshots)
        assertEquals(restored, repository.changeArchiveRollback(owner, "first", true, snapshots))
        assertNodesEqual(
            "archive batch restore after restart",
            archiveWithRange.messageNodes,
            repository.getConversationById(first.id)?.messageNodes
        )
        assertTrue(repository.searchMessages("archive").isNotEmpty())
        assertEquals("UNCHANGED", repository.inspectArchiveRollback(owner, "first"))
    }

    @Test
    fun moveSelectedArchiveNodesPreservesSearchAndReplayAcrossRestart() = runBlocking {
        val owner = Uuid.random()
        val rows = listOf(
            ArchiveInputMessage(1, "user", "quartzmove", sourceMessageId = "move"),
            ArchiveInputMessage(2, "user", "quartzkeep", sourceMessageId = "keep"),
        )
        val source = archiveInputWindow(owner, "fixture", "one", "One", rows, "first", 1)
        val destination = archiveInputWindow(
            owner,
            "fixture",
            "two",
            "Two",
            listOf(ArchiveInputMessage(1, "user", "original")),
            "second",
            1
        )
        repository.appendArchiveToolBatch(source, "first", 1)
        repository.appendArchiveToolBatch(destination, "second", 1)
        val store = ArchiveSnapshotStore(File(directory, "snapshots"))
        val outsider = archiveInputWindow(
            Uuid.random(),
            "fixture",
            "one",
            "Other assistant",
            listOf(ArchiveInputMessage(1, "user", "outsider")),
            "outside",
            1
        )
        repository.appendArchiveToolBatch(outsider, "outside", 1)
        val windows = repository.sourceVisibilityWindows(owner, "fixture", true)
        assertEquals(setOf(source.id, destination.id), windows)
        assertTrue(runCatching {
            repository.changeSourceVisibility(owner, "fixture", true, setOf(source.id), store)
        }.isFailure)
        assertEquals(windows, repository.sourceVisibilityWindows(owner, "fixture", true))
        val hide = repository.changeSourceVisibility(owner, "fixture", true, windows, store)
        assertEquals("archive_source_hide", repository.archiveImportReceipt(owner, hide)?.action)
        database.close()
        open()
        assertTrue(repository.sourceVisibilityWindows(owner, "fixture", true).isEmpty())
        assertEquals(windows, repository.sourceVisibilityWindows(owner, "fixture", false))
        assertTrue(
            requireNotNull(repository.getConversationById(outsider.id)).currentMessages.none { it.isHiddenFromTimeline }
        )
        repository.changeSourceVisibility(owner, "fixture", false, windows, store)
        assertEquals(windows, repository.sourceVisibilityWindows(owner, "fixture", true))
        val before = requireNotNull(repository.getConversationById(source.id)).messageNodes
        val destinationBefore = requireNotNull(repository.getConversationById(destination.id)).messageNodes
        assertTrue(runCatching {
            repository.relocateArchiveNodes(owner, "first", "second", setOf("move", "missing"), null, store)
        }.isFailure)
        val op = repository.relocateArchiveNodes(owner, "first", "second", setOf("move"), null, store)
        assertEquals(destination.id.toString(), repository.searchMessages("quartzmove").single().conversationId)
        assertEquals(source.id.toString(), repository.searchMessages("quartzkeep").single().conversationId)
        val retry = archiveInputWindow(owner, "fixture", "one", "One", rows, "retry", 2)
        assertEquals(0, repository.appendArchiveToolBatch(retry, "retry", 2).newMessages)
        database.close()
        open()
        val undo = repository.relocateArchiveNodes(owner, "first", "second", null, op, store)
        assertEquals(undo, repository.relocateArchiveNodes(owner, "first", "second", null, op, store))
        assertEquals(before, repository.getConversationById(source.id)?.messageNodes)
        assertEquals(destinationBefore, repository.getConversationById(destination.id)?.messageNodes)
        assertEquals(source.id.toString(), repository.searchMessages("quartzmove").single().conversationId)
        val targetId = before.first().currentMessage.id
        assertTrue(runCatching {
            repository.purgeArchive(Uuid.random(), source.id, "first", "message", targetId, store)
        }.isFailure)
        val purge = repository.purgeArchive(owner, source.id, "first", "message", targetId, store)
        assertTrue(repository.searchMessages("quartzmove").isEmpty())
        assertEquals(1, repository.searchMessages("quartzkeep").size)
        assertEquals(0, repository.appendArchiveToolBatch(retry, "retryAfterPurge", 3).newMessages)
        val replayed = repository.mergeArchiveImport(listOf(source))
        assertEquals(0, replayed.newMessages)
        database.close()
        open()
        assertTrue(repository.searchMessages("quartzmove").isEmpty())
        val restored = repository.purgeArchive(owner, source.id, purge, "undo", null, store)
        assertEquals(restored, repository.purgeArchive(owner, source.id, purge, "undo", null, store))
        assertEquals(before, repository.getConversationById(source.id)?.messageNodes)
        assertEquals(1, repository.searchMessages("quartzmove").size)
        for (scope in listOf("batch", "window")) {
            val opId = repository.purgeArchive(owner, source.id, "first", scope, null, store)
            assertTrue(repository.searchMessages("quartzkeep").isEmpty())
            assertTrue(repository.searchMessages("quartzmove").isEmpty())
            repository.purgeArchive(owner, source.id, opId, "undo", null, store)
            assertEquals(before, repository.getConversationById(source.id)?.messageNodes)
        }
        assertEquals(windows, repository.sourcePurgeWindows(owner, "fixture", null))
        assertTrue(runCatching {
            repository.purgeArchiveSource(owner, "fixture", null, setOf(source.id), store)
        }.isFailure)
        val all = repository.purgeArchiveSource(owner, "fixture", null, windows, store)
        val receipt = requireNotNull(repository.archiveImportReceipt(owner, all))
        assertEquals("archive_source_purge", receipt.action)
        assertEquals("fixture", receipt.targetRef)
        assertTrue(repository.sourcePurgeWindows(owner, "fixture", null).isEmpty())
        assertTrue(repository.searchMessages("quartzkeep").isEmpty())
        assertTrue(repository.searchMessages("original").isEmpty())
        assertEquals(1, repository.searchMessages("outsider").size)
        assertTrue(runCatching { repository.sourcePurgeWindows(outsider.assistantId, null, all) }.isFailure)
        database.close()
        open()
        assertEquals(windows, repository.sourcePurgeWindows(owner, null, all))
        val manifest = JsonInstant.decodeFromString<Map<String, String>>(requireNotNull(receipt.detail))
        val lastSnapshot = File(directory, "snapshots/${manifest.values.last()}.snapshot")
        val bytes = lastSnapshot.readBytes()
        lastSnapshot.writeBytes(byteArrayOf(1))
        assertTrue(runCatching { repository.purgeArchiveSource(owner, null, all, windows, store) }.isFailure)
        assertTrue(repository.sourcePurgeWindows(owner, "fixture", null).isEmpty())
        assertTrue(repository.searchMessages("quartzkeep").isEmpty())
        lastSnapshot.writeBytes(bytes)
        val undoSource = repository.purgeArchiveSource(owner, null, all, windows, store)
        assertEquals(undoSource, repository.purgeArchiveSource(owner, null, all, windows, store))
        assertEquals(before, repository.getConversationById(source.id)?.messageNodes)
        assertEquals(destinationBefore, repository.getConversationById(destination.id)?.messageNodes)
        assertEquals(source.id.toString(), repository.searchMessages("quartzkeep").single().conversationId)
        assertEquals(destination.id.toString(), repository.searchMessages("original").single().conversationId)

        val finalizedMessagePurge = repository.purgeArchive(owner, source.id, "first", "message", targetId, store)
        assertEquals(0, repository.finalizeArchivePurge(owner, finalizedMessagePurge, store))
        assertTrue(repository.searchMessages("quartzmove").isEmpty())
        assertTrue(runCatching {
            repository.purgeArchive(owner, source.id, finalizedMessagePurge, "undo", null, store)
        }.isFailure)

        val finalWindows = repository.sourcePurgeWindows(owner, "fixture", null)
        val finalizedSourcePurge = repository.purgeArchiveSource(owner, "fixture", null, finalWindows, store)
        assertEquals(0, repository.finalizeArchiveSourcePurge(owner, finalizedSourcePurge, store))
        assertTrue(repository.searchMessages("quartzkeep").isEmpty())
        assertTrue(repository.searchMessages("original").isEmpty())
        assertTrue(runCatching {
            repository.purgeArchiveSource(owner, null, finalizedSourcePurge, finalWindows, store)
        }.isFailure)
        assertRowidTableMatches()
    }

    @Test
    fun segmentEditsShareLedgerAndRestoreSourceLinksAcrossRestart() = runBlocking {
        val library = assistantId.toString()
        val archive = conversation("segment fixture", UIMessage.user("rawsegmentfixture"))
        repository.insertConversation(archive)
        val source = AtomicMemoryRepository.chatSourceRef(
            archive.id.toString(),
            archive.currentMessages.first().id.toString()
        )
        fun atoms() = AtomicMemoryRepository(database.memoryAtomDao(), database.objectReferenceDao())
        fun ledger() = MemoryRepository(database.memoryDao(), atoms())
        val atom = atoms().create(library, "fixture evidence", sourceKind = "CHAT", sourceRef = source)
        val path = "/segments/fixture.md"
        suspend fun invoke(args: JsonObject): JsonObject {
            val service = MemorySegmentService(ledger(), atoms(), database, File(directory, "segment-revisions"))
            val tool = memorySegmentTool(library, service, DaddyHomeRepository(database.daddyHomeDao()))
            return Json.parseToJsonElement((tool.execute(args).single() as UIMessagePart.Text).text).jsonObject
        }
        fun write(version: String, body: String) = buildJsonObject {
            put("action", "write")
            put("path", path)
            put("body", body)
            put("ifVersion", version)
            put("eligible", false)
            put("sourceAtomIds", buildJsonArray { add(JsonPrimitive(atom.id)) })
        }
        val home = DaddyHomeRepository(database.daddyHomeDao())
        home.grant(DaddyCapability.TOOL_EXECUTE)
        assertTrue(runCatching { invoke(write("new", "fixture one")) }.isFailure)
        home.grant(DaddyCapability.MEMORY_WRITE)
        val first = invoke(write("new", "fixture one"))
        assertEquals(source, first.getValue("sourceArchiveRefs").jsonArray.single().jsonPrimitive.content)
        assertEquals(
            "CHAT:$source",
            first.getValue("sourceRefs").jsonArray.single().jsonPrimitive.content,
        )
        assertFalse(requireNotNull(ledger().getFile(library, path)).segmentEligible)
        assertEquals(listOf(atom.id), atoms().getAtoms(library).map { it.id })
        val version = first.getValue("version").jsonPrimitive.content
        val policy = invoke(buildJsonObject {
            put("action", "policy")
            put("path", path)
            put("ifVersion", version)
            put("scope", "project:fixture")
            put("dormant", true)
            put("eligible", true)
        })
        val scoped = requireNotNull(ledger().getFile(library, path))
        assertFalse(scoped.segmentEligible)
        assertTrue(scoped.segmentMatches(null, null, "fixture"))
        assertFalse(scoped.segmentMatches(null, null, "other"))
        invoke(buildJsonObject {
            put("action", "undo")
            put("operationId", policy.getValue("operationId"))
        })
        assertEquals(version, requireNotNull(ledger().getFile(library, path)).version)
        val edit = invoke(write(version, "fixture two"))
        assertTrue(runCatching { invoke(write(version, "stale")) }.isFailure)
        assertEquals("fixture two", requireNotNull(ledger().getFile(library, path)).body.trim())
        database.close()
        open()
        val revision = buildJsonObject {
            put("action", "revision")
            put("operationId", edit.getValue("operationId"))
        }
        assertTrue(runCatching { invoke(revision) }.isFailure)
        val undo = buildJsonObject {
            put("action", "undo")
            put("operationId", edit.getValue("operationId"))
        }
        val reverted = invoke(undo)
        assertEquals(version, reverted.getValue("version").jsonPrimitive.content)
        assertEquals(reverted.getValue("operationId"), invoke(undo).getValue("operationId"))
        run {
            val read = buildJsonObject {
                put("action", "read")
                put("path", path)
            }
            assertTrue(runCatching { invoke(read) }.isFailure)
            DaddyHomeRepository(database.daddyHomeDao()).grant(DaddyCapability.MEMORY_READ)
            assertEquals(atom.id, invoke(read).getValue("sourceAtomIds").jsonArray.single().jsonPrimitive.content)
            val previous = invoke(revision)
            assertEquals(first.getValue("version"), previous.getValue("version"))
            assertEquals(first.getValue("updatedAt"), previous.getValue("updatedAt"))
            assertEquals("fixture one", previous.getValue("body").jsonPrimitive.content.trim())
            assertEquals(first.getValue("sourceArchiveRefs"), previous.getValue("sourceArchiveRefs"))

            val generation = MemorySegmentService(ledger(), atoms(), database, File(directory, "segment-revisions"))
            val selectedIds = listOf(atom.id)
            val evidence = generation.generationEvidence(library, selectedIds)
            val draftPath = "/segments/regenerated-fixture.md"
            atoms().upsert(atom.copy(statement = "changed during generation"))
            assertTrue(runCatching {
                generation.write(library, draftPath, "new", "stale draft", selectedIds, null, null, null, evidence, "fixture/model")
            }.isFailure)
            assertEquals(null, ledger().getFile(library, draftPath))
            val fresh = generation.generationEvidence(library, selectedIds)
            val (generationId, _) = generation.write(library, draftPath, "new", "fresh draft", selectedIds, null, null, null, fresh, "fixture/model")
            val generated = invoke(buildJsonObject {
                put("action", "read")
                put("path", draftPath)
            })
            assertEquals("fixture/model", generated.getValue("generatedByModel").jsonPrimitive.content)
            assertEquals(first.getValue("sourceArchiveRefs"), generated.getValue("sourceArchiveRefs"))
            // Evidence version uses the material statement, excerpt and provenance, not access counters.
            assertTrue(ledger().getContextFiles(library).any { it.path == draftPath })
            val freshAtom = requireNotNull(atoms().getAtom(library, atom.id))
            atoms().upsert(freshAtom.copy(surfaceCount = freshAtom.surfaceCount + 1, updatedAt = freshAtom.updatedAt + 1))
            assertTrue(ledger().getContextFiles(library).any { it.path == draftPath })
            atoms().upsert(freshAtom.copy(statement = "corrected fixture"))
            assertTrue(ledger().getContextFiles(library).none { it.path == draftPath })
            assertTrue(runCatching { generation.read(library, draftPath) }.isFailure)
            assertEquals("fresh draft", requireNotNull(ledger().getFile(library, draftPath)).body.trim())
            assertEquals(generated.getValue("version").jsonPrimitive.content, generation.versionForRewrite(library, draftPath))
            atoms().upsert(freshAtom)
            assertTrue(ledger().getContextFiles(library).any { it.path == draftPath })
            generation.undo(library, generationId)
            assertEquals(null, ledger().getFile(library, draftPath))
            atoms().upsert(atom)

            val historicalPath = "/historical-ledger/entry.md"
            val additional = atoms().create(
                library,
                "additional fixture",
                sourceKind = AtomicMemoryRepository.MARKDOWN_SOURCE,
                sourceRef = historicalPath,
            )
            fun sources(expected: JsonElement, add: String? = null, remove: String? = null) = buildJsonObject {
                put("action", "change_sources")
                put("path", path)
                put("ifVersion", expected)
                add?.let { put("addAtomIds", buildJsonArray { add(JsonPrimitive(it)) }) }
                remove?.let { put("removeAtomIds", buildJsonArray { add(JsonPrimitive(it)) }) }
            }
            val initialVersion = first.getValue("version")
            assertTrue(runCatching { invoke(sources(initialVersion, remove = atom.id)) }.isFailure)
            assertTrue(runCatching { invoke(sources(initialVersion, add = "missing-fixture")) }.isFailure)
            val changed = invoke(sources(initialVersion, add = additional.id, remove = atom.id))
            assertTrue(changed.getValue("sourceArchiveRefs").jsonArray.isEmpty())
            assertEquals(
                "MARKDOWN:$historicalPath",
                changed.getValue("sourceRefs").jsonArray.single().jsonPrimitive.content,
            )
            assertEquals(additional.id, changed.getValue("sourceAtomIds").jsonArray.single().jsonPrimitive.content)
            assertEquals(first.getValue("body"), changed.getValue("body"))
            assertEquals(first.getValue("eligible"), changed.getValue("eligible"))
            assertTrue(runCatching { invoke(sources(initialVersion, add = atom.id)) }.isFailure)
            database.close()
            open()
            val restored =
                invoke(buildJsonObject {
                    put("action", "undo")
                    put("operationId", changed.getValue("operationId"))
                })
            assertEquals(initialVersion, restored.getValue("version"))
            assertEquals(first.getValue("sourceArchiveRefs"), restored.getValue("sourceArchiveRefs"))
            assertEquals(first.getValue("sourceRefs"), restored.getValue("sourceRefs"))

            suspend fun search(query: String, after: String? = null) = invoke(buildJsonObject {
                put("action", "search")
                put("query", query)
                put("limit", 1)
                after?.let { put("after", it) }
            })
            val secondPath = "/segments/z.md"
            invoke(JsonObject(write("new", "fixture three") + ("path" to JsonPrimitive(secondPath))))
            val page = search("FIXTURE")
            assertEquals(path, page.getValue("next").jsonPrimitive.content)
            val lastPage = search("fixture", path)
            assertFalse(lastPage.containsKey("next"))
            assertEquals(
                secondPath,
                lastPage.getValue("segments").jsonArray.single().jsonObject.getValue("path").jsonPrimitive.content
            )
            assertTrue(search("unmatched").getValue("segments").jsonArray.isEmpty())
            fun input(ref: String, rev: String) = buildJsonObject {
                put("path", ref)
                put("ifVersion", rev)
            }
            fun draft(ref: String, body: String) = buildJsonObject {
                put("path", ref)
                put("body", body)
                put("sourceAtomIds", buildJsonArray { add(JsonPrimitive(atom.id)) })
            }
            suspend fun group(
                action: String,
                inputs: List<JsonObject>,
                outputs: List<JsonObject>
            ) = invoke(buildJsonObject {
                put("action", action)
                put("inputs", buildJsonArray { inputs.forEach { add(it) } })
                put("outputs", buildJsonArray { outputs.forEach { add(it) } })
            })
            suspend fun undoGroup(result: JsonObject) = invoke(buildJsonObject {
                put("action", "undo")
                put("operationId", result.getValue("operationId"))
            })
            val combined = "/segments/combined.md"
            val groupLeft = "/segments/group-left.md"
            val groupRight = "/segments/group-right.md"
            suspend fun seed(target: String) = invoke(
                JsonObject(write("new", "fixture") + ("path" to JsonPrimitive(target)))
            )
            val groupLeftVersion = seed(groupLeft).getValue("version").jsonPrimitive.content
            val second = seed(groupRight).getValue("version").jsonPrimitive.content
            val parents = listOf(input(groupLeft, groupLeftVersion), input(groupRight, second))
            val merged = group("merge", parents, listOf(draft(combined, "joined fixture")))
            assertEquals(null, ledger().getFile(library, groupLeft))
            val joined = requireNotNull(ledger().getFile(library, combined))
            assertFalse(joined.segmentEligible)
            val children = listOf(draft(groupLeft, "part one"), draft(groupRight, "part two"))
            val split = group("split", listOf(input(combined, joined.version)), children)
            assertEquals(null, ledger().getFile(library, combined))
            assertEquals("part two", requireNotNull(ledger().getFile(library, groupRight)).body.trim())
            database.close()
            open()
            val undoSplit = undoGroup(split)
            assertEquals(undoSplit.getValue("operationId"), undoGroup(split).getValue("operationId"))
            assertEquals(joined, ledger().getFile(library, combined))
            assertTrue(runCatching { undoGroup(merged) }.isFailure)
            val restoredSplit = group("split", listOf(input(combined, joined.version)), children)
            val left = requireNotNull(ledger().getFile(library, groupLeft))
            invoke(JsonObject(write(left.version, "later edit") + ("path" to JsonPrimitive(groupLeft))))
            assertTrue(runCatching { undoGroup(restoredSplit) }.isFailure)
            assertEquals("part two", requireNotNull(ledger().getFile(library, groupRight)).body.trim())
            val removed =
                invoke(buildJsonObject {
                    put("action", "delete")
                    put("path", path)
                    put("ifVersion", version)
                })
            assertEquals(null, ledger().getFile(library, path))
            assertFalse(invoke(revision).getValue("hasFile").jsonPrimitive.boolean)
            invoke(buildJsonObject {
                put("action", "undo")
                put("operationId", removed.getValue("operationId"))
            })
            assertEquals("fixture one", invoke(read).getValue("body").jsonPrimitive.content.trim())
        }
        assertEquals(archive.id.toString(), repository.searchMessages("rawsegmentfixture").single().conversationId)
    }

    @Test
    fun activeRecallHonorsGrantsAndPersistsOnlyActuallySelectedAtoms() = runBlocking {
        val library = assistantId.toString()
        val archive = conversation("recall fixture", UIMessage.user("quartz raw fixture"))
        repository.insertConversation(archive)
        val atoms = AtomicMemoryRepository(database.memoryAtomDao(), database.objectReferenceDao())
        atoms.create(library, "quartz first")
        atoms.create(library, "quartz second")
        val home = DaddyHomeRepository(database.daddyHomeDao())
        val tool = buildActiveMemoryRecallTools(
            atoms,
            repository,
            library,
            assistantId,
            archive.id,
            database,
            home
        ) { 200 }
            .single { it.name == "memory_recall" }
        suspend fun recall(vararg extra: Pair<String, JsonElement>): JsonObject {
            val args = buildJsonObject {
                put("query", "quartz")
                put("limit", 1)
                put("token_budget", 5_000)
                for ((key, value) in extra) put(key, value)
            }
            return Json.parseToJsonElement((tool.execute(args).single() as UIMessagePart.Text).text).jsonObject
        }
        home.grant(DaddyCapability.TOOL_EXECUTE)
        assertTrue(runCatching { recall("include_archive" to JsonPrimitive(false)) }.isFailure)
        home.grant(DaddyCapability.MEMORY_READ)
        assertTrue(runCatching { recall() }.isFailure)
        val first = recall("include_archive" to JsonPrimitive(false))
        assertEquals(200, first.getValue("token_budget").jsonPrimitive.int)
        assertEquals(1, first.getValue("atoms").jsonArray.size)
        val ranking = first.getValue("ranking").jsonArray
        assertEquals("TOP_K_LIMIT", ranking.last().jsonObject.getValue("filtered_reason").jsonPrimitive.content)
        val traceId = first.getValue("operationId").jsonPrimitive.content
        assertEquals(1, database.memoryAtomDao().getInjectedAtomIds(traceId).size)
        home.grant(DaddyCapability.ARCHIVE_READ)
        val bySource = recall("source_ref" to JsonPrimitive(archive.id.toString()))
        assertEquals(1, bySource.getValue("archive").jsonArray.size)
        assertTrue(recall("source_ref" to JsonPrimitive("nonexistent-source")).getValue("archive").jsonArray.isEmpty())
        val strict = recall("threshold" to JsonPrimitive(3.0))
        assertTrue(strict.getValue("atoms").jsonArray.isEmpty())
        assertEquals(1, strict.getValue("archive").jsonArray.size)
        val zero = recall("token_budget" to JsonPrimitive(0))
        assertEquals(0, zero.getValue("injected_tokens").jsonPrimitive.int)
        database.close()
        open()
        assertEquals("memory_recall", database.daddyHomeDao().atomOperationReceipt(library, "daddy", traceId)?.action)
    }

    @Test
    fun activeRecallReturnsCompactPreviewsAndPagesAuthorizedOriginals() = runBlocking {
        val library = assistantId.toString()
        val original = "前".repeat(720) + " quartz page marker " + "后".repeat(7_000)
        val message = UIMessage.user(original)
        val nearby = UIMessage.user("quartz nearby")
        val archive = conversation("recall fixture", message, nearby)
        repository.insertConversation(archive)
        val atoms = AtomicMemoryRepository(database.memoryAtomDao(), database.objectReferenceDao())
        val home = DaddyHomeRepository(database.daddyHomeDao())
        home.grant(DaddyCapability.TOOL_EXECUTE)
        home.grant(DaddyCapability.MEMORY_READ)
        home.grant(DaddyCapability.ARCHIVE_READ)
        val tool = buildActiveMemoryRecallTools(atoms, repository, library, assistantId, archive.id, database, home) { 200 }
            .single { it.name == "memory_recall" }
        suspend fun call(args: JsonObject): JsonObject =
            Json.parseToJsonElement((tool.execute(args).single() as UIMessagePart.Text).text).jsonObject
        val search = call(buildJsonObject { put("query", "quartz") })
        val hits = search.getValue("archive").jsonArray
        val preview = hits.first { it.jsonObject["source"]!!.jsonObject["message_id"]!!.jsonPrimitive.content == message.id.toString() }.jsonObject
        assertTrue(preview.getValue("text").jsonPrimitive.content.contains("quartz"))
        assertTrue(preview.getValue("text").jsonPrimitive.content.length <= 640)
        assertTrue(preview.getValue("text_truncated").jsonPrimitive.boolean)
        assertTrue(preview.getValue("context").jsonArray.isEmpty())
        suspend fun page(offset: Int, id: Uuid = archive.id, version: String? = null): JsonObject =
            call(buildJsonObject {
                put("conversation_id", id.toString())
                put("message_id", message.id.toString())
                put("text_offset", offset)
                put("text_limit", 6_000)
                version?.let { put("if_source_version", it) }
            })
        val first = page(0).getValue("archive").jsonArray.single().jsonObject
        val version = first.getValue("source_version").jsonPrimitive.content
        val second = page(first.getValue("next_text_offset").jsonPrimitive.int, version = version)
            .getValue("archive").jsonArray.single().jsonObject
        assertTrue(runCatching { page(0, version = "stale") }.isFailure)
        assertEquals(original, first.getValue("text").jsonPrimitive.content + second.getValue("text").jsonPrimitive.content)
        assertTrue(page(0, Uuid.random()).getValue("archive").jsonArray.isEmpty())
    }

    @Test
    fun atomizationIsOneAtomicReplayableAndReversibleBatch() = runBlocking {
        val actor = Assistant(id = assistantId, name = "FixtureAire", enableMemory = true)
        val library = actor.memoryId
        val archive = archiveInputWindow(
            assistantId, "fixture", "candidate", "Batch fixture",
            listOf(ArchiveInputMessage(1, "user", "initial"), ArchiveInputMessage(2, "user", "edited fact"),
                ArchiveInputMessage(3, "user", "a new fact"), ArchiveInputMessage(4, "user", "a new fact")),
            "candidate-origin", 1
        )
        repository.appendArchiveToolBatch(archive, "candidate-origin", 1)
        val refs = requireNotNull(repository.getConversationById(archive.id)).messageNodes.map {
            AtomicMemoryRepository.chatSourceRef(archive.id.toString(), it.currentMessage.id.toString())
        }
        val atoms = AtomicMemoryRepository(database.memoryAtomDao(), database.objectReferenceDao())
        val settings = Settings(assistants = listOf(actor))
        val service = AtomMergeService(database, atoms, MemoryGalaxyService(database), File(directory, "candidate-test"),
            candidateSettings = { settings }, candidateArchive = repository)
        val base = atoms.create(library, "initial", sourceKind = "CHAT", sourceRef = refs[0])
            .copy(sourceExcerpt = "隐：「initial」").also { atoms.upsert(it) }
        val rows = listOf(
            AtomCandidate("create", "a new fact", refs[2]),
            AtomCandidate("create", "a new fact", refs[3]),
            AtomCandidate("update", "edited fact", refs[1], base.id, base.updatedAt),
            AtomCandidate("merge", "edited fact", refs[1], base.id, base.updatedAt),
        )
        val before = atoms.getAtoms(library)
        assertTrue(runCatching {
            service.commitCandidates(library, rows, "bad-source", actorId = actor.id) { check(it.source != refs.last()) }
        }.isFailure)
        assertEquals(before, atoms.getAtoms(library))
        val receipt = service.commitCandidates(library, rows, "first-batch", actorId = actor.id) { check(it.source in refs) }
        assertEquals(receipt, service.commitCandidates(library, rows, "first-batch", actorId = actor.id) { error("replayed") })
        assertTrue(runCatching { service.commitCandidates(library, rows.take(1), "first-batch", actorId = actor.id) {} }.isFailure)
        assertEquals(before.size + 2, atoms.getAtoms(library).size)
        val repeated = atoms.getAtoms(library).filter { it.statement == "a new fact" }
        assertEquals(2, repeated.size)
        assertEquals(setOf(setOf(refs[2]), setOf(refs[3])), repeated.map {
            atoms.sourcesOf(library, it.id).map { ref -> ref.second }.toSet()
        }.toSet())
        assertEquals("edited fact", atoms.getAtom(library, base.id)?.statement)
        assertEquals(setOf(refs[0], refs[1]), atoms.sourcesOf(library, base.id).map { it.second }.toSet())
        val undo = service.undo(library, receipt, "memory_atom_batch")
        assertEquals(undo, service.undo(library, receipt, "memory_atom_batch"))
        assertEquals("initial", atoms.getAtom(library, base.id)?.statement)
        assertEquals(listOf("CHAT" to refs[0]), atoms.sourcesOf(library, base.id))
    }

    @Test
    fun candidateCreatesNeverTouchHiddenFixedOrIndependentSameTextAtoms() = runBlocking {
        val actor = Assistant(id = assistantId, name = "FixtureAire", enableMemory = true)
        val library = actor.memoryId
        val atoms = AtomicMemoryRepository(database.memoryAtomDao(), database.objectReferenceDao())
        val galaxies = MemoryGalaxyService(database)
        val galaxyRepo = MemoryGalaxyRepository(database.memoryGalaxyDao(), database.memoryAtomDao(), galaxies)
        val settings = Settings(assistants = listOf(actor))
        val service = AtomMergeService(database, atoms, galaxies, File(directory, "candidate-isolation"),
            candidateSettings = { settings }, candidateArchive = repository)
        suspend fun source(key: String, text: String, role: String = "user"): Pair<Conversation, String> {
            val input = archiveInputWindow(actor.id, key, key, "Fixture", listOf(ArchiveInputMessage(1, role, text)), key, 1)
            repository.appendArchiveToolBatch(input, key, 1)
            val actual = requireNotNull(repository.getConversationById(input.id))
            return actual to AtomicMemoryRepository.chatSourceRef(actual.id.toString(), actual.currentMessages.single().id.toString())
        }
        val mint = "我喜欢薄荷茶"
        val lemon = "我喜欢柠檬茶"
        val hidden = source("candidate-hidden-origin", mint)
        val fixed = source("candidate-fixed-origin", lemon)
        val oldHidden = atoms.create(library, mint, sourceKind = "CHAT", sourceRef = hidden.second)
            .copy(sourceExcerpt = "隐：「$mint」").also { atoms.upsert(it) }
        val oldFixed = atoms.create(library, lemon, sourceKind = "CHAT", sourceRef = fixed.second)
            .copy(sourceExcerpt = "隐：「$lemon」").also { atoms.upsert(it) }
        val fixedGalaxy = galaxyRepo.create(library, "固定星系", "fixture")
        assertTrue(galaxyRepo.addAtomToGalaxy(oldFixed.id, fixedGalaxy.id, "fixture"))
        galaxies.lock(library, UniverseActor.User, fixedGalaxy.id, "FIXED")
        repository.changeSourceVisibility(actor.id, "candidate-hidden-origin", true, setOf(hidden.first.id),
            ArchiveSnapshotStore(File(directory, "candidate-hidden-snapshot")))
        assertTrue(requireNotNull(repository.getConversationById(hidden.first.id)).currentMessages.single().isHiddenFromTimeline)
        val beforeHidden = atoms.revision(library, oldHidden.id)
        val beforeFixed = atoms.revision(library, oldFixed.id)
        val memberships = database.memoryGalaxyDao().getMembershipsForAtom(oldFixed.id)
        val freshMint = source("candidate-mint", mint).second
        val freshLemon = source("candidate-lemon", lemon).second
        val attribution = "林岚喜欢红茶"
        val user = source("candidate-user", attribution).second
        val assistant = source("candidate-assistant", attribution, "assistant").second
        val episode = "今天去公园散步"
        val event1 = source("candidate-event-1", episode).second
        val event2 = source("candidate-event-2", episode).second
        val rows = listOf(
            AtomCandidate("create", mint, freshMint), AtomCandidate("create", lemon, freshLemon),
            AtomCandidate("create", attribution, user, interpretation = attribution),
            AtomCandidate("create", attribution, assistant, speaker = actor.name, interpretation = attribution),
            AtomCandidate("create", episode, event1), AtomCandidate("create", episode, event2),
        )
        val allowed = rows.map { it.source }.toSet()
        val receipt = service.commitCandidates(library, rows, "isolated-create", actorId = actor.id) { check(it.source in allowed) }
        assertEquals(beforeHidden, atoms.revision(library, oldHidden.id))
        assertEquals(beforeFixed, atoms.revision(library, oldFixed.id))
        assertEquals(memberships, database.memoryGalaxyDao().getMembershipsForAtom(oldFixed.id))
        val created = atoms.getAtoms(library).filter { it.id !in setOf(oldHidden.id, oldFixed.id) }
        assertEquals(6, created.size)
        assertEquals(allowed.map { setOf(it) }.toSet(), created.map { atom ->
            atoms.sourcesOf(library, atom.id).map { it.second }.toSet()
        }.toSet())
        assertEquals(2, created.count { it.statement == attribution })
        assertEquals(2, created.count { it.statement == episode })
        val authored = created.single { it.sourceRef == user }
        val authoredBefore = atoms.revision(library, authored.id)
        val differentSpeaker = AtomCandidate("merge", attribution, assistant, authored.id, authored.updatedAt,
            speaker = actor.name, interpretation = attribution)
        assertTrue(runCatching {
            service.commitCandidates(library, listOf(differentSpeaker), "deny-other-speaker", actorId = actor.id) {}
        }.isFailure)
        assertEquals(authoredBefore, atoms.revision(library, authored.id))
        val noProof = AtomMergeService(database, atoms, galaxies, File(directory, "candidate-missing-auth"))
        val literal = AtomCandidate("merge", attribution, user, authored.id, authored.updatedAt, interpretation = attribution)
        assertTrue(runCatching { noProof.commitCandidates(library, listOf(literal), "deny-missing-auth") {} }.isFailure)
        assertEquals(authoredBefore, atoms.revision(library, authored.id))
        // Explicit ID/version still does not authorize an excluded old target.
        for ((old, ref) in listOf(beforeHidden.atom to freshMint, beforeFixed.atom to freshLemon)) {
            val edit = AtomCandidate("merge", old.statement, ref, old.id, old.updatedAt)
            assertTrue(runCatching { service.commitCandidates(library, listOf(edit), "deny-${old.id}", actorId = actor.id) {} }.isFailure)
        }
        assertEquals(beforeHidden, atoms.revision(library, oldHidden.id))
        assertEquals(beforeFixed, atoms.revision(library, oldFixed.id))
        assertEquals(memberships, database.memoryGalaxyDao().getMembershipsForAtom(oldFixed.id))
        assertEquals(receipt, service.commitCandidates(library, rows, "isolated-create", actorId = actor.id) { error("replayed") })
    }

    @Test
    fun chatMergeRestoresAtomProvenanceRelationsAndManualMemberships() = runBlocking {
        val library = assistantId.toString()
        val archive = archiveInputWindow(
            assistantId,
            "fixture",
            "merge",
            "Merge fixture",
            listOf(ArchiveInputMessage(1, "user", "quartzalpha"), ArchiveInputMessage(2, "user", "quartzbeta")),
            "merge-origin",
            1
        )
        repository.appendArchiveToolBatch(archive, "merge-origin", 1)
        val original = requireNotNull(repository.getConversationById(archive.id)).messageNodes
        val refs = original.map {
            AtomicMemoryRepository.chatSourceRef(
                archive.id.toString(),
                it.currentMessage.id.toString()
            )
        }
        fun atoms() = AtomicMemoryRepository(database.memoryAtomDao(), database.objectReferenceDao())
        fun galaxyService() = MemoryGalaxyService(database)
        fun galaxies() =
            MemoryGalaxyRepository(
                database.memoryGalaxyDao(),
                database.memoryAtomDao(),
                galaxyService(),
            )
        val target = atoms().create(library, "alpha fixture", sourceKind = "CHAT", sourceRef = refs.first())
        val donor = atoms().create(library, "beta fixture", sourceKind = "CHAT", sourceRef = refs.last(), pinned = true)
        val related = atoms().create(library, "third fixture", relations = listOf(donor.id))
        val group = galaxies().create(library, "fixture group", "tester")
        galaxies().addAtomToGalaxy(donor.id, group.id, "tester")
        val membership = database.memoryGalaxyDao().getMembershipsForAtom(donor.id)
        suspend fun invoke(args: JsonObject, memory: String = library, split: Boolean = false): String {
            val service =
                AtomMergeService(
                    database,
                    atoms(),
                    galaxyService(),
                    File(directory, "atom-merges"),
                )
            val home = DaddyHomeRepository(database.daddyHomeDao())
            val tool = if (split) atomSplitTool(memory, service, home) else atomMergeTool(memory, service, home)
            val response = tool.execute(args).single() as UIMessagePart.Text
            return Json.parseToJsonElement(response.text).jsonObject.getValue("operationId").jsonPrimitive.content
        }
        val request = buildJsonObject {
            put("targetAtomId", target.id)
            put("donorAtomIds", buildJsonArray { add(JsonPrimitive(donor.id)) })
            put("statement", "combined fixture")
        }
        val home = DaddyHomeRepository(database.daddyHomeDao())
        home.grant(DaddyCapability.TOOL_EXECUTE)
        assertTrue(runCatching { invoke(request) }.isFailure)
        home.grant(DaddyCapability.MEMORY_WRITE)
        val op = invoke(request)
        assertEquals("combined fixture", atoms().getAtom(library, target.id)?.statement)
        assertEquals("TOMBSTONED", atoms().getAtom(library, donor.id)?.state?.name)
        assertEquals(refs.toSet(), atoms().sourcesOf(library, target.id).map { it.second }.toSet())
        assertEquals(listOf(target.id), atoms().getAtom(library, related.id)?.relations)
        assertEquals(setOf(group.id), galaxies().galaxyIdsForAtom(target.id))
        val mergeFollow =
            database.memoryUniverseDao().changes(library, 100, 0)
                .first { it.kind == "FOLLOW_ATOM_ID" && it.basisJson.orEmpty().contains(op) }
        assertEquals("AIRE", mergeFollow.actorKind)
        assertTrue(database.memoryGalaxyDao().getMembershipsForAtom(target.id).count { it.role == "ANCHOR" } <= 1)
        val undo = buildJsonObject { put("undoOperationId", op) }
        assertTrue(runCatching { invoke(undo, "other") }.isFailure)
        database.close()
        open()
        val restored = invoke(undo)
        assertEquals(restored, invoke(undo))
        assertTrue(
            database.memoryUniverseDao().changes(library, 100, 0)
                .any { it.kind == "FOLLOW_ATOM_ID" && it.basisJson.orEmpty().contains(restored) }
        )
        assertEquals(target.statement, atoms().getAtom(library, target.id)?.statement)
        assertEquals(donor.statement, atoms().getAtom(library, donor.id)?.statement)
        assertEquals(listOf(donor.id), atoms().getAtom(library, related.id)?.relations)
        assertEquals(listOf("CHAT" to refs.first()), atoms().sourcesOf(library, target.id))
        assertEquals(listOf("CHAT" to refs.last()), atoms().sourcesOf(library, donor.id))
        assertEquals(membership, database.memoryGalaxyDao().getMembershipsForAtom(donor.id))
        assertTrue(galaxies().galaxyIdsForAtom(target.id).isEmpty())
        val division = invoke(buildJsonObject {
            put("atomId", donor.id)
            put("statements", buildJsonArray {
                add(JsonPrimitive("part one"))
                add(JsonPrimitive("part two"))
            })
        }, split = true)
        val part = atoms().getAtoms(library).single { it.statement == "part two" }
        assertEquals("part one", atoms().getAtom(library, donor.id)?.statement)
        assertEquals(listOf("CHAT" to refs.last()), atoms().sourcesOf(library, part.id))
        assertEquals(setOf(group.id), galaxies().galaxyIdsForAtom(part.id))
        assertTrue(
            database.memoryUniverseDao().changes(library, 100, 0)
                .any { it.kind == "FOLLOW_ATOM_ID" && it.basisJson.orEmpty().contains(division) }
        )
        assertTrue(database.memoryGalaxyDao().getMembershipsForAtom(part.id).count { it.role == "ANCHOR" } <= 1)
        val undoSplit = buildJsonObject { put("undoOperationId", division) }
        assertTrue(runCatching { invoke(undoSplit) }.isFailure)
        val dependent = atoms().create(library, "dependent fixture", relations = listOf(part.id))
        assertTrue(runCatching { invoke(undoSplit, split = true) }.isFailure)
        assertEquals("part two", atoms().getAtom(library, part.id)?.statement)
        atoms().upsert(dependent.copy(relations = emptyList()))
        database.close()
        open()
        val restoredSplit = invoke(undoSplit, split = true)
        assertEquals(restoredSplit, invoke(undoSplit, split = true))
        assertTrue(
            database.memoryUniverseDao().changes(library, 100, 0)
                .any { it.kind == "FOLLOW_ATOM_ID" && it.basisJson.orEmpty().contains(restoredSplit) }
        )
        assertEquals(donor.statement, atoms().getAtom(library, donor.id)?.statement)
        assertEquals("TOMBSTONED", atoms().getAtom(library, part.id)?.state?.name)
        assertTrue(galaxies().galaxyIdsForAtom(part.id).isEmpty())
        assertEquals(original, requireNotNull(repository.getConversationById(archive.id)).messageNodes)
        assertEquals(archive.id.toString(), repository.searchMessages("quartzbeta").single().conversationId)
    }

    @Test
    fun chatAtomReceiptsAndEditsPreserveArchiveAcrossRestart() = runBlocking {
        val archive = archiveInputWindow(
            assistantId,
            "fixture",
            "atom",
            "Atom fixture",
            listOf(ArchiveInputMessage(1, "user", "quartzhistory"), ArchiveInputMessage(2, "user", "secondfixture")),
            "atom-origin",
            1
        )
        repository.appendArchiveToolBatch(archive, "atom-origin", 1)
        val original = requireNotNull(repository.getConversationById(archive.id)).messageNodes
        val source = AtomicMemoryRepository.chatSourceRef(
            archive.id.toString(),
            original.first().currentMessage.id.toString()
        )
        val secondSource = AtomicMemoryRepository.chatSourceRef(
            archive.id.toString(),
            original.last().currentMessage.id.toString()
        )
        val library = assistantId.toString()
        suspend fun call(
            name: String,
            args: JsonObject,
            memory: String = library,
            chatSource: String = source
        ): JsonObject {
            val atoms = AtomicMemoryRepository(database.memoryAtomDao(), database.objectReferenceDao())
            val tool = buildAtomicMemoryTools(
                atoms,
                memory,
                chatSource,
                database,
                DaddyHomeRepository(database.daddyHomeDao()),
                me.rerere.rikkahub.data.repository.AtomSnapshotStore(File(directory, "atom-revisions"))
            )
                .single { it.name == name }
            return Json.parseToJsonElement((tool.execute(args).single() as UIMessagePart.Text).text).jsonObject
        }
        val home = DaddyHomeRepository(database.daddyHomeDao())
        val create = buildJsonObject {
            put("action", "create")
            put("statement", "fictional fixture")
        }
        home.grant(DaddyCapability.TOOL_EXECUTE)
        assertTrue(runCatching { call("memory_atom_write", create) }.isFailure)
        home.grant(DaddyCapability.MEMORY_WRITE)
        val first = call("memory_atom_write", create)
        val atomId = first.getValue("atom_id")
        val lookup = buildJsonObject { put("atom_id", atomId) }
        assertTrue(runCatching { call("memory_atom_read", lookup) }.isFailure)
        home.grant(DaddyCapability.MEMORY_READ)
        val edit = buildJsonObject {
            put("action", "update")
            put("atom_id", atomId)
            put("expected_updated_at", first.getValue("updated_at"))
            put("statement", "revised fixture")
            put("state", "DORMANT")
            put("activation", 0.25)
        }
        val updated = call("memory_atom_write", edit, chatSource = secondSource)
        assertTrue(runCatching { call("memory_atom_write", edit) }.isFailure)
        database.close()
        open()
        val read = call("memory_atom_read", lookup)
        assertEquals("DORMANT", read.getValue("state").jsonPrimitive.content)
        assertEquals(0.25, read.getValue("activation").jsonPrimitive.double, 0.0)
        assertEquals(
            setOf(source, secondSource),
            read.getValue("sources").jsonArray.map { it.jsonObject.getValue("ref").jsonPrimitive.content }.toSet()
        )
        val receiptArgs = buildJsonObject { put("operationId", updated.getValue("operationId")) }
        val receipt = call("memory_atom_receipt", receiptArgs)
        assertEquals("memory_atom_update", receipt.getValue("action").jsonPrimitive.content)
        assertEquals(
            "not_found",
            call("memory_atom_receipt", receiptArgs, "other").getValue("status").jsonPrimitive.content
        )
        val previous = call("memory_atom_revision", receiptArgs)
        assertEquals("fictional fixture", previous.getValue("statement").jsonPrimitive.content)
        val restoreArgs = JsonObject(receiptArgs + ("restore" to JsonPrimitive(true)))
        val reverted = call("memory_atom_revision", restoreArgs)
        assertEquals("ACTIVE", reverted.getValue("state").jsonPrimitive.content)
        assertEquals("fictional fixture", reverted.getValue("statement").jsonPrimitive.content)
        assertEquals(
            reverted.getValue("operationId"),
            call("memory_atom_revision", restoreArgs).getValue("operationId")
        )
        assertEquals(
            source,
            call(
                "memory_atom_read",
                lookup
            ).getValue("sources").jsonArray.single().jsonObject.getValue("ref").jsonPrimitive.content
        )
        val atoms = AtomicMemoryRepository(database.memoryAtomDao(), database.objectReferenceDao())
        val service =
            me.rerere.rikkahub.data.repository.AtomMergeService(
                database,
                atoms,
                MemoryGalaxyService(database),
                File(directory, "bulk-test"),
            )
        val batch = me.rerere.rikkahub.data.ai.tools.atomBatchTool(
            library,
            source,
            atoms,
            service,
            DaddyHomeRepository(database.daddyHomeDao())
        )
        val another = atoms.create(library, "second test atom", sourceKind = "CHAT", sourceRef = source)
        val before = service.exportSelection(library, listOf(atomId.jsonPrimitive.content, another.id))
        fun patches(stale: Boolean) = buildJsonObject {
            put("patches", buildJsonArray {
                before.forEachIndexed { index, row ->
                    add(buildJsonObject {
                        put("atom_id", row.atom.id)
                        put("expected_updated_at", if (stale && index == 1) -1L else row.atom.updatedAt)
                        put("pinned", true)
                    })
                }
            })
        }
        assertTrue(runCatching { batch.execute(patches(true)) }.isFailure)
        assertEquals(before, service.exportSelection(library, before.map { it.atom.id }))
        val changed = Json.parseToJsonElement(
            (batch.execute(patches(false)).single() as UIMessagePart.Text).text
        ).jsonObject
        assertTrue(service.exportSelection(library, before.map { it.atom.id }).all { it.atom.pinned })
        batch.execute(buildJsonObject { put("undoOperationId", changed.getValue("operationId")) })
        assertFalse(service.exportSelection(library, before.map { it.atom.id }).any { it.atom.pinned })
        val ids = before.map { it.atom.id }
        val revisions = service.exportSelection(library, ids)
        val op = service.changeProvenance(
            library,
            revisions.associate { it.atom.id to it.atom.updatedAt },
            "project:fixture",
            "CHAT" to secondSource,
            setOf("CHAT" to source)
        ) { kind, ref ->
            assertEquals("CHAT", kind)
            assertEquals(secondSource, ref)
        }
        assertTrue(service.exportSelection(library, ids).all {
            it.scope == "project:fixture" &&
                it.sources == setOf("CHAT" to secondSource)
        })
        assertTrue(
            atoms.activeRecall(
                library,
                "fictional fixture",
                250,
                scopeKeys = setOf("project:other")
            ).injectedContent.isEmpty()
        )
        service.undo(library, op, "memory_atom_provenance") { kind, ref ->
            assertEquals("CHAT", kind)
            assertEquals(source, ref)
        }
        assertTrue(service.exportSelection(library, ids).all {
            it.scope == "library" &&
                it.sources == setOf("CHAT" to source)
        })
        val copied = before.map { it.copy(atom = it.atom.copy(id = Uuid.random().toString())) }
        val (imported, count) = service.importSelection(library, copied) { kind, ref ->
            assertEquals("CHAT", kind)
            assertEquals(source, ref)
        }
        assertEquals(2, count)
        assertEquals(copied, service.exportSelection(library, copied.map { it.atom.id }))
        assertEquals(0, service.importSelection(library, copied) { _, _ -> error("duplicate source read") }.second)
        service.undo(library, requireNotNull(imported), "memory_atom_import")
        assertTrue(copied.all { atoms.getAtom(library, it.atom.id)?.state?.name == "TOMBSTONED" })
        call("memory_atom_write", buildJsonObject {
            put("action", "delete")
            put("atom_id", atomId)
        })
        assertTrue(runCatching { call("memory_atom_revision", receiptArgs) }.isFailure)
        assertEquals(original, requireNotNull(repository.getConversationById(archive.id)).messageNodes)
        assertEquals(archive.id.toString(), repository.searchMessages("quartzhistory").single().conversationId)
        val bin = me.rerere.rikkahub.data.archive.WindowRemovalStore(File(directory, "removed-fixture"))
        val batchId = java.util.UUID.randomUUID()
        repository.prepareWindowRemoval(assistantId, listOf(archive.id), batchId, "UI")
        assertTrue(
            runCatching { repository.prepareWindowRemoval(assistantId, listOf(Uuid.random()), batchId, "UI") }.isFailure
        )
        repository.removeSelectedWindow(assistantId, archive.id, batchId, bin, "UI")
        assertTrue(repository.searchMessages("quartzhistory").isEmpty())
        database.close()
        open()
        assertTrue(runCatching { repository.restoreSelectedWindows(Uuid.random(), batchId, bin) }.isFailure)
        assertEquals(1, repository.restoreSelectedWindows(assistantId, batchId, bin))
        assertEquals(0, repository.restoreSelectedWindows(assistantId, batchId, bin))
        assertEquals(original, requireNotNull(repository.getConversationById(archive.id)).messageNodes)
        assertEquals(archive.id.toString(), repository.searchMessages("quartzhistory").single().conversationId)

        val finalBatch = java.util.UUID.randomUUID()
        repository.prepareWindowRemoval(assistantId, listOf(archive.id), finalBatch, "UI")
        repository.removeSelectedWindow(assistantId, archive.id, finalBatch, bin, "UI")
        val finalized = repository.finalizeRemovedWindows(assistantId, finalBatch, bin)
        assertEquals(1, finalized.first)
        assertEquals(0, finalized.second)
        assertTrue(repository.searchMessages("quartzhistory").isEmpty())
        assertTrue(runCatching { repository.restoreSelectedWindows(assistantId, finalBatch, bin) }.isFailure)
    }

    @Test(timeout = 120_000)
    fun chatArchiveToolEnforcesGrantsAndReportsThousandRowsOnReplay() = runBlocking {
        val assistant = Assistant(id = assistantId)
        val home = DaddyHomeRepository(database.daddyHomeDao())
        val settings = Settings(assistants = listOf(assistant))
        val insert = archiveBulkInsertTool(assistant, { settings }, repository, home)
        suspend fun invoke(tool: Tool, args: JsonObject): JsonObject {
            val response = tool.execute(args).single() as UIMessagePart.Text
            return Json.parseToJsonElement(response.text).jsonObject
        }
        val batch = buildJsonObject {
            put("source", "fixture")
            put("conversationId", "historical-window")
            put("messages", buildJsonArray {
                for (ordinal in 1000 downTo 1) {
                    add(buildJsonObject {
                        put("sequence", ordinal)
                        put("role", "user")
                        put("content", "synthetic row $ordinal")
                        put("occurredAt", 1_735_689_600_000L)
                        put("timePrecision", "WINDOW_ANCHOR")
                        put("sourceTime", "January 2025 window")
                    })
                }
            })
        }
        home.grant(DaddyCapability.TOOL_EXECUTE)
        assertTrue(runCatching { invoke(insert, batch) }.isFailure)
        assertEquals(0, repository.countConversations())
        home.grant(DaddyCapability.ARCHIVE_APPEND)
        val first = invoke(insert, batch)
        assertEquals(1000, first.getValue("inserted").jsonPrimitive.int)
        val replay = invoke(insert, batch)
        assertEquals(0, replay.getValue("inserted").jsonPrimitive.int)
        assertEquals(1000, replay.getValue("existing").jsonPrimitive.int)
        val receipt = archiveImportReceiptTool(assistant, repository, home)
        val lookup = buildJsonObject { put("operationId", first.getValue("operationId")) }
        assertTrue(runCatching { invoke(receipt, lookup) }.isFailure)
        home.grant(DaddyCapability.ARCHIVE_READ)
        assertEquals("UNCHANGED", invoke(receipt, lookup).getValue("rollbackInputState").jsonPrimitive.content)
        val stored =
            requireNotNull(
                repository.getConversationById(Uuid.parse(first.getValue("conversationId").jsonPrimitive.content))
            )
        assertEquals((1L..1000L).toList(), stored.currentMessages.map { it.archiveOrigin?.sourceOrder })
        assertTrue(stored.currentMessages.all {
            it.archiveOrigin?.sourceTimePrecision ==
                ArchiveTimePrecision.WINDOW_ANCHOR
        })

        val uncertainBatch = buildJsonObject {
            put("source", "fixture")
            put("conversationId", "uncertain-window")
            put("messages", buildJsonArray {
                add(buildJsonObject {
                    put("sequence", 1)
                    put("role", "user")
                    put("content", "unknown-time-first")
                    put("timePrecision", "UNKNOWN")
                    put("sourceTime", "before dated reply")
                })
                add(buildJsonObject {
                    put("sequence", 2)
                    put("role", "assistant")
                    put("content", "range-time-second")
                    put("occurredAt", 1_735_689_600_000L)
                    put("timePrecision", "RANGE")
                    put("sourceTime", "January 2025")
                })
            })
        }
        val uncertainResult = invoke(insert, uncertainBatch)
        val uncertain = requireNotNull(repository.getConversationById(
            Uuid.parse(uncertainResult.getValue("conversationId").jsonPrimitive.content)
        ))
        assertEquals(listOf(1L, 2L), uncertain.currentMessages.map { it.archiveOrigin?.sourceOrder })
        assertEquals(ArchiveTimePrecision.UNKNOWN, uncertain.currentMessages[0].archiveOrigin?.sourceTimePrecision)
        assertEquals(null, uncertain.currentMessages[0].archiveOrigin?.sourceTimeEpochMillis)
        assertEquals("before dated reply", uncertain.currentMessages[0].archiveOrigin?.sourceTime)
        assertEquals(ArchiveTimePrecision.RANGE, uncertain.currentMessages[1].archiveOrigin?.sourceTimePrecision)
        assertEquals(1_735_689_600_000L, uncertain.currentMessages[1].archiveOrigin?.sourceTimeEpochMillis)
        assertEquals("January 2025", uncertain.currentMessages[1].archiveOrigin?.sourceTime)

        fts.deleteConversation(stored.id.toString())
        assertTrue(fts.search("synthetic").isEmpty())
        val rebuild = archiveRebuildSearchTool(assistant, repository, home)
        assertTrue(runCatching { invoke(rebuild, lookup) }.isFailure)
        home.grant(DaddyCapability.ARCHIVE_EDIT_VERSIONED)
        val other = archiveRebuildSearchTool(Assistant(id = Uuid.random()), repository, home)
        assertTrue(runCatching { invoke(other, lookup) }.isFailure)
        val result = invoke(rebuild, lookup)
        val audited = invoke(receipt, result)
        assertEquals("archive_rebuild_search", audited.getValue("action").jsonPrimitive.content)
        assertEquals(stored.id.toString(), audited.getValue("conversationId").jsonPrimitive.content)
        assertTrue(fts.search("synthetic").isNotEmpty())
        assertEquals(stored.messageNodes, repository.getConversationById(stored.id)?.messageNodes)
        assertRowidTableMatches()
    }

    private fun archiveConversation(
        sourceConversationId: String,
        sourceNodeId: String,
        sourceMessageId: String,
        text: String,
        epochMillis: Long,
        sourceOrder: Long,
    ): Conversation {
        val message = UIMessage.user(text).copy(
            createdAt = LocalDateTime(2024, 1, sourceOrder.toInt(), 0, 0),
            annotations = listOf(
                UIMessageAnnotation.ArchiveOrigin(
                    source = "chatgpt",
                    sourceConversationId = sourceConversationId,
                    sourceConversationTitle = sourceConversationId,
                    sourceNodeId = sourceNodeId,
                    sourceMessageId = sourceMessageId,
                    sourceOrder = sourceOrder,
                    sourceTime = "2024-01-0${sourceOrder}T00:00:00Z",
                    sourceTimeEpochMillis = epochMillis,
                    sourceTimePrecision = ArchiveTimePrecision.EXACT,
                    frontend = "ChatGPT",
                )
            ),
        )
        return Conversation(
            assistantId = assistantId,
            title = sourceConversationId,
            messageNodes = listOf(MessageNode.of(message)),
        )
    }

    private fun conversation(title: String, vararg messages: UIMessage) = Conversation(
        assistantId = assistantId,
        title = title,
        messageNodes = messages.map { MessageNode.of(it) },
    )

    private suspend fun save(conversation: Conversation, insert: Boolean) {
        val entity = ConversationEntity(
            id = conversation.id.toString(),
            assistantId = conversation.assistantId.toString(),
            title = conversation.title,
            nodes = "[]",
            createAt = conversation.createAt.toEpochMilli(),
            updateAt = conversation.updateAt.toEpochMilli(),
            chatSuggestions = "[]",
            isPinned = false,
        )
        if (insert) database.conversationDao().insert(entity) else database.conversationDao().update(entity)
        fts.indexConversation(conversation)
    }

    private fun indexedRowids(): Map<String, Long> =
        database.openHelper.writableDatabase.query("SELECT message_id, rowid FROM message_fts").use {
            buildMap { while (it.moveToNext()) put(it.getString(0), it.getLong(1)) }
        }

    private fun assertRowidTableMatches() {
        val query = "SELECT rowid, conversation_id FROM message_fts ORDER BY rowid"
        val mapped = "SELECT fts_rowid, conversation_id FROM message_fts_rowid ORDER BY fts_rowid"
        assertEquals(rows(query), rows(mapped))
    }

    private fun rows(sql: String): List<Pair<Long, String>> =
        database.openHelper.writableDatabase.query(sql).use {
            buildList { while (it.moveToNext()) add(it.getLong(0) to it.getString(1)) }
        }
}

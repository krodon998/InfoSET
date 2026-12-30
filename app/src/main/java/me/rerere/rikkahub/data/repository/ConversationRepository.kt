package me.rerere.rikkahub.data.repository

import android.database.sqlite.SQLiteBlobTooBigException
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.PagingSource
import androidx.paging.map
import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessageAnnotation
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.isHiddenFromTimeline
import me.rerere.ai.ui.isPermanentlyDeleted
import me.rerere.ai.ui.partIdAt
import me.rerere.ai.ui.withStablePartIds
import me.rerere.rikkahub.data.archive.ArchiveBatchBaseline
import me.rerere.rikkahub.data.archive.ArchiveMessagePatch
import me.rerere.rikkahub.data.archive.ArchiveRollbackSnapshot
import me.rerere.rikkahub.data.archive.ArchiveSnapshotStore
import me.rerere.rikkahub.data.archive.archiveBatchNodes
import me.rerere.rikkahub.data.archive.archiveOrigin
import me.rerere.rikkahub.data.archive.patchArchiveBatch
import me.rerere.rikkahub.data.archive.requireArchiveRelocationClosed
import me.rerere.rikkahub.data.archive.withoutUnchangedArchiveBatch
import me.rerere.rikkahub.data.datastore.ConversationSortOrder
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.dao.ConversationDAO
import me.rerere.rikkahub.data.db.dao.FavoriteDAO
import me.rerere.rikkahub.data.db.dao.MessageNodeDAO
import me.rerere.rikkahub.data.db.entity.ConversationEntity
import me.rerere.rikkahub.data.db.entity.MessageNodeEntity
import me.rerere.rikkahub.data.db.fts.MESSAGE_FTS_PENDING_TABLE
import me.rerere.rikkahub.data.db.fts.MessageFtsManager
import me.rerere.rikkahub.data.db.fts.MessageSearchResult
import me.rerere.rikkahub.data.db.fts.MessageSearchSort
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.model.ArchiveVisibilityScope
import me.rerere.rikkahub.data.model.BranchEndpoint
import me.rerere.rikkahub.data.model.BranchJoin
import me.rerere.rikkahub.data.model.BranchMetadata
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.ConversationConfig
import me.rerere.rikkahub.data.model.ConversationContextMode
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.data.model.MessageReaction
import me.rerere.rikkahub.data.model.branchSwitches
import me.rerere.rikkahub.data.model.deleteMessages
import me.rerere.rikkahub.data.model.invalidateReplySnapshots
import me.rerere.rikkahub.data.model.joinCandidates
import me.rerere.rikkahub.data.model.setArchiveBatchHidden
import me.rerere.rikkahub.data.search.ArchiveBrowseKind
import me.rerere.rikkahub.data.search.ArchiveBrowseResult
import me.rerere.rikkahub.data.search.projectArchive
import me.rerere.rikkahub.data.vault.forOrdinaryChat
import me.rerere.rikkahub.data.vault.sealPrivateVaultParts
import me.rerere.rikkahub.utils.JsonInstant
import java.time.Instant
import kotlin.uuid.Uuid

// Both legacy arrays and the newer envelope are present in migrated databases.
private const val ATOM_SELECTED_PATH = """(CASE json_type(messages) WHEN 'array' THEN '$[' ELSE '$.messages[' END || select_index || ']')"""

private class ImportedHistoryPagingSource(
    private val dao: MessageNodeDAO,
    private val database: AppDatabase,
    private val args: Array<Any>,
    private val preferLatest: () -> Boolean,
) : PagingSource<Int, MessageNode>() {
    private val invalidationScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO
    )

    @Volatile
    private var failedOffset: Int? = null

    @Volatile
    private var repairInvalidationObserved = false

    @Volatile
    private var suppressNextInvalidation = false

    init {
        invalidationScope.launch {
            database.invalidationTracker
                .createFlow("message_node", "conversationentity", emitInitialState = false)
                .collect {
                    // Keep the exact failed generation alive long enough for retry() to replay the
                    // same offset after the malformed row has been repaired.
                    if (failedOffset != null) {
                        repairInvalidationObserved = true
                    } else if (suppressNextInvalidation) {
                        // The repair notification can arrive just after the successful retry.
                        suppressNextInvalidation = false
                    } else {
                        invalidate()
                    }
                }
        }
        registerInvalidatedCallback { invalidationScope.cancel() }
    }

    override fun getRefreshKey(state: androidx.paging.PagingState<Int, MessageNode>): Int? {
        // Paging records the last composed/accessed row, not the reader’s viewport.
        // A pinned conversation refresh must query the current database tail.
        if (preferLatest()) return Int.MAX_VALUE
        val anchor = state.anchorPosition ?: return null
        val page = state.closestPageToPosition(anchor) ?: return null
        return TimelinePaging.refreshKey(
            firstLoaded = state.pages.first().itemsBefore,
            anchor = anchor,
            pageStart = page.itemsBefore,
            pageSize = page.data.size,
            terminal = page.nextKey == null,
        )
    }

    override suspend fun load(params: LoadParams<Int>): LoadResult<Int, MessageNode> {
        var attemptedOffset = params.key ?: 0
        return try {
            val count = dao.importedReaderCount(
                androidx.sqlite.db.SimpleSQLiteQuery(IMPORTED_HISTORY_COUNT_SQL, args)
            )
            val preceding = if (params is LoadParams.Prepend) {
                TimelinePaging.olderRange(requireNotNull(params.key).coerceIn(0, count), params.loadSize)
            } else null
            val offset = when (params) {
                is LoadParams.Refresh -> TimelinePaging.refreshStart(count, params.key, params.loadSize)
                is LoadParams.Prepend -> checkNotNull(preceding).first
                is LoadParams.Append -> requireNotNull(params.key).coerceIn(0, count)
            }
            attemptedOffset = offset
            val loadSize = preceding?.count() ?: params.loadSize
            if (me.rerere.rikkahub.BuildConfig.DEBUG) {
                android.util.Log.d("ChatHistory", "Archive page ${params.javaClass.simpleName} offset=$offset size=$loadSize count=$count followingLatest=${preferLatest()}")
            }
            val pageArgs = arrayOf<Any>(*args, loadSize, offset)
            val rows = dao.importedReaderRows(
                androidx.sqlite.db.SimpleSQLiteQuery(
                    IMPORTED_HISTORY_SQL + " LIMIT ? OFFSET ?",
                    pageArgs,
                )
            )
            val nodes = rows.map { row ->
                row.toMessageNode(false, sourceConversationId = Uuid.parse(row.conversationId))
            }
            val retryingFailedPage = failedOffset == offset
            if (retryingFailedPage && !repairInvalidationObserved) {
                suppressNextInvalidation = true
            }
            failedOffset = null
            repairInvalidationObserved = false
            val nextOffset = offset + nodes.size
            LoadResult.Page(
                data = nodes,
                prevKey = offset.takeIf { it > 0 },
                nextKey = if (nodes.isEmpty() || nextOffset >= count) null else nextOffset,
                itemsBefore = offset,
                itemsAfter = (count - nextOffset).coerceAtLeast(0),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            failedOffset = attemptedOffset
            repairInvalidationObserved = false
            LoadResult.Error(e)
        }
    }
}

class ConversationRepository(
    private val conversationDAO: ConversationDAO,
    private val messageNodeDAO: MessageNodeDAO,
    private val favoriteDAO: FavoriteDAO,
    private val database: AppDatabase,
    private val filesManager: FilesManager,
    private val messageFtsManager: MessageFtsManager,
) {
    companion object {
        private const val PAGE_SIZE = 20
        private const val INITIAL_LOAD_SIZE = 40
    }

    suspend fun hasFileReference(fileUrl: String): Boolean =
        messageNodeDAO.hasFileReference(JsonInstant.encodeToString(fileUrl))

    suspend fun getRecentConversations(assistantId: Uuid, limit: Int = 10): List<Conversation> {
        return conversationDAO.getRecentConversationsOfAssistant(
            assistantId = assistantId.toString(),
            limit = limit
        ).map { entity ->
            val nodes = loadMessageNodes(entity.id)
            conversationEntityToConversation(entity, nodes)
        }
    }

    fun getConversationsOfAssistant(assistantId: Uuid): Flow<List<Conversation>> {
        return conversationDAO
            .getConversationsOfAssistant(assistantId.toString())
            .map { flow ->
                flow.map { entity ->
                    // 列表视图不需要完整的 nodes，使用空列表
                    conversationEntityToConversation(entity, emptyList())
                }
            }
    }

    internal fun hiddenArchive(owner: Uuid, window: String?) =
        messageNodeDAO.hiddenCandidates(owner.toString(), window).map { rows ->
            rows.mapNotNull { row ->
                val node = row.toMessageNode(false, sourceConversationId = Uuid.parse(row.conversationId))
                val message = node.currentMessage
                node.takeIf { !message.isPermanentlyDeleted &&
                    (message.isHiddenFromTimeline || message.hiddenSegments.isNotEmpty()) }
            }
        }.flowOn(kotlinx.coroutines.Dispatchers.Default)

    fun observeBranchMetadata(assistantId: Uuid) =
        conversationDAO.observeBranchConfigs(assistantId.toString()).map { rows ->
            rows.map { row ->
                val config = row.config.takeIf(
                    String::isNotEmpty
                )?.let { JsonInstant.decodeFromString<ConversationConfig>(it) }
                BranchMetadata(Uuid.parse(row.id), row.title, config?.forkOrigin, config?.branchJoin)
            }
        }

    fun observeBranchSwitches(assistantId: Uuid, current: Uuid) =
        observeBranchMetadata(assistantId).map { branchSwitches(current, it) }

    suspend fun joinBranches(assistantId: Uuid, mainId: Uuid, sideId: Uuid, actor: String, note: String = "", label: String = ""): BranchJoin =
        database.withTransaction {
            val rows = observeBranchMetadata(assistantId).first()
            val side = rows.firstOrNull { it.id == sideId } ?: error("找不到旁支")
            side.join?.let {
                check(it.mainId == mainId) { "这条旁支已经合流到其他对话" }
                return@withTransaction it
            }
            check(joinCandidates(mainId, rows).any { it.id == sideId }) { "请选择同一对话的两条活动分支" }
            val main = requireNotNull(getConversationById(mainId))
            val archive = requireNotNull(getConversationById(sideId))
            val shared = main.currentMessages.mapTo(HashSet()) { it.id }
            val additional = archive.currentMessages.filter {
                it.id !in shared && !it.isPermanentlyDeleted &&
                    !it.isHiddenFromTimeline
            }
            // Never copy private text, arguments, tool results or attachment URLs into a join record.
            val calls = additional.flatMap { it.getTools() }.filter { it.isExecuted }
                .map { it.toolName }.filterNot { me.rerere.ai.core.isPrivateVaultTool(it) }
            val summary = buildString {
                if (note.isNotBlank()) appendLine(note.trim().take(300))
                append("旁支独有消息 ${additional.size} 条")
                if (calls.isNotEmpty()) append("。已返回结果的工具：").append(calls.distinct().take(6).joinToString("、"))
                append("。")
            }
            val topicNode = archive.messageNodes.firstOrNull { node ->
                val message = node.currentMessage
                message.id !in shared && message.joinTopic().isNotEmpty()
            }
            val join = BranchJoin(
                mainId,
                sideId,
                main.messageNodes.lastOrNull()?.id,
                actor,
                System.currentTimeMillis(),
                summary,
                topicNode?.id,
                topicNode?.currentMessage?.id,
                label.trim().take(64),
            )
            val config = (archive.config ?: ConversationConfig()).copy(branchJoin = join)
            conversationDAO.setBranchConfig(sideId.toString(), JsonInstant.encodeToString(config))
            join
        }

    fun joinSummary(join: BranchJoin): Flow<String> {
        val nodeId = join.topicNodeId ?: return flowOf(join.summary)
        return messageNodeDAO.observeBranchTopic(join.archiveId.toString(), nodeId.toString()).map { entity ->
            val message = entity?.toMessageNode(false)?.messages?.find { it.id == join.topicMessageId }
            val topic = message?.joinTopic().orEmpty()
            if (topic.isEmpty()) join.summary else "旁支话题：$topic\n${join.summary}"
        }
    }

    private fun UIMessage.joinTopic(): String {
        if (role != MessageRole.USER || isSynthetic || isHiddenFromTimeline || isPermanentlyDeleted) return ""
        return forOrdinaryChat().parts.filterIsInstance<UIMessagePart.Text>()
            .firstOrNull { it.text.isNotBlank() }?.text?.trim()?.take(72)?.replace(Regex("""\s+"""), " ").orEmpty()
    }

    // A session opened before a join may flush an older config after the join transaction.
    private suspend fun preserveBranchJoin(conversation: Conversation): Conversation {
        val raw = conversationDAO.joinedConfig(conversation.id.toString()) ?: return conversation
        val join = JsonInstant.decodeFromString<ConversationConfig>(raw).branchJoin ?: return conversation
        return conversation.copy(config = (conversation.config ?: ConversationConfig()).copy(branchJoin = join))
    }

    suspend fun hasBranchTarget(assistantId: Uuid, target: BranchEndpoint) =
        conversationDAO.hasBranchTarget(
            assistantId.toString(),
            target.conversationId.toString(),
            target.nodeId.toString()
        )

    suspend fun getTitlesOfAssistant(assistantId: Uuid): Set<String> =
        conversationDAO.getTitlesOfAssistant(assistantId.toString()).toSet()

    fun getConversationsOfAssistantPaging(assistantId: Uuid): Flow<PagingData<Conversation>> = Pager(
        config = PagingConfig(
            pageSize = PAGE_SIZE,
            initialLoadSize = INITIAL_LOAD_SIZE,
            enablePlaceholders = false
        ),
        pagingSourceFactory = { conversationDAO.getConversationsOfAssistantPaging(assistantId.toString()) }
    ).flow.map { pagingData ->
        pagingData.map { entity ->
            conversationSummaryToConversation(entity)
        }
    }

    fun getUnfiledConversationsOfAssistantPaging(
        assistantId: Uuid,
        sortOrder: ConversationSortOrder = ConversationSortOrder.UPDATE_TIME,
    ): Flow<PagingData<Conversation>> = Pager(
        config = PagingConfig(
            pageSize = PAGE_SIZE,
            initialLoadSize = INITIAL_LOAD_SIZE,
            enablePlaceholders = false
        ),
        pagingSourceFactory = {
            conversationDAO.getUnfiledConversationsOfAssistantPaging(
                assistantId = assistantId.toString(),
                sortByCreateTime = sortOrder == ConversationSortOrder.CREATE_TIME,
            )
        }
    ).flow.map { pagingData ->
        pagingData.map { entity ->
            conversationSummaryToConversation(entity)
        }
    }

    fun getConversationsOfFolderPaging(
        folderId: Uuid,
        sortOrder: ConversationSortOrder = ConversationSortOrder.UPDATE_TIME,
    ): Flow<PagingData<Conversation>> = Pager(
        config = PagingConfig(
            pageSize = PAGE_SIZE,
            initialLoadSize = INITIAL_LOAD_SIZE,
            enablePlaceholders = false
        ),
        pagingSourceFactory = {
            conversationDAO.getConversationsOfFolderPaging(
                folderId = folderId.toString(),
                sortByCreateTime = sortOrder == ConversationSortOrder.CREATE_TIME,
            )
        }
    ).flow.map { pagingData ->
        pagingData.map { entity ->
            conversationSummaryToConversation(entity)
        }
    }

    internal fun atomizationSizes(ids: List<String>) =
        conversationDAO.observeWindowSizes(ids).map { rows -> rows.associate { it.windowId to it.total } }

    internal suspend fun atomizationWindows(assistantId: Uuid, offset: Int) =
        loadConversationPage(conversationDAO.atomizationWindows(assistantId.toString()), offset, 10)

    suspend fun getConversationsOfAssistantPage(
        assistantId: Uuid,
        offset: Int,
        limit: Int,
    ): ConversationPageResult {
        val pagingSource = conversationDAO.getConversationsOfAssistantPaging(assistantId.toString())
        return try {
            when (
                val result = pagingSource.load(
                    PagingSource.LoadParams.Refresh(
                        key = if (offset == 0) null else offset,
                        loadSize = limit,
                        placeholdersEnabled = false
                    )
                )
            ) {
                is PagingSource.LoadResult.Page -> ConversationPageResult(
                    items = result.data.map { entity ->
                        conversationSummaryToConversation(entity)
                    },
                    nextOffset = result.nextKey
                )

                is PagingSource.LoadResult.Error -> throw result.throwable
                is PagingSource.LoadResult.Invalid -> ConversationPageResult(emptyList(), null)
            }
        } finally {
            pagingSource.invalidate()
        }
    }

    suspend fun searchConversationsOfAssistantPage(
        assistantId: Uuid,
        titleKeyword: String,
        offset: Int,
        limit: Int,
    ): ConversationPageResult {
        val pagingSource = conversationDAO.searchConversationsOfAssistantPaging(
            assistantId = assistantId.toString(),
            searchText = titleKeyword
        )
        return try {
            when (
                val result = pagingSource.load(
                    PagingSource.LoadParams.Refresh(
                        key = if (offset == 0) null else offset,
                        loadSize = limit,
                        placeholdersEnabled = false
                    )
                )
            ) {
                is PagingSource.LoadResult.Page -> ConversationPageResult(
                    items = result.data.map { entity ->
                        conversationSummaryToConversation(entity)
                    },
                    nextOffset = result.nextKey
                )

                is PagingSource.LoadResult.Error -> throw result.throwable
                is PagingSource.LoadResult.Invalid -> ConversationPageResult(emptyList(), null)
            }
        } finally {
            pagingSource.invalidate()
        }
    }

    suspend fun getUnfiledConversationsOfAssistantPage(
        assistantId: Uuid,
        offset: Int,
        limit: Int,
    ): ConversationPageResult = loadConversationPage(
        conversationDAO.getUnfiledConversationsOfAssistantPaging(assistantId.toString(), sortByCreateTime = false),
        offset,
        limit,
    )

    suspend fun getConversationsOfFolderPage(
        folderId: Uuid,
        offset: Int,
        limit: Int,
    ): ConversationPageResult = loadConversationPage(
        conversationDAO.getConversationsOfFolderPaging(folderId.toString(), sortByCreateTime = false),
        offset,
        limit,
    )

    private suspend fun loadConversationPage(
        pagingSource: PagingSource<Int, LightConversationEntity>,
        offset: Int,
        limit: Int,
    ): ConversationPageResult {
        return try {
            when (
                val result = pagingSource.load(
                    PagingSource.LoadParams.Refresh(
                        key = if (offset == 0) null else offset,
                        loadSize = limit,
                        placeholdersEnabled = false
                    )
                )
            ) {
                is PagingSource.LoadResult.Page -> ConversationPageResult(
                    items = result.data.map { entity ->
                        conversationSummaryToConversation(entity)
                    },
                    nextOffset = result.nextKey
                )

                is PagingSource.LoadResult.Error -> throw result.throwable
                is PagingSource.LoadResult.Invalid -> ConversationPageResult(emptyList(), null)
            }
        } finally {
            pagingSource.invalidate()
        }
    }

    fun searchConversations(titleKeyword: String): Flow<List<Conversation>> {
        return conversationDAO
            .searchConversations(titleKeyword)
            .map { flow ->
                flow.map { entity ->
                    conversationEntityToConversation(entity, emptyList())
                }
            }
    }

    fun searchConversationsPaging(titleKeyword: String): Flow<PagingData<Conversation>> = Pager(
        config = PagingConfig(
            pageSize = PAGE_SIZE,
            initialLoadSize = INITIAL_LOAD_SIZE,
            enablePlaceholders = false
        ),
        pagingSourceFactory = { conversationDAO.searchConversationsPaging(titleKeyword) }
    ).flow.map { pagingData ->
        pagingData.map { entity ->
            conversationSummaryToConversation(entity)
        }
    }

    fun searchConversationsOfAssistant(assistantId: Uuid, titleKeyword: String): Flow<List<Conversation>> {
        return conversationDAO
            .searchConversationsOfAssistant(assistantId.toString(), titleKeyword)
            .map { flow ->
                flow.map { entity ->
                    conversationEntityToConversation(entity, emptyList())
                }
            }
    }

    fun searchConversationsOfAssistantPaging(assistantId: Uuid, titleKeyword: String): Flow<PagingData<Conversation>> =
        Pager(
            config = PagingConfig(
                pageSize = PAGE_SIZE,
                initialLoadSize = INITIAL_LOAD_SIZE,
                enablePlaceholders = false
            ),
            pagingSourceFactory = {
                conversationDAO.searchConversationsOfAssistantPaging(
                    assistantId.toString(),
                    titleKeyword
                )
            }
        ).flow.map { pagingData ->
            pagingData.map { entity ->
                conversationSummaryToConversation(entity)
            }
        }

    internal suspend fun atomHeader(id: Uuid): Conversation? =
        conversationDAO.getConversationById(id.toString())?.let { conversationEntityToConversation(it, emptyList()) }

    /** Resolve selected message identities and load only requested turns in the same read snapshot.
     * The block is synchronous so neither a cursor nor the transaction crosses a model call. */
    internal suspend fun <T> withAtomMessages(
        id: Uuid, block: (Conversation, List<String>, (Int) -> UIMessage) -> T,
    ): T? = database.withTransaction {
        val header = atomHeader(id) ?: return@withTransaction null
        val sql = database.openHelper.readableDatabase
        val window = id.toString()
        fun selected(node: String, useJson: Boolean): UIMessage? {
            val expression = if (useJson) "json_extract(messages, $ATOM_SELECTED_PATH)" else "messages"
            val args = arrayOf(window, node)
            fun read(chunk: Boolean): String {
                // A single selected turn can exceed CursorWindow. Fetch its UTF-8 bytes in slices
                // before decoding, without skipping the rest of the page or splitting a code point.
                val payload = if (chunk) "substr(CAST($expression AS BLOB), ?, 262144)" else expression
                val query = "SELECT select_index, $payload FROM message_node WHERE conversation_id = ? AND id = ?"
                if (!chunk) return sql.query(query, args).use { c ->
                    check(c.moveToFirst())
                    c.getString(1)
                }
                val bytes = java.io.ByteArrayOutputStream()
                do {
                    val part = sql.query(query, arrayOf<Any>(bytes.size() + 1, window, node)).use { c ->
                        check(c.moveToFirst())
                        c.getBlob(1)
                    }
                    bytes.write(part)
                } while (part.size == 262144)
                return bytes.toString("UTF-8")
            }
            val raw = try { read(false) } catch (_: SQLiteBlobTooBigException) { read(true) }
            val message = if (useJson) JsonInstant.decodeFromString<UIMessage>(raw) else {
                val versions = decodeMessageNodePayload(raw).messages
                if (versions.isEmpty()) return null
                sql.query("SELECT select_index FROM message_node WHERE conversation_id = ? AND id = ?", args).use { c ->
                    check(c.moveToFirst())
                    versions[c.getInt(0)]
                }
            }
            return message.sealPrivateVaultParts()
        }

        val useJson = try {
            sql.query("SELECT json_type('[]')").use { it.moveToFirst() }
        } catch (_: android.database.sqlite.SQLiteException) { false }
        val projection = if (useJson) "json_extract(messages, $ATOM_SELECTED_PATH || '.id')" else "NULL"
        val nodes = arrayListOf<String>()
        val keys = arrayListOf<String>()
        sql.query("SELECT id, $projection FROM message_node WHERE conversation_id = ? ORDER BY node_index",
            arrayOf(window)).use { cursor ->
            while (cursor.moveToNext()) {
                val node = cursor.getString(0)
                val key = if (cursor.isNull(1)) selected(node, false)?.id?.toString() ?: continue
                    else cursor.getString(1)
                nodes += node
                keys += key
            }
        }
        block(header, keys) { index ->
            requireNotNull(selected(nodes[index], useJson)).also { check(it.id.toString() == keys[index]) }
        }
    }

    suspend fun getConversationById(uuid: Uuid): Conversation? {
        val entity = conversationDAO.getConversationById(uuid.toString())
        return if (entity != null) {
            val nodes = loadMessageNodes(entity.id)
            conversationEntityToConversation(entity, nodes)
        } else {
            null
        }
    }

    suspend fun existsConversationById(uuid: Uuid): Boolean {
        return conversationDAO.existsById(uuid.toString())
    }

    suspend fun belongsToAssistant(id: Uuid, assistantId: Uuid): Boolean =
        conversationDAO.belongsToAssistant(id.toString(), assistantId.toString())

    /** A display page cannot be passed to the whole-conversation write methods. */
    suspend fun readTimelinePage(id: Uuid, before: Uuid? = null): ChatTimelinePage = database.withTransaction {
        val conversationId = id.toString()
        val rows = if (before == null) {
            messageNodeDAO.getLatestTimelineNodes(conversationId)
        } else {
            messageNodeDAO.getOlderTimelineNodes(conversationId, before.toString())
        }
        if (rows.isEmpty()) return@withTransaction ChatTimelinePage(emptyList(), null)
        val keys = rows.map { NodeFavoriteAdapter.buildRefKey(conversationId, it.id) }
        val favorites = favoriteDAO.getExistingRefKeys(keys).toSet()
        val nodes = rows.indices.reversed().map { index -> rows[index].toMessageNode(keys[index] in favorites) }
        ChatTimelinePage(nodes.filter { it.messages.isNotEmpty() }, Uuid.parse(rows.last().id))
    }

    suspend fun readTimelineStart(id: Uuid): ChatTimelineWindow? = database.withTransaction {
        val metadata = conversationDAO.getConversationById(id.toString()) ?: return@withTransaction null
        val page = readTimelinePage(id)
        ChatTimelineWindow(conversationEntityToConversation(metadata, page.nodes), page.oldestNodeId)
    }

    suspend fun sourceClocks(refs: List<String>, owners: Set<Uuid>): Map<String, me.rerere.rikkahub.data.archive.ChatMessageTime> {
        val allowed = owners.map { it.toString() }.toSet()
        if (allowed.isEmpty()) return emptyMap()
        return buildMap {
            refs.distinct().filter { '#' in it }.groupBy { it.substringBefore('#') }.forEach { (window, group) ->
                val ids = group.map { it.substringAfter('#') }.toSet()
                val query = me.rerere.rikkahub.data.db.dao.linkedClockQuery(window, allowed, ids)
                messageNodeDAO.linkedClocks(
                    query
                ).forEach { put(AtomicMemoryRepository.chatSourceRef(window, it.messageId), it.clock) }
            }
        }
    }

    suspend fun readerTitle(window: String) = conversationDAO.getConversationById(window)?.title

    suspend fun exactNode(window: String, nodeId: String) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
        messageNodeDAO.exactNode(window, nodeId)?.toMessageNode(false)
    }

    suspend fun sourceNode(window: String, ref: String) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
        val target = Uuid.parse(ref)
        messageNodeDAO.sourceCandidates(window, target.toString()).asSequence()
            .map { it.toMessageNode(false) }
            .firstOrNull { it.id == target || it.messages.any { m -> m.id == target } }
    }

    suspend fun readerOffset(window: String, node: String) = messageNodeDAO.readerOffset(window, node)

    fun readerPages(window: String, offset: Int, includeSearchTarget: Boolean = false) = Pager(
        PagingConfig(pageSize = 32, initialLoadSize = 32, enablePlaceholders = false),
        initialKey = offset,
    ) {
        if (includeSearchTarget) {
            messageNodeDAO.readerPages(window)
        } else {
            messageNodeDAO.importedReaderPages(
                androidx.sqlite.db.SimpleSQLiteQuery(VISIBLE_WINDOW_SQL, arrayOf(window))
            )
        }
    }.flow.map { page ->
        page.map { row -> row.toMessageNode(false) }
    }

    suspend fun importedHistoryPageStart(
        assistantId: Uuid,
        current: Uuid,
        hidden: Set<String> = emptySet(),
        targetMessageId: Uuid,
        targetConversationId: Uuid = current,
    ): Int? {
        val baseArgs = arrayOf<Any>(
            current.toString(),
            assistantId.toString(),
            current.toString(),
            JsonInstant.encodeToString(hidden),
        )
        val offset = messageNodeDAO.importedReaderCount(
            androidx.sqlite.db.SimpleSQLiteQuery(
                IMPORTED_HISTORY_OFFSET_SQL,
                arrayOf<Any>(*baseArgs, targetConversationId.toString(), targetMessageId.toString()),
            )
        )
        if (offset < 0) return null
        val count = messageNodeDAO.importedReaderCount(
            androidx.sqlite.db.SimpleSQLiteQuery(IMPORTED_HISTORY_COUNT_SQL, baseArgs)
        )
        val pageSize = 64
        val oldestRemainder = count % pageSize
        return if (offset < oldestRemainder) {
            0
        } else {
            oldestRemainder + ((offset - oldestRemainder) / pageSize) * pageSize
        }
    }

    fun importedHistory(
        assistantId: Uuid,
        current: Uuid,
        hidden: Set<String> = emptySet(),
        initialKey: Int? = null,
        preferLatest: () -> Boolean = { false },
    ): Flow<PagingData<MessageNode>> {
        val args = arrayOf<Any>(
            current.toString(),
            assistantId.toString(),
            current.toString(),
            JsonInstant.encodeToString(hidden),
        )
        val pageSize = 64
        return Pager(
            config = PagingConfig(
                pageSize = pageSize,
                initialLoadSize = pageSize,
                prefetchDistance = 1,
                enablePlaceholders = false,
            ),
            initialKey = initialKey,
        ) {
            ImportedHistoryPagingSource(
                dao = messageNodeDAO,
                database = database,
                args = args,
                preferLatest = preferLatest,
            )
        }.flow
    }

    suspend fun countConversations(): Int {
        return conversationDAO.countAll()
    }

    suspend fun countConversationsByAssistant(): Map<Uuid, Int> {
        return conversationDAO.countByAssistant().mapNotNull { row ->
            runCatching { Uuid.parse(row.assistantId) }.getOrNull()?.let { it to row.count }
        }.toMap()
    }

    suspend fun insertConversation(conversation: Conversation) {
        database.withTransaction {
            conversationDAO.insert(
                conversationToConversationEntity(conversation)
            )
            saveMessageNodes(conversation.id.toString(), conversation.messageNodes)
            messageFtsManager.indexConversation(conversation)
        }
    }

    /**
     * Merge a complete importer batch in one Room transaction. Cancellation or a malformed later
     * conversation rolls back every conversation/message/index change from this run.
     */
    suspend fun mergeArchiveImport(conversations: List<Conversation>): ArchiveImportMergeResult =
        database.withTransaction {
            var newConversations = 0
            var newMessages = 0
            var existingMessages = 0
            for (incoming in conversations) {
                val existing = getConversationById(incoming.id)
                if (existing == null) {
                    insertConversation(incoming)
                    newConversations++
                    newMessages += incoming.messageNodes.sumOf { it.messages.size }
                    continue
                }
                require(existing.assistantId == incoming.assistantId) { "Archive window belongs to another assistant" }
                val merged = mergeArchiveConversation(existing, incoming)
                newMessages += merged.newMessages
                existingMessages += merged.existingMessages
                if (merged.conversation != existing) updateConversation(merged.conversation)
            }
            ArchiveImportMergeResult(newConversations, newMessages, existingMessages)
        }

    internal suspend fun archiveImportReceipt(assistantId: Uuid, operationId: String) =
        database.daddyHomeDao().archiveImportReceipt(operationId, DADDY_ACTOR_ID, assistantId.toString())

    internal suspend fun archiveBatchBaseline(assistantId: Uuid, batchId: String): ArchiveBatchBaseline? =
        database.daddyHomeDao().archiveBatchBaseline("baseline/$batchId", DADDY_ACTOR_ID, assistantId.toString())
            ?.let { JsonInstant.decodeFromString<ArchiveBatchBaseline>(it) }

    internal suspend fun inspectArchiveRollback(assistantId: Uuid, batchId: String): String = database.withTransaction {
        val receipt = archiveImportReceipt(assistantId, batchId)?.takeIf { it.action == "archive_bulk_insert" }
            ?: return@withTransaction "NOT_FOUND"
        val baseline = archiveBatchBaseline(assistantId, batchId) ?: return@withTransaction "LEGACY_NO_BASELINE"
        val window = getConversationById(Uuid.parse(requireNotNull(receipt.targetRef)))
            ?.takeIf { it.assistantId == assistantId } ?: return@withTransaction "WINDOW_MISSING"
        val owned = window.archiveBatchNodes(batchId)
        val lastChange = database.daddyHomeDao().latestArchiveRollback(assistantId.toString(), batchId, DADDY_ACTOR_ID)
        when {
            owned.isEmpty() && lastChange?.action == "archive_rollback" -> "ROLLED_BACK"
            baseline != ArchiveBatchBaseline.capture(owned) -> "CHANGED"
            baseline.count == 0 -> "NO_ADDITIONS"
            else -> "UNCHANGED"
        }
    }

    internal suspend fun sourceVisibilityWindows(owner: Uuid, source: String, hidden: Boolean): Set<Uuid> {
        require(source.isNotBlank())
        val scope = ArchiveVisibilityScope.AssistantSource(source)
        return buildSet {
            for (rawId in conversationDAO.idsForOwner(owner.toString())) {
                val current = getConversationById(Uuid.parse(rawId)) ?: continue
                if (current.assistantId == owner && current.setArchiveBatchHidden(source, hidden, scope) !== current) {
                    add(current.id)
                }
            }
        }
    }

    internal suspend fun changeSourceVisibility(
        owner: Uuid,
        source: String,
        hidden: Boolean,
        locked: Set<Uuid>,
        snapshots: ArchiveSnapshotStore,
    ): String = database.withTransaction {
        val targets = sourceVisibilityWindows(owner, source, hidden)
        check(locked.containsAll(targets)) { "Archive window set changed. Retry the operation." }
        val operation = java.util.UUID.randomUUID()
        val snapshotIds = mutableListOf<String>()
        for (id in targets) {
            val current = requireNotNull(getConversationById(id))
            val updated = current.setArchiveBatchHidden(source, hidden, ArchiveVisibilityScope.AssistantSource(source))
            val changed = current.messageNodes.filterIndexed { index, node -> node != updated.messageNodes[index] }
            val snapshotId = java.util.UUID.randomUUID()
            val changedIds = changed.mapTo(hashSetOf()) { it.id }
            val layout = current.messageNodes.map { it.id }
            val snapshot = ArchiveRollbackSnapshot(
                owner,
                id,
                operation.toString(),
                layout,
                changed.map { it.copy(isFavorite = false) },
                layout,
                ArchiveBatchBaseline.capture(updated.messageNodes.filter { it.id in changedIds })
            )
            snapshots.write(snapshotId, snapshot)
            check(snapshots.read(snapshotId) == snapshot)
            snapshotIds.add(snapshotId.toString())
            updateConversation(updated)
        }
        database.daddyHomeDao().upsertAuditEvent(me.rerere.rikkahub.data.db.entity.ActorAuditEventEntity(
            id = operation.toString(), actorId = DADDY_ACTOR_ID,
            action = if (hidden) "archive_source_hide" else "archive_source_restore",
            capability = DaddyCapability.ARCHIVE_TOMBSTONE.name, executionSource = "CHAT_TOOL",
            sourceRef = owner.toString(), targetRef = source, result = "SUCCEEDED",
            detail = "windows=${targets.size} snapshots=${snapshotIds.joinToString(
                ","
            )}", occurredAt = System.currentTimeMillis(),
        ))
        operation.toString()
    }

    internal suspend fun rebuildArchiveSearch(owner: Uuid, batch: String): String = database.withTransaction {
        val receipt = requireNotNull(archiveImportReceipt(owner, batch))
        require(receipt.action == "archive_bulk_insert")
        val window = requireNotNull(getConversationById(Uuid.parse(requireNotNull(receipt.targetRef))))
        require(window.assistantId == owner)
        messageFtsManager.rebuildConversation(window)
        val operation = java.util.UUID.randomUUID().toString()
        database.daddyHomeDao().upsertAuditEvent(me.rerere.rikkahub.data.db.entity.ActorAuditEventEntity(
            id = operation, actorId = DADDY_ACTOR_ID, action = "archive_rebuild_search",
            capability = DaddyCapability.ARCHIVE_EDIT_VERSIONED.name, executionSource = "CHAT_TOOL",
            sourceRef = owner.toString(), targetRef = window.id.toString(), result = "SUCCEEDED",
            detail = "reference=$batch", occurredAt = System.currentTimeMillis(),
        ))
        operation
    }

    internal suspend fun purgeArchive(
        owner: Uuid,
        windowId: Uuid,
        reference: String,
        scope: String,
        messageId: Uuid?,
        snapshots: ArchiveSnapshotStore,
    ): String = database.withTransaction {
        val receipt = requireNotNull(archiveImportReceipt(owner, reference))
        val undo = scope == "undo"
        require(
            receipt.targetRef == windowId.toString() &&
                receipt.action == (if (undo) "archive_purge" else "archive_bulk_insert")
        )
        require((scope == "message") == (messageId != null))
        val current = requireNotNull(getConversationById(windowId))
        require(current.assistantId == owner)
        val operation = java.util.UUID.randomUUID()
        val updated = if (undo) {
            database.daddyHomeDao().purgeUndo(
                owner.toString(),
                DADDY_ACTOR_ID,
                "scope=undo reference=$reference messageId=null",
                "archive_undo_purge"
            )
                ?.let { return@withTransaction it }
            val snapshot = snapshots.read(java.util.UUID.fromString(reference))
            require(snapshot.priorSuggestions != null)
            snapshot.restore(current)
        } else {
            require(scope in setOf("window", "batch", "message"))
            val messages = current.messageNodes.flatMap { it.messages }.filter { message ->
                val origin = message.archiveOrigin ?: return@filter false
                when (scope) {
                    "batch" -> (origin.metadata?.get("batch") as? JsonPrimitive)?.content == reference
                    "message" -> message.id == messageId
                    else -> true
                }
            }
            snapshotAndPurge(current, reference, messages, operation, snapshots)
        }
        updateConversation(updated)
        database.daddyHomeDao().upsertAuditEvent(me.rerere.rikkahub.data.db.entity.ActorAuditEventEntity(
            id = operation.toString(), actorId = DADDY_ACTOR_ID, action = if (undo) "archive_undo_purge" else "archive_purge",
            capability = DaddyCapability.ARCHIVE_PURGE.name, executionSource = "CHAT_TOOL",
            sourceRef = owner.toString(), targetRef = windowId.toString(), result = "SUCCEEDED",
            detail = "scope=$scope reference=$reference messageId=$messageId", occurredAt = System.currentTimeMillis(),
        ))
        operation.toString()
    }

    private suspend fun snapshotAndPurge(
        current: Conversation,
        reference: String,
        messages: List<UIMessage>,
        snapshotId: java.util.UUID,
        snapshots: ArchiveSnapshotStore,
    ): Conversation {
        require(messages.isNotEmpty()) { "No matching archive messages" }
        val patched = requireNotNull(current.deleteMessages(messages.map { it.id }))
        val changed = current.messageNodes.filterIndexed { i, node -> patched.messageNodes[i] != node }
        require(changed.none { it.isFavorite }) { "Archive messages have saved favorites" }
        requireRollbackReferencesClear(current, changed)
        val touched = changed.mapTo(hashSetOf()) { it.id }
        val layout = current.messageNodes.map { it.id }
        val snapshot = ArchiveRollbackSnapshot(
            current.assistantId,
            current.id,
            reference,
            layout,
            changed,
            layout,
            ArchiveBatchBaseline.capture(patched.messageNodes.filter { it.id in touched }),
            priorSuggestions = current.chatSuggestions
        )
        snapshots.write(snapshotId, snapshot)
        check(snapshots.read(snapshotId) == snapshot)
        return patched
    }

    private suspend fun sourcePurgeManifest(owner: Uuid, reference: String): Map<String, String> {
        val receipt = requireNotNull(archiveImportReceipt(owner, reference))
        require(receipt.action == "archive_source_purge" && receipt.result == "SUCCEEDED")
        return JsonInstant.decodeFromString(requireNotNull(receipt.detail))
    }

    internal suspend fun sourcePurgeWindows(owner: Uuid, source: String?, undo: String?): Set<Uuid> {
        require((source != null) != (undo != null)) { "Specify one source or one purge operation" }
        if (undo != null) return sourcePurgeManifest(owner, undo).keys.map { Uuid.parse(it) }.toSet()
        require(!source.isNullOrBlank())
        return buildSet {
            for (rawId in conversationDAO.idsForOwner(owner.toString())) {
                val window = getConversationById(Uuid.parse(rawId)) ?: continue
                if (window.assistantId == owner && window.messageNodes.any { node ->
                        node.messages.any { it.archiveOrigin?.source == source }
                    }) {
                    add(window.id)
                }
            }
        }
    }

    internal suspend fun purgeArchiveSource(
        owner: Uuid,
        source: String?,
        undo: String?,
        locked: Set<Uuid>,
        snapshots: ArchiveSnapshotStore,
    ): String = database.withTransaction {
        val windows = sourcePurgeWindows(owner, source, undo)
        check(windows == locked) { "Archive window set changed. Retry the operation." }
        require(windows.isNotEmpty()) { "No matching archive messages" }
        val operation = java.util.UUID.randomUUID().toString()
        val snapshotIds = mutableMapOf<String, String>()
        val archiveSource = if (undo != null) {
            database.daddyHomeDao().purgeUndo(owner.toString(), DADDY_ACTOR_ID, undo, "archive_source_undo_purge")
                ?.let { return@withTransaction it }
            snapshotIds.putAll(sourcePurgeManifest(owner, undo))
            requireNotNull(archiveImportReceipt(owner, undo)?.targetRef)
        } else {
            requireNotNull(source)
        }
        try {
            for (id in windows) {
                val current = requireNotNull(getConversationById(id))
                require(current.assistantId == owner)
                val updated = if (undo != null) {
                    val snapshot = snapshots.read(java.util.UUID.fromString(snapshotIds.getValue(id.toString())))
                    check(snapshot.batchId == undo && snapshot.priorSuggestions != null)
                    snapshot.restore(current)
                } else {
                    val matches = current.messageNodes.flatMap { it.messages }.filter {
                        it.archiveOrigin?.source ==
                            archiveSource
                    }
                    val snapshotId = java.util.UUID.randomUUID()
                    snapshotIds[id.toString()] = snapshotId.toString()
                    snapshotAndPurge(current, operation, matches, snapshotId, snapshots)
                }
                updateConversation(updated)
            }
            database.daddyHomeDao().upsertAuditEvent(me.rerere.rikkahub.data.db.entity.ActorAuditEventEntity(
                id = operation, actorId = DADDY_ACTOR_ID, action = if (undo ==
                    null) {
                    "archive_source_purge"
                } else {
                    "archive_source_undo_purge"
                },
                capability = DaddyCapability.ARCHIVE_PURGE.name, executionSource = "CHAT_TOOL",
                sourceRef = owner.toString(), targetRef = archiveSource, result = "SUCCEEDED",
                detail = undo ?: JsonInstant.encodeToString(
                    snapshotIds.toMap()
                ), occurredAt = System.currentTimeMillis(),
            ))
            operation
        } catch (failure: Throwable) {
            if (undo == null) snapshotIds.values.forEach { snapshots.discard(java.util.UUID.fromString(it)) }
            throw failure
        }
    }

    private fun archiveSnapshotFileUrls(snapshot: ArchiveRollbackSnapshot): Set<String> =
        snapshot.removed.asSequence()
            .flatMap { it.messages.asSequence() }
            .flatMap { it.parts.asSequence() }
            .mapNotNull { part ->
                when (part) {
                    is UIMessagePart.Image -> part.url
                    is UIMessagePart.Document -> part.url
                    is UIMessagePart.Video -> part.url
                    is UIMessagePart.Audio -> part.url
                    else -> null
                }
            }
            .filter(String::isNotBlank)
            .toSet()

    private suspend fun reclaimUnreferencedChatFiles(urls: Collection<String>): Int {
        val orphaned = mutableListOf<String>()
        for (url in urls.distinct().filter { it.startsWith("file:") }) {
            if (!hasFileReference(url)) orphaned += url
        }
        return filesManager.deleteChatFiles(orphaned.map(android.net.Uri::parse))
    }

    internal suspend fun finalizeArchivePurge(
        owner: Uuid,
        operationId: String,
        snapshots: ArchiveSnapshotStore,
    ): Int {
        val receipt = requireNotNull(archiveImportReceipt(owner, operationId))
        require(receipt.action == "archive_purge" && receipt.result == "SUCCEEDED")
        require(database.daddyHomeDao().purgeUndo(
            owner.toString(),
            DADDY_ACTOR_ID,
            operationId,
            "archive_undo_purge",
        ) == null) { "Purge has already been restored" }

        val snapshotId = java.util.UUID.fromString(operationId)
        val snapshot = snapshots.read(snapshotId)
        require(snapshot.owner == owner && snapshot.conversationId.toString() == receipt.targetRef)
        val current = requireNotNull(getConversationById(snapshot.conversationId))
        snapshot.restore(current) // validation only: proves the purge is still the current state.
        val urls = archiveSnapshotFileUrls(snapshot)
        snapshots.discard(snapshotId)
        val reclaimed = reclaimUnreferencedChatFiles(urls)
        database.daddyHomeDao().upsertAuditEvent(
            me.rerere.rikkahub.data.db.entity.ActorAuditEventEntity(
                id = java.util.UUID.randomUUID().toString(),
                actorId = DADDY_ACTOR_ID,
                action = "archive_purge_finalize",
                capability = DaddyCapability.ARCHIVE_PURGE.name,
                executionSource = "CHAT_TOOL",
                sourceRef = owner.toString(),
                targetRef = operationId,
                result = "SUCCEEDED",
                detail = "reclaimed=$reclaimed",
                occurredAt = System.currentTimeMillis(),
            )
        )
        return reclaimed
    }

    internal suspend fun finalizeArchiveSourcePurge(
        owner: Uuid,
        operationId: String,
        snapshots: ArchiveSnapshotStore,
    ): Int {
        val receipt = requireNotNull(archiveImportReceipt(owner, operationId))
        require(receipt.action == "archive_source_purge" && receipt.result == "SUCCEEDED")
        require(database.daddyHomeDao().purgeUndo(
            owner.toString(),
            DADDY_ACTOR_ID,
            operationId,
            "archive_source_undo_purge",
        ) == null) { "Source purge has already been restored" }

        val manifest = sourcePurgeManifest(owner, operationId)
        val loaded = mutableListOf<Pair<java.util.UUID, ArchiveRollbackSnapshot>>()
        val urls = linkedSetOf<String>()
        for ((window, rawSnapshot) in manifest) {
            val snapshotId = java.util.UUID.fromString(rawSnapshot)
            val snapshot = snapshots.read(snapshotId)
            require(snapshot.owner == owner && snapshot.conversationId.toString() == window)
            val current = requireNotNull(getConversationById(snapshot.conversationId))
            snapshot.restore(current) // validation only.
            loaded += snapshotId to snapshot
            urls += archiveSnapshotFileUrls(snapshot)
        }
        loaded.forEach { (id, _) -> snapshots.discard(id) }
        val reclaimed = reclaimUnreferencedChatFiles(urls)
        database.daddyHomeDao().upsertAuditEvent(
            me.rerere.rikkahub.data.db.entity.ActorAuditEventEntity(
                id = java.util.UUID.randomUUID().toString(),
                actorId = DADDY_ACTOR_ID,
                action = "archive_source_purge_finalize",
                capability = DaddyCapability.ARCHIVE_PURGE.name,
                executionSource = "CHAT_TOOL",
                sourceRef = owner.toString(),
                targetRef = operationId,
                result = "SUCCEEDED",
                detail = "windows=${manifest.size} reclaimed=$reclaimed",
                occurredAt = System.currentTimeMillis(),
            )
        )
        return reclaimed
    }

    internal suspend fun finalizeRemovedWindows(
        owner: Uuid,
        batch: java.util.UUID,
        store: me.rerere.rikkahub.data.archive.WindowRemovalStore,
    ): Pair<Int, Int> {
        val records = removedWindows(owner, batch)
        require(records.isNotEmpty()) { "Window removal batch not found" }
        require(database.daddyHomeDao().purgeUndo(
            owner.toString(),
            DADDY_ACTOR_ID,
            batch.toString(),
            "window_restore",
        ) == null) { "Window removal batch has already been restored" }

        val snapshotIds = linkedSetOf<java.util.UUID>()
        val urls = linkedSetOf<String>()
        for (record in records) {
            val windowId = requireNotNull(record.targetRef)
            require(!existsConversationById(Uuid.parse(windowId))) { "Window has been restored: $windowId" }
            val snapshotId = store.member(owner.toString(), batch, windowId)
            urls += store.attachments(snapshotId, owner.toString(), windowId)
            snapshotIds += snapshotId
        }
        // Keep restored data available until all checks succeed. Serialize the irreversible tail.
        return kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
        val reclaimed = reclaimUnreferencedChatFiles(urls)
        database.daddyHomeDao().upsertAuditEvent(
            me.rerere.rikkahub.data.db.entity.ActorAuditEventEntity(
                id = java.util.UUID.randomUUID().toString(),
                actorId = DADDY_ACTOR_ID,
                action = "window_finalize",
                capability = DaddyCapability.ARCHIVE_PURGE.name,
                executionSource = "CHAT_TOOL",
                sourceRef = owner.toString(),
                targetRef = batch.toString(),
                result = "SUCCEEDED",
                detail = "windows=${records.size} reclaimed=$reclaimed",
                occurredAt = System.currentTimeMillis(),
            )
        )
        snapshotIds.forEach { store.discardWindow(it) }
        records.size to reclaimed
        }
    }

    internal suspend fun changeArchivePatch(
        owner: Uuid,
        windowId: Uuid,
        reference: String,
        changes: List<ArchiveMessagePatch>?,
        snapshots: ArchiveSnapshotStore,
    ): String = database.withTransaction {
        val receipt = requireNotNull(archiveImportReceipt(owner, reference))
        val undo = changes == null
        val expectedAction = if (undo) "archive_bulk_patch" else "archive_bulk_insert"
        check(receipt.action == expectedAction && receipt.targetRef == windowId.toString())
        if (undo) {
            database.daddyHomeDao().completedPatchUndo(owner.toString(), DADDY_ACTOR_ID, "reference=$reference")
                ?.let { return@withTransaction it }
        }
        val current = requireNotNull(getConversationById(windowId))
        check(current.assistantId == owner)
        val operation = java.util.UUID.randomUUID()
        val updated = if (changes != null) {
            val patched = current.patchArchiveBatch(reference, changes)
            val next = patched.messageNodes.associateBy { it.id }
            val changed = current.messageNodes.filter { it != next.getValue(it.id) }
            val touched = changed.mapTo(hashSetOf()) { it.id }
            val snapshot = ArchiveRollbackSnapshot(
                owner,
                windowId,
                reference,
                current.messageNodes.map { it.id },
                changed.map { it.copy(isFavorite = false) },
                patched.messageNodes.map { it.id },
                ArchiveBatchBaseline.capture(patched.messageNodes.filter {
                    it.id in
                        touched
                }),
            )
            snapshots.write(operation, snapshot)
            check(snapshots.read(operation) == snapshot) { "Snapshot verification failed" }
            patched
        } else {
            val snapshot = snapshots.read(java.util.UUID.fromString(reference))
            check(snapshot.patchedLayout != null)
            snapshot.restore(current)
        }
        if (updated != current) updateConversation(updated)
        database.daddyHomeDao().upsertAuditEvent(me.rerere.rikkahub.data.db.entity.ActorAuditEventEntity(
            id = operation.toString(), actorId = DADDY_ACTOR_ID,
            action = if (undo) "archive_undo_patch" else "archive_bulk_patch",
            capability = DaddyCapability.ARCHIVE_EDIT_VERSIONED.name, executionSource = "CHAT_TOOL",
            sourceRef = owner.toString(), targetRef = windowId.toString(), result = "SUCCEEDED",
            detail = "reference=$reference", occurredAt = System.currentTimeMillis(),
        ))
        operation.toString()
    }

    /** Caller excludes loaded chat sessions while Room serializes imports, source writes, FTS and receipts. */
    internal suspend fun changeArchiveRollback(
        owner: Uuid,
        batchId: String,
        restore: Boolean,
        snapshots: ArchiveSnapshotStore,
    ): String = database.withTransaction {
        val dao = database.daddyHomeDao()
        val receipt =
            requireNotNull(archiveImportReceipt(owner, batchId)?.takeIf { it.action == "archive_bulk_insert" })
        val window = requireNotNull(getConversationById(Uuid.parse(requireNotNull(receipt.targetRef))))
        check(window.assistantId == owner)
        val baseline = requireNotNull(archiveBatchBaseline(owner, batchId)) { "No import baseline" }
        val previous = dao.latestArchiveRollback(owner.toString(), batchId, DADDY_ACTOR_ID)
        val action = if (restore) "archive_undo_rollback" else "archive_rollback"
        val owned = window.archiveBatchNodes(batchId)
        if (previous?.action == action) {
            check(if (restore) ArchiveBatchBaseline.capture(owned) == baseline else owned.isEmpty()) {
                "Batch changed since the previous operation"
            }
            return@withTransaction previous.id
        }
        val operationId = java.util.UUID.randomUUID()
        val updated = if (restore) {
            check(previous?.action == "archive_rollback") { "Batch has not been rolled back" }
            val snapshot = snapshots.read(java.util.UUID.fromString(requireNotNull(previous).id))
            check(snapshot.batchId == batchId && ArchiveBatchBaseline.capture(snapshot.removed) == baseline)
            snapshot.restore(window)
        } else {
            val remainder = window.withoutUnchangedArchiveBatch(batchId, baseline)
            requireRollbackReferencesClear(window, owned)
            val snapshot = ArchiveRollbackSnapshot(owner, window.id, batchId, window.messageNodes.map { it.id }, owned)
            snapshots.write(operationId, snapshot)
            check(snapshots.read(operationId) == snapshot) { "Snapshot verification failed" }
            remainder
        }
        if (updated != window) updateConversation(updated)
        dao.upsertAuditEvent(me.rerere.rikkahub.data.db.entity.ActorAuditEventEntity(
            id = operationId.toString(), actorId = DADDY_ACTOR_ID, action = action,
            capability = DaddyCapability.ARCHIVE_EDIT_VERSIONED.name, executionSource = "CHAT_TOOL",
            sourceRef = owner.toString(), targetRef = batchId, result = "SUCCEEDED",
            detail = "rows=" + baseline.count, occurredAt = System.currentTimeMillis(),
        ))
        operationId.toString()
    }

    internal suspend fun relocateArchiveNodes(
        owner: Uuid,
        batch: String,
        destinationBatch: String,
        selected: Set<String>?,
        undo: String?,
        snapshots: ArchiveSnapshotStore,
    ): String = database.withTransaction {
        suspend fun window(reference: String): Conversation {
            val receipt = requireNotNull(archiveImportReceipt(owner, reference))
            require(receipt.action == "archive_bulk_insert")
            return requireNotNull(getConversationById(Uuid.parse(requireNotNull(receipt.targetRef)))).also {
                require(it.assistantId == owner)
            }
        }
        val source = window(batch)
        val target = window(destinationBatch)
        require(source.id != target.id)
        val operation = java.util.UUID.randomUUID()
        if (undo == null) {
            val nodes = source.archiveBatchNodes(batch).filter { node ->
                selected == null || node.messages.any { it.archiveOrigin?.sourceMessageId in selected }
            }
            require(nodes.isNotEmpty() && nodes.all { it.messages.size == 1 && !it.isFavorite })
            val origins = nodes.map { requireNotNull(it.messages.single().archiveOrigin) }
            require(selected == null || origins.map { it.sourceMessageId }.toSet() == selected)
            val moved = nodes.mapTo(hashSetOf()) { it.id }
            val remainingOrigins = source.messageNodes.asSequence()
                .filterNot { it.id in moved }
                .flatMap { it.messages.asSequence() }
                .mapNotNull { it.archiveOrigin }
                .toList()
            requireArchiveRelocationClosed(origins, remainingOrigins)
            requireRollbackReferencesClear(source, nodes)
            check(target.messageNodes.none { it.id in moved })
            val snapshot = ArchiveRollbackSnapshot(
                owner,
                source.id,
                batch,
                source.messageNodes.map { it.id },
                nodes,
                destinationId = target.id
            )
            snapshots.write(operation, snapshot)
            check(snapshots.read(operation) == snapshot)
            updateConversation(source.copy(messageNodes = source.messageNodes.filterNot { it.id in moved }))
            updateConversation(target.copy(messageNodes = target.messageNodes + nodes))
        } else {
            require(selected == null)
            val receipt = requireNotNull(archiveImportReceipt(owner, undo))
            require(receipt.action == "archive_relocate" && receipt.targetRef == target.id.toString())
            database.daddyHomeDao().relocationUndo(owner.toString(), DADDY_ACTOR_ID, "undo=$undo")?.let {
                return@withTransaction it
            }
            val snapshot = snapshots.read(java.util.UUID.fromString(undo))
            require(snapshot.destinationId == target.id && snapshot.batchId == batch)
            val moved = snapshot.removed.mapTo(hashSetOf()) { it.id }
            val live = target.messageNodes.filter { it.id in moved }
            check(live == snapshot.removed) { "Relocated messages changed" }
            requireRollbackReferencesClear(target, live)
            val restored = snapshot.restore(source)
            updateConversation(target.copy(messageNodes = target.messageNodes.filterNot { it.id in moved }))
            updateConversation(restored)
        }
        database.daddyHomeDao().upsertAuditEvent(me.rerere.rikkahub.data.db.entity.ActorAuditEventEntity(
            id = operation.toString(), actorId = DADDY_ACTOR_ID,
            action = if (undo == null) "archive_relocate" else "archive_undo_relocation",
            capability = DaddyCapability.ARCHIVE_EDIT_VERSIONED.name, executionSource = "CHAT_TOOL",
            sourceRef = owner.toString(), targetRef = target.id.toString(), result = "SUCCEEDED",
            detail = if (undo ==
                null) {
                "sourceBatch=$batch destinationBatch=$destinationBatch"
            } else {
                "undo=$undo"
            }, occurredAt = System.currentTimeMillis(),
        ))
        operation.toString()
    }

    private suspend fun requireRollbackReferencesClear(window: Conversation, owned: List<MessageNode>) {
        if (owned.isEmpty()) return
        val ids = owned.flatMap { node -> node.messages.map { it.id } }.toSet()
        val nodeIds = owned.mapTo(hashSetOf()) { it.id }
        val sourceNodes = owned.flatMap { node -> node.messages.mapNotNull { it.archiveOrigin?.sourceNodeId } }.toSet()
        check(window.messageNodes.none { node ->
            node.id !in nodeIds && node.messages.any { it.archiveOrigin?.sourceParentNodeId in sourceNodes }
        }) { "A retained source message depends on this batch" }
        val windowId = window.id.toString()
        val refs = listOf(windowId) + ids.flatMap {
            listOf(it.toString(), AtomicMemoryRepository.chatSourceRef(windowId, it.toString()))
        }
        for (chunk in refs.chunked(400)) {
            check(
                !database.memoryAtomDao().referencesArchiveBatch(chunk) &&
                    !database.objectReferenceDao().referencesArchiveBatch(chunk)
            ) { "Archive batch has dependent sources" }
        }
        for (rawId in conversationDAO.getAllIds()) {
            val conversation = if (rawId == windowId) window else getConversationById(Uuid.parse(rawId)) ?: continue
            val origin = conversation.config?.forkOrigin
            val join = conversation.config?.branchJoin
            check(origin?.parentNode !in nodeIds && origin?.childNode !in nodeIds &&
                join?.afterNode !in nodeIds && join?.topicNodeId !in nodeIds && join?.topicMessageId !in ids) {
                "A branch refers to this batch"
            }
            check(conversation.messageNodes.none { node ->
                node.id !in nodeIds && node.messages.any { message ->
                    message.annotations.any { it is UIMessageAnnotation.ReplyReference && it.targetMessageId in ids }
                }
            }) { "A message quotes this batch" }
        }
    }

    internal suspend fun appendArchiveWindows(
        windows: Map<String, Conversation>,
        now: Long,
    ): Map<String, ArchiveImportMergeResult> = database.withTransaction {
        windows.mapValues { (operation, window) -> appendArchiveToolBatch(window, operation, now) }
    }

    /** Chat tools append only missing source IDs. A retry cannot replace edits or move a batch's ownership. */
    internal suspend fun appendArchiveToolBatch(
        window: Conversation,
        operationId: String,
        now: Long
    ): ArchiveImportMergeResult =
        database.withTransaction {
            val existing = getConversationById(window.id)
            check(existing == null || existing.assistantId == window.assistantId)
            val known = existing?.messageNodes.orEmpty().mapTo(hashSetOf()) { it.id }
            val relocated = window.messageNodes.map { it.id.toString() }.chunked(400).flatMap {
                messageNodeDAO.nodesOutsideWindow(it, window.id.toString())
            }.toHashSet()
            val additions = window.messageNodes.filterNot { it.id in known || it.id.toString() in relocated }
            val merged = when {
                existing == null -> mergeArchiveImport(listOf(window.copy(messageNodes = additions)))
                additions.isEmpty() -> ArchiveImportMergeResult(0, 0, 0)
                else -> {
                    val combined = (existing.messageNodes + additions).sortedWith(
                        compareBy<MessageNode> {
                            it.messages.firstOrNull()?.archiveOrigin?.sourceOrder ?: Long.MAX_VALUE
                        }
                            .thenBy { it.id.toString() }
                    )
                    updateConversation(existing.copy(
                        messageNodes = combined,
                        createAt = minOf(existing.createAt, window.createAt),
                        updateAt = maxOf(existing.updateAt, window.updateAt),
                    ))
                    ArchiveImportMergeResult(0, additions.size, 0)
                }
            }
            // Hash the persisted projection, whose vault sealing and serialization also apply on readback.
            val snapshot = requireNotNull(getConversationById(window.id)).archiveBatchNodes(operationId)
            check(snapshot.size == additions.size)
            database.daddyHomeDao().upsertAuditEvent(me.rerere.rikkahub.data.db.entity.ActorAuditEventEntity(
                id = "baseline/$operationId", actorId = DADDY_ACTOR_ID, action = "archive_batch_baseline",
                capability = DaddyCapability.ARCHIVE_APPEND.name, executionSource = "CHAT_TOOL",
                sourceRef = window.assistantId.toString(), targetRef = window.id.toString(),
                result = "SUCCEEDED", detail = JsonInstant.encodeToString(ArchiveBatchBaseline.capture(snapshot)),
                occurredAt = now,
            ))
            val result = merged.copy(existingMessages = window.messageNodes.size - additions.size)
            database.daddyHomeDao().upsertAuditEvent(me.rerere.rikkahub.data.db.entity.ActorAuditEventEntity(
                id = operationId, actorId = DADDY_ACTOR_ID, action = "archive_bulk_insert",
                capability = DaddyCapability.ARCHIVE_APPEND.name, executionSource = "CHAT_TOOL",
                sourceRef = window.assistantId.toString(), targetRef = window.id.toString(),
                result = "SUCCEEDED", detail =
                "inserted=" + result.newMessages + ", existing=" + result.existingMessages,
                occurredAt = now,
            ))
            result
        }

    suspend fun archiveAttachmentUrls(conversationIds: Collection<Uuid>, owner: Uuid): Map<String, String> {
        val result = linkedMapOf<String, String>()
        conversationIds.forEach { id ->
            val conversation = getConversationById(id) ?: return@forEach
            require(conversation.assistantId == owner) { "Archive window belongs to another assistant" }
            conversation.messageNodes.asSequence().flatMap { it.messages.asSequence() }
                .flatMap { it.parts.asSequence() }
                .forEach partLoop@{ part ->
                    val key = part.metadata?.get("archive_attachment_key")
                        ?.let { it as? kotlinx.serialization.json.JsonPrimitive }
                        ?.contentOrNull
                        ?: return@partLoop
                    val state = part.metadata?.get("archive_restoration_state")
                        ?.let { it as? kotlinx.serialization.json.JsonPrimitive }
                        ?.contentOrNull
                    val url = when (part) {
                        is UIMessagePart.Image -> part.url
                        is UIMessagePart.Document -> part.url
                        is UIMessagePart.Video -> part.url
                        is UIMessagePart.Audio -> part.url
                        else -> null
                    }
                    if (state == "restored" && !url.isNullOrBlank()) result[key] = url
                }
        }
        return result
    }

    /** 随会话写锁保存单个流式回复，沿用存档的私密内容封存和分支格式。 */
    internal suspend fun checkpointReply(window: Uuid, index: Int, node: MessageNode) {
        val id = window.toString()
        val stable = node.copy(messages = node.messages.map { it.withStablePartIds() })
        database.withTransaction {
            check(messageNodeDAO.nodesOutsideWindow(listOf(node.id.toString()), id).isEmpty())
            saveMessageNodes(id, listOf(stable), startIndex = index)
            // 正常收尾会在全量事务中清除此标记，进程被终止则由既有恢复流程补索引。
            database.openHelper.writableDatabase.execSQL(
                "INSERT OR IGNORE INTO $MESSAGE_FTS_PENDING_TABLE(conversation_id) VALUES (?)",
                arrayOf(id),
            )
        }
    }

    suspend fun updateConversation(conversation: Conversation) {
        database.withTransaction {
            conversationDAO.update(
                conversationToConversationEntity(preserveBranchJoin(conversation))
            )
            // 删除旧的节点，插入新的节点
            messageNodeDAO.deleteByConversation(conversation.id.toString())
            saveMessageNodes(conversation.id.toString(), conversation.messageNodes)
            messageFtsManager.indexConversation(conversation)
        }
    }

    /**
     * Permanent deletion invalidates persisted reply snapshots in every other conversation/fork.
     * This rare operation deliberately favors privacy over write cost.
     */
    suspend fun invalidateReplySnapshots(
        targetMessageId: Uuid,
        exceptConversationIds: Set<Uuid> = emptySet(),
    ): Int {
        var changed = 0
        for (rawId in conversationDAO.getAllIds()) {
            val id = runCatching { Uuid.parse(rawId) }.getOrNull() ?: continue
            if (id in exceptConversationIds) continue
            val conversation = getConversationById(id) ?: continue
            val updated = conversation.invalidateReplySnapshots(targetMessageId)
            if (updated !== conversation) {
                updateConversation(updated)
                changed++
            }
        }
        return changed
    }

    internal suspend fun prepareWindowRemoval(owner: Uuid, ids: Collection<Uuid>, batch: java.util.UUID, source: String) =
        database.withTransaction {
            val key = "window-selection/$owner/$batch"
            val selected = JsonInstant.encodeToString(ids.map { it.toString() }.sorted())
            val audit = database.daddyHomeDao()
            val prior = audit.windowSelection(key, owner.toString())
            if (prior == null) {
                require(ids.all { belongsToAssistant(it, owner) })
                audit.upsertAuditEvent(me.rerere.rikkahub.data.db.entity.ActorAuditEventEntity(
                    id = key, actorId = DADDY_ACTOR_ID, action = "window_selection", capability = DaddyCapability.ARCHIVE_PURGE.name,
                    executionSource = source, sourceRef = owner.toString(), targetRef = batch.toString(),
                    result = "SUCCEEDED", detail = selected, occurredAt = System.currentTimeMillis(),
                ))
            } else {
                require(prior == selected) { "重试必须使用原来选择的窗口" }
            }
        }

    internal fun archivedRemovals(owner: Uuid) =
        database.daddyHomeDao().archivedRemovalReceipts(owner.toString(), DADDY_ACTOR_ID)

    internal suspend fun removedWindows(owner: Uuid, batch: java.util.UUID) =
        database.daddyHomeDao().removedWindows(owner.toString(), DADDY_ACTOR_ID, batch.toString())

    internal suspend fun removeSelectedWindow(
        owner: Uuid,
        id: Uuid,
        batch: java.util.UUID,
        store: me.rerere.rikkahub.data.archive.WindowRemovalStore,
        executionSource: String,
    ) {
        val key = id.toString()
        // Snapshot the exact persisted rows. Never skip unreadable pages when making an undo copy.
        val (row, nodes, favorites) = database.withTransaction {
            val entity = requireNotNull(conversationDAO.getConversationById(key))
            require(entity.assistantId == owner.toString())
            Triple(entity, messageNodeDAO.getNodesOfConversation(key), favoriteDAO.favoritesInWindow(key))
        }
        val current = conversationEntityToConversation(row, nodes.map { it.toMessageNode(false) })
        require(current.assistantId == owner && current.messageNodes.size == nodes.size)
        val operation = store.member(owner.toString(), batch, key)
        val saved = me.rerere.rikkahub.data.archive.RemovedWindow(current, favorites)
        // Keep compression, keystore operations and the mandatory restore check out of Room.
        store.writeVerified(operation, saved)
        database.withTransaction {
            check(row == conversationDAO.getConversationById(key) &&
                nodes == messageNodeDAO.getNodesOfConversation(key) &&
                favorites == favoriteDAO.favoritesInWindow(key)) { "窗口已变化，请重新选择" }
            if (executionSource == "ARCHIVE_UI") {
                val join = requireNotNull(current.config?.branchJoin)
                require(join.archiveId == id && join.mainId != id)
                require(observeBranchMetadata(owner).first().none { it.join?.mainId == id })
            }
            messageFtsManager.deleteConversation(key)
            favoriteDAO.deleteNodeFavoritesOfConversation(key)
            conversationDAO.delete(row)
            // Reversible deletion keeps the managed attachments available to the snapshot and other chats.
            database.daddyHomeDao().upsertAuditEvent(me.rerere.rikkahub.data.db.entity.ActorAuditEventEntity(
                id = operation.toString(), actorId = DADDY_ACTOR_ID, action = "window_remove",
                capability = DaddyCapability.ARCHIVE_PURGE.name, executionSource = executionSource,
                sourceRef = owner.toString(), targetRef = key, result = "SUCCEEDED",
                detail = batch.toString(), occurredAt = System.currentTimeMillis(),
            ))
        }
    }

    internal suspend fun restoreSelectedWindows(
        owner: Uuid,
        batch: java.util.UUID,
        store: me.rerere.rikkahub.data.archive.WindowRemovalStore,
    ): Int = database.withTransaction {
        val audit = database.daddyHomeDao()
        val records = removedWindows(owner, batch)
        require(records.isNotEmpty())
        if (audit.purgeUndo(owner.toString(), DADDY_ACTOR_ID, batch.toString(), "window_restore") != null) {
            return@withTransaction 0
        }
        for (record in records) {
            val id = requireNotNull(record.targetRef)
            val snapshot = store.read(store.member(owner.toString(), batch, id))
            val saved = snapshot.conversation
            require(saved.assistantId == owner && saved.id.toString() == id && !existsConversationById(saved.id)) {
                "Window identity is already in use"
            }
            require(saved.messageNodes.map { it.id.toString() }.chunked(400).all {
                messageNodeDAO.nodesOutsideWindow(it, id).isEmpty()
            }) { "Message nodes have moved to another window" }
            insertConversation(saved)
            for (favorite in snapshot.favorites) {
                require(favoriteDAO.getByRefKey(favorite.refKey) == null)
                favoriteDAO.upsert(favorite)
            }
        }
        audit.upsertAuditEvent(me.rerere.rikkahub.data.db.entity.ActorAuditEventEntity(
            id = java.util.UUID.randomUUID().toString(), actorId = DADDY_ACTOR_ID, action = "window_restore",
            capability = DaddyCapability.ARCHIVE_PURGE.name,
            executionSource = if (records.all { it.executionSource == "ARCHIVE_UI" }) "ARCHIVE_UI" else "CHAT_TOOL",
            sourceRef = owner.toString(),
            targetRef = owner.toString(), result = "SUCCEEDED", detail = batch.toString(), occurredAt = System.currentTimeMillis(),
        ))
        records.size
    }

    suspend fun deleteConversation(conversation: Conversation) {
        // 获取完整的 Conversation（包含 messageNodes）以正确清理文件
        val fullConversation = if (conversation.messageNodes.isEmpty()) {
            getConversationById(conversation.id) ?: conversation
        } else {
            conversation
        }
        val conversationId = conversation.id.toString()
        database.withTransaction {
            messageFtsManager.deleteConversation(conversationId)
            // 收藏表和会话没有外键，要单独删
            favoriteDAO.deleteNodeFavoritesOfConversation(conversationId)
            // message_node 会通过 CASCADE 自动删除
            conversationDAO.delete(
                conversationToConversationEntity(conversation)
            )
        }
        filesManager.deleteChatFiles(fullConversation.files)
    }

    /** 删除这些节点的收藏，节点从会话里移除后调用 */
    suspend fun deleteNodeFavorites(conversationId: Uuid, nodeIds: Collection<Uuid>) {
        nodeIds
            .map { NodeFavoriteAdapter.buildRefKey(conversationId.toString(), it.toString()) }
            .chunked(500)
            .forEach { favoriteDAO.deleteByRefKeys(it) }
    }

    suspend fun searchMessages(
        keyword: String,
        sort: MessageSearchSort = MessageSearchSort.RELEVANCE,
        assistantId: Uuid? = null,
    ) = searchMessagesInScope(keyword, sort, assistantId?.let { listOf(it.toString()) })

    /** 只在 [assistantIds] 这些助手的对话里搜索 */
    suspend fun matchingTimelineWindows(keyword: String, owner: Uuid): Set<String> {
        indexPendingConversations()
        return messageFtsManager.matchingWindows(keyword, owner.toString())
    }

    suspend fun searchMessagesOfAssistants(keyword: String, assistantIds: Set<Uuid>) =
        searchMessagesInScope(keyword, MessageSearchSort.RELEVANCE, assistantIds.map { it.toString() })

    private suspend fun searchMessagesInScope(keyword: String, sort: MessageSearchSort, assistantIds: List<String>?): List<MessageSearchResult> {
        indexPendingConversations()
        return enrichSearchPartIds(messageFtsManager.search(keyword, sort, assistantIds), keyword)
    }

    suspend fun browseArchive(
        kind: ArchiveBrowseKind,
        date: LocalDate? = null,
        assistantId: Uuid? = null,
        limit: Int = 300,
    ): List<ArchiveBrowseResult> {
        if (limit <= 0) return emptyList()
        val results = mutableListOf<ArchiveBrowseResult>()
        val ids = conversationDAO.getAllIds()
        for (id in ids) {
            val uuid = runCatching { Uuid.parse(id) }.getOrNull() ?: continue
            val conversation = getConversationById(uuid) ?: continue
            if (assistantId != null && conversation.assistantId != assistantId) continue
            results += conversation.projectArchive(kind = kind, date = date)
        }
        return results
            .sortedWith(
                compareByDescending<ArchiveBrowseResult> { it.provenance.messageTimeEpochMillis != null }
                    .thenByDescending { it.provenance.messageTimeEpochMillis ?: Long.MIN_VALUE }
                    .thenByDescending { it.provenance.sourceOrder }
            )
            .take(limit)
    }

    private suspend fun enrichSearchPartIds(
        results: List<me.rerere.rikkahub.data.db.fts.MessageSearchResult>,
        keyword: String,
    ): List<me.rerere.rikkahub.data.db.fts.MessageSearchResult> {
        val conversations = mutableMapOf<Uuid, Conversation?>()
        return results.map { result ->
            val conversationId = runCatching { Uuid.parse(result.conversationId) }.getOrNull()
                ?: return@map result
            val conversation = if (conversations.containsKey(conversationId)) {
                conversations[conversationId]
            } else {
                getConversationById(conversationId).also { conversations[conversationId] = it }
            } ?: return@map result
            val messageId = runCatching { Uuid.parse(result.messageId) }.getOrNull()
                ?: return@map result
            val message = conversation.getMessageNodeByMessageId(messageId)
                ?.messages
                ?.firstOrNull { it.id == messageId }
                ?: return@map result
            val literalIndex = message.parts.indexOfFirst { part ->
                part is UIMessagePart.Text && part.text.contains(keyword, ignoreCase = true)
            }
            val fallbackIndex = message.parts.indexOfFirst { it is UIMessagePart.Text }
            val index = literalIndex.takeIf { it >= 0 } ?: fallbackIndex.takeIf { it >= 0 }
            result.copy(partId = index?.let { message.partIdAt(it)?.toString() })
        }
    }

    suspend fun rebuildAllIndexes(onProgress: (current: Int, total: Int) -> Unit = { _, _ -> }) {
        messageFtsManager.scheduleRebuild()
        indexPendingConversations(onProgress)
    }

    private suspend fun indexPendingConversations(onProgress: (Int, Int) -> Unit = { _, _ -> }) {
        val allIds = messageFtsManager.pendingConversations()
        val total = allIds.size
        allIds.forEachIndexed { index, id ->
            database.withTransaction {
                val entity = conversationDAO.getConversationById(id)
                if (entity == null) {
                    messageFtsManager.deleteConversation(id)
                } else {
                    messageFtsManager.indexConversation(conversationEntityToConversation(entity, loadMessageNodes(id)))
                }
            }
            onProgress(index + 1, total)
        }
    }

    fun conversationToConversationEntity(conversation: Conversation): ConversationEntity {
        require(conversation.messageNodes.none { it.messages.any { message -> message.hasBase64Part() } })
        return ConversationEntity(
            id = conversation.id.toString(),
            title = conversation.title,
            nodes = "[]", // nodes 现在存储在单独的表中
            createAt = conversation.createAt.toEpochMilli(),
            updateAt = conversation.updateAt.toEpochMilli(),
            assistantId = conversation.assistantId.toString(),
            chatSuggestions = JsonInstant.encodeToString(conversation.chatSuggestions),
            isPinned = conversation.isPinned,
            customSystemPrompt = conversation.customSystemPrompt ?: "",
            modeInjectionIds = JsonInstant.encodeToString(conversation.modeInjectionIds),
            lorebookIds = JsonInstant.encodeToString(conversation.lorebookIds),
            workspaceCwd = conversation.workspaceCwd ?: "",
            folderId = conversation.folderId?.toString() ?: "",
            config = conversation.config?.let { JsonInstant.encodeToString(it) } ?: "",
        )
    }

    fun conversationEntityToConversation(
        conversationEntity: ConversationEntity,
        messageNodes: List<MessageNode>
    ): Conversation {
        return Conversation(
            id = Uuid.parse(conversationEntity.id),
            title = conversationEntity.title,
            messageNodes = messageNodes.filter { it.messages.isNotEmpty() },
            createAt = Instant.ofEpochMilli(conversationEntity.createAt),
            updateAt = Instant.ofEpochMilli(conversationEntity.updateAt),
            assistantId = Uuid.parse(conversationEntity.assistantId),
            chatSuggestions = JsonInstant.decodeFromString(conversationEntity.chatSuggestions),
            isPinned = conversationEntity.isPinned,
            customSystemPrompt = conversationEntity.customSystemPrompt.ifEmpty { null },
            modeInjectionIds = JsonInstant.decodeFromString(conversationEntity.modeInjectionIds),
            lorebookIds = JsonInstant.decodeFromString(conversationEntity.lorebookIds),
            workspaceCwd = conversationEntity.workspaceCwd.ifEmpty { null },
            folderId = conversationEntity.folderId.ifEmpty { null }?.let { Uuid.parse(it) },
            config = conversationEntity.config.ifEmpty { null }?.let { JsonInstant.decodeFromString(it) },
        )
    }

    fun getPinnedConversations(): Flow<List<Conversation>> {
        return conversationDAO
            .getPinnedConversations()
            .map { flow ->
                flow.map { entity ->
                    conversationEntityToConversation(entity, emptyList())
                }
            }
    }

    suspend fun updatePinStatus(conversationId: Uuid, isPinned: Boolean) {
        conversationDAO.updatePinStatus(
            id = conversationId.toString(),
            isPinned = isPinned,
        )
    }

    suspend fun updateConversationAssistant(conversationId: Uuid, assistantId: Uuid) {
        conversationDAO.updateAssistantId(conversationId.toString(), assistantId.toString())
    }

    /**
     * 只更新会话持有的配置（含注入绑定和工作目录），不重写消息节点。
     */
    internal fun observeProjectContext(id: Uuid, actor: Uuid) =
        conversationDAO.observeConfigForActor(id.toString(), actor.toString()).map { value ->
            value?.takeIf { it.isNotBlank() }?.let { JsonInstant.decodeFromString<ConversationConfig>(it).projectContext }
        }

    internal suspend fun projectContext(id: Uuid, actor: Uuid) =
        conversationDAO.configForActor(
            id.toString(),
            actor.toString()
        )?.takeIf { it.isNotBlank() }?.let { JsonInstant.decodeFromString<ConversationConfig>(it).projectContext }

    suspend fun conversationContextMode(id: Uuid, actor: Uuid): ConversationContextMode =
        conversationDAO.configForActor(id.toString(), actor.toString())
            ?.takeIf(String::isNotBlank)
            ?.let { raw ->
                runCatching {
                    JsonInstant.decodeFromString<ConversationConfig>(
                        raw
                    ).contextMode
                }.getOrNull()
            }
            ?: ConversationContextMode.FLOWING

    suspend fun updateConversationConfig(conversation: Conversation) = database.withTransaction {
        conversationDAO.updateConfig(
            id = conversation.id.toString(),
            config = preserveBranchJoin(conversation).config?.let { JsonInstant.encodeToString(it) } ?: "",
            modeInjectionIds = JsonInstant.encodeToString(conversation.modeInjectionIds),
            lorebookIds = JsonInstant.encodeToString(conversation.lorebookIds),
            workspaceCwd = conversation.workspaceCwd ?: "",
        )
    }

    suspend fun updateTitle(conversationId: Uuid, title: String) {
        conversationDAO.updateTitle(conversationId.toString(), title)
    }

    suspend fun updateCustomSystemPrompt(conversationId: Uuid, customSystemPrompt: String?) {
        conversationDAO.updateCustomSystemPrompt(conversationId.toString(), customSystemPrompt ?: "")
    }

    suspend fun updateChatSuggestions(conversationId: Uuid, chatSuggestions: List<String>) {
        conversationDAO.updateChatSuggestions(
            id = conversationId.toString(),
            chatSuggestions = JsonInstant.encodeToString(chatSuggestions),
        )
    }

    /**
     * 单列更新会话的文件夹归属，folderId 为 null 表示移出文件夹（未归类）。
     */
    suspend fun updateConversationFolderId(conversationId: Uuid, folderId: Uuid?) {
        conversationDAO.updateFolderId(
            id = conversationId.toString(),
            folderId = folderId?.toString() ?: ""
        )
    }

    private fun conversationSummaryToConversation(entity: LightConversationEntity): Conversation {
        return Conversation(
            id = Uuid.parse(entity.id),
            assistantId = Uuid.parse(entity.assistantId),
            title = entity.title,
            isPinned = entity.isPinned,
            createAt = Instant.ofEpochMilli(entity.createAt),
            updateAt = Instant.ofEpochMilli(entity.updateAt),
            messageNodes = emptyList(),
            folderId = entity.folderId.ifEmpty { null }?.let { Uuid.parse(it) },
        )
    }

    private suspend fun loadMessageNodes(conversationId: String): List<MessageNode> {
        val favoriteNodeIds = favoriteDAO
            .getFavoriteNodeIdsOfConversation(conversationId)
            .mapNotNull { runCatching { Uuid.parse(it) }.getOrNull() }
            .toSet()

        return database.withTransaction {
            val nodes = mutableListOf<MessageNode>()
            var offset = 0
            val pageSize = 64
            while (true) {
                val page = try {
                    messageNodeDAO.getNodesOfConversationPaged(conversationId, pageSize, offset)
                } catch (e: SQLiteBlobTooBigException) {
                    e.printStackTrace()
                    offset += pageSize
                    continue
                } catch (e: CancellationException) {
                    // CancellationException 是 IllegalStateException 的子类，必须先重新抛出，否则取消后会在事务内无限循环
                    throw e
                } catch (e: IllegalStateException) {
                    e.printStackTrace()
                    offset += pageSize
                    continue
                }
                if (page.isEmpty()) break
                page.forEach { entity ->
                    nodes.add(entity.toMessageNode(Uuid.parse(entity.id) in favoriteNodeIds))
                }
                offset += page.size
            }
            nodes
        }
    }

    private suspend fun saveMessageNodes(conversationId: String, nodes: List<MessageNode>, startIndex: Int = 0) {
        val entities = nodes.mapIndexed { index, node ->
            MessageNodeEntity(
                id = node.id.toString(),
                conversationId = conversationId,
                nodeIndex = startIndex + index,
                messages = encodeMessageNodePayload(
                    messages = node.messages.map { it.sealPrivateVaultParts() },
                    reactions = node.reactions,
                ),
                selectIndex = node.selectIndex
            )
        }
        messageNodeDAO.insertAll(entities)
    }
}

@Serializable
internal data class PersistedMessageNodePayload(
    val messages: List<UIMessage>,
    val reactions: List<MessageReaction> = emptyList(),
)

/** UI projection only. Writable sessions always initialize independently from the full archive. */
data class ChatTimelineWindow(val display: Conversation, val oldestNodeId: Uuid?)

data class ChatTimelinePage(val nodes: List<MessageNode>, val oldestNodeId: Uuid?)

private fun MessageNodeEntity.toMessageNode(
    isFavorite: Boolean,
    sourceConversationId: Uuid? = null,
): MessageNode {
    val payload = decodeMessageNodePayload(messages)
    return MessageNode(
        id = Uuid.parse(id),
        messages = payload.messages.map { it.sealPrivateVaultParts() },
        selectIndex = selectIndex,
        reactions = payload.reactions,
        isFavorite = isFavorite,
        sourceConversationId = sourceConversationId,
    )
}

internal fun encodeMessageNodePayload(
    messages: List<UIMessage>,
    reactions: List<MessageReaction>,
): String = JsonInstant.encodeToString(
    PersistedMessageNodePayload(
        messages = messages,
        reactions = reactions,
    )
)

internal fun decodeMessageNodePayload(raw: String): PersistedMessageNodePayload =
    runCatching {
        JsonInstant.decodeFromString<PersistedMessageNodePayload>(raw)
    }.getOrElse {
        // Older archives stored a plain List<UIMessage> in this column.
        PersistedMessageNodePayload(
            messages = JsonInstant.decodeFromString<List<UIMessage>>(raw),
            reactions = emptyList(),
        )
    }

/**
 * 轻量级的会话查询结果，不包含 nodes 和 suggestions 字段
 */
data class LightConversationEntity(
    val id: String,
    val assistantId: String,
    val title: String,
    val isPinned: Boolean,
    val createAt: Long,
    val updateAt: Long,
    val folderId: String = "",
)

data class ConversationPageResult(
    val items: List<Conversation>,
    val nextOffset: Int?,
)

data class ArchiveImportMergeResult(
    val newConversations: Int,
    val newMessages: Int,
    val existingMessages: Int,
)

internal data class MergedArchiveConversation(
    val conversation: Conversation,
    val newMessages: Int,
    val existingMessages: Int,
)

internal fun mergeArchiveConversation(
    existing: Conversation,
    incoming: Conversation,
): MergedArchiveConversation {
    val existingNodes = existing.messageNodes.associateBy(MessageNode::id)
    var added = 0
    var alreadyPresent = 0
    val incomingNodeIds = incoming.messageNodes.mapTo(linkedSetOf(), MessageNode::id)
    val mergedNodes = incoming.messageNodes.map { incomingNode ->
        val currentNode = existingNodes[incomingNode.id]
        if (currentNode == null) {
            added += incomingNode.messages.size
            incomingNode
        } else {
            val deletedById = currentNode.messages.filter { it.isPermanentlyDeleted }.associateBy { it.id }
            val currentBySource = currentNode.messages.associateBy(UIMessage::archiveIdentity)
            val mergedMessages = currentNode.messages.toMutableList()
            incomingNode.messages.forEach { incomingMessage ->
                val identity = incomingMessage.archiveIdentity()
                val current = deletedById[incomingMessage.id] ?: currentBySource[identity]
                if (current == null) {
                    mergedMessages += incomingMessage
                    added++
                } else {
                    val index = mergedMessages.indexOfFirst { it.id == current.id }
                    if (!current.isPermanentlyDeleted) {
                        mergedMessages[index] =
                            mergeArchiveMessage(current, incomingMessage)
                    }
                    alreadyPresent++
                }
            }
            val selection = incomingNode.messages.getOrNull(incomingNode.selectIndex)
            val selectedIdentity = selection?.archiveIdentity()
            val selectedIndex =
                mergedMessages.indexOfFirst { it.id == selection?.id || it.archiveIdentity() == selectedIdentity }
                    .takeIf { it >= 0 }
                    ?: currentNode.selectIndex.coerceIn(mergedMessages.indices)
            currentNode.copy(messages = mergedMessages, selectIndex = selectedIndex)
        }
    } + existing.messageNodes.filter { it.id !in incomingNodeIds }

    val merged = existing.copy(
        title = incoming.title.ifBlank { existing.title },
        messageNodes = mergedNodes,
        createAt = minOf(existing.createAt, incoming.createAt),
        updateAt = maxOf(existing.updateAt, incoming.updateAt),
    )
    return MergedArchiveConversation(merged, added, alreadyPresent)
}

private fun UIMessage.archiveIdentity(): String {
    val origin = archiveOrigin
    return if (origin == null) {
        "local:$id"
    } else {
        "${origin.source}:${origin.sourceConversationId}:${origin.sourceNodeId}:${origin.sourceMessageId}"
    }
}

private fun mergeArchiveMessage(existing: UIMessage, incoming: UIMessage): UIMessage {
    val currentOrigin = existing.archiveOrigin
    val incomingOrigin = incoming.archiveOrigin
    val mergedOrigin = mergeArchiveOrigin(currentOrigin, incomingOrigin)
    val annotations = existing.annotations.filterNot { it is UIMessageAnnotation.ArchiveOrigin } +
        listOfNotNull(mergedOrigin)
    val improvedTime = currentOrigin != null && incomingOrigin != null &&
        incomingOrigin.sourceTimePrecision.rank() > currentOrigin.sourceTimePrecision.rank()
    return existing.copy(
        parts = mergeArchiveParts(existing.parts, incoming.parts),
        annotations = annotations,
        createdAt = if (improvedTime) incoming.createdAt else existing.createdAt,
        modelSnapshot = existing.modelSnapshot ?: incoming.modelSnapshot,
        providerSnapshot = existing.providerSnapshot ?: incoming.providerSnapshot,
    )
}

private fun mergeArchiveOrigin(
    current: UIMessageAnnotation.ArchiveOrigin?,
    incoming: UIMessageAnnotation.ArchiveOrigin?,
): UIMessageAnnotation.ArchiveOrigin? {
    if (current == null) return incoming
    if (incoming == null) return current
    val betterTime = if (incoming.sourceTimePrecision.rank() > current.sourceTimePrecision.rank()) {
        incoming
    } else {
        current
    }
    val currentMetadata = current.metadata
    val incomingMetadata = incoming.metadata
    val metadata = when {
        currentMetadata == null -> incomingMetadata
        incomingMetadata == null -> currentMetadata
        else -> kotlinx.serialization.json.JsonObject(currentMetadata + incomingMetadata)
    }
    return incoming.copy(
        sourceConversationTitle = incoming.sourceConversationTitle ?: current.sourceConversationTitle,
        sourceParentNodeId = incoming.sourceParentNodeId ?: current.sourceParentNodeId,
        sourceChildNodeIds = incoming.sourceChildNodeIds.ifEmpty { current.sourceChildNodeIds },
        sourceBranchIds = incoming.sourceBranchIds.ifEmpty { current.sourceBranchIds },
        sourceTime = betterTime.sourceTime,
        sourceTimeEpochMillis = betterTime.sourceTimeEpochMillis,
        sourceTimePrecision = betterTime.sourceTimePrecision,
        sourceUpdateTime = incoming.sourceUpdateTime ?: current.sourceUpdateTime,
        model = incoming.model ?: current.model,
        metadata = metadata,
    )
}

private fun me.rerere.ai.ui.ArchiveTimePrecision.rank(): Int = when (this) {
    me.rerere.ai.ui.ArchiveTimePrecision.UNKNOWN -> 0
    me.rerere.ai.ui.ArchiveTimePrecision.WINDOW_ANCHOR -> 1
    me.rerere.ai.ui.ArchiveTimePrecision.RANGE -> 2
    me.rerere.ai.ui.ArchiveTimePrecision.DATE -> 3
    me.rerere.ai.ui.ArchiveTimePrecision.EXACT -> 4
}

private fun mergeArchiveParts(
    existing: List<UIMessagePart>,
    incoming: List<UIMessagePart>,
): List<UIMessagePart> {
    val incomingAttachments = incoming.mapNotNull { part -> part.archiveAttachmentKey()?.let { it to part } }.toMap()
    if (incomingAttachments.isEmpty()) return existing
    val seen = mutableSetOf<String>()
    val merged = existing.map { part ->
        val key = part.archiveAttachmentKey() ?: return@map part
        seen += key
        val replacement = incomingAttachments[key] ?: return@map part
        if (part.archiveRestorationState() == "missing" && replacement.archiveRestorationState() == "restored") {
            replacement
        } else {
            part
        }
    }.toMutableList()
    incomingAttachments.forEach { (key, part) -> if (key !in seen) merged += part }
    return merged
}

private fun UIMessagePart.archiveAttachmentKey(): String? =
    metadata?.get("archive_attachment_key")?.let { it as? JsonPrimitive }?.contentOrNull

private fun UIMessagePart.archiveRestorationState(): String? =
    metadata?.get("archive_restoration_state")?.let { it as? JsonPrimitive }?.contentOrNull

// Old rows are arrays, newer rows wrap the same array with node-level reactions.
// Apply visibility before LIMIT/OFFSET so a window can begin with any number of hidden nodes.
internal const val VISIBLE_WINDOW_SQL = """
    WITH selected AS (
        SELECT n.id, json_extract(n.messages,
            CASE json_type(n.messages) WHEN 'array' THEN '$[' ELSE '$.messages[' END || n.select_index || ']') AS msg
        FROM message_node n WHERE n.conversation_id = ? AND n.select_index >= 0
    )
    SELECT n.* FROM selected s JOIN message_node n ON n.id = s.id
    WHERE json_extract(s.msg, '$.role') <> 'tool'
      AND NOT EXISTS (SELECT 1 FROM json_each(s.msg, '$.annotations') a
          WHERE json_extract(a.value, '$.type') = 'message_lifecycle'
            AND json_extract(a.value, '$.state') IN ('hidden', 'deleted'))
    ORDER BY n.node_index, n.id
"""

private const val IMPORTED_HISTORY_BASE_SQL = """
    WITH RECURSIVE branch_edges(child, parent) AS (
        SELECT id,
            CASE WHEN json_valid(config) THEN json_extract(config, '$.forkOrigin.parentId') END
        FROM conversationentity
        WHERE CASE WHEN json_valid(config) THEN json_extract(config, '$.forkOrigin.parentId') END IS NOT NULL
    ), branch_family(id) AS (
        SELECT ?
        UNION
        SELECT edge.child FROM branch_edges edge JOIN branch_family family ON edge.parent = family.id
        UNION
        SELECT edge.parent FROM branch_edges edge JOIN branch_family family ON edge.child = family.id
    ), selected AS (
        SELECT n.id, n.conversation_id, n.node_index, json_extract(n.messages,
            CASE json_type(n.messages) WHEN 'array' THEN '$[' ELSE '$.messages[' END || n.select_index || ']') AS msg
        FROM message_node n JOIN conversationentity c ON c.id = n.conversation_id
        WHERE c.assistant_id = ?
          AND (c.id = ? OR c.id NOT IN (SELECT id FROM branch_family))
          AND c.id NOT IN (SELECT value FROM json_each(?))
          AND n.select_index >= 0
    ), visible AS (
        SELECT s.*,
            (SELECT a.value FROM json_each(s.msg, '$.annotations') a
             WHERE json_extract(a.value,'$.type') = 'archive_origin'
             ORDER BY CAST(a.key AS INTEGER) DESC LIMIT 1) AS origin
        FROM selected s
        WHERE json_extract(s.msg,'$.role') IN ('user','assistant')
          AND NOT EXISTS (SELECT 1 FROM json_each(s.msg, '$.annotations') life
                             WHERE json_extract(life.value,'$.type') = 'message_lifecycle'
                               AND json_extract(life.value,'$.state') IN ('hidden','deleted'))
    ), ranked AS (
        SELECT v.id, v.conversation_id, v.node_index, v.msg, v.origin,
            ROW_NUMBER() OVER (
                PARTITION BY CASE
                    WHEN v.origin IS NULL THEN 'local:' || v.conversation_id || ':' || COALESCE(json_extract(v.msg,'$.id'), v.id)
                    ELSE 'archive:' || COALESCE(json_extract(v.origin,'$.source'),'') || ':' ||
                         COALESCE(json_extract(v.origin,'$.sourceConversationId'),'') || ':' ||
                         COALESCE(json_extract(v.origin,'$.sourceMessageId'), v.id)
                END
                ORDER BY v.id
            ) AS copyNumber,
            COALESCE(
                CASE WHEN v.origin IS NULL AND json_extract(v.msg,'$.isContextCheckpoint') = 1 THEN (
                    SELECT COALESCE(
                        json_extract(boundary.origin,'$.sourceTimeEpochMillis'),
                        CAST((julianday(json_extract(boundary.msg,'$.createdAt')) - 2440587.5) * 86400000 AS INTEGER)
                    )
                    FROM visible boundary
                    WHERE boundary.conversation_id = v.conversation_id
                      AND boundary.node_index < v.node_index
                      AND COALESCE(json_extract(boundary.msg,'$.isContextCheckpoint'), 0) = 0
                    ORDER BY boundary.node_index DESC LIMIT 1
                ) END,
                json_extract(v.origin,'$.sourceTimeEpochMillis'),
                CAST((julianday(json_extract(v.msg,'$.createdAt')) - 2440587.5) * 86400000 AS INTEGER),
                0
            ) AS timeKey,
            COALESCE(
                CASE WHEN v.origin IS NULL AND json_extract(v.msg,'$.isContextCheckpoint') = 1 THEN (
                    SELECT COALESCE(json_extract(boundary.origin,'$.sourceOrder'), 0)
                    FROM visible boundary
                    WHERE boundary.conversation_id = v.conversation_id
                      AND boundary.node_index < v.node_index
                      AND COALESCE(json_extract(boundary.msg,'$.isContextCheckpoint'), 0) = 0
                    ORDER BY boundary.node_index DESC LIMIT 1
                ) END,
                json_extract(v.origin,'$.sourceOrder'), 0
            ) AS timelineOrder
        FROM visible v
    )
"""

internal const val IMPORTED_HISTORY_COUNT_SQL =
    IMPORTED_HISTORY_BASE_SQL + " SELECT COUNT(*) FROM ranked WHERE copyNumber = 1"

internal const val IMPORTED_HISTORY_OFFSET_SQL = IMPORTED_HISTORY_BASE_SQL + """
    , ordered AS (
        SELECT r.*,
            ROW_NUMBER() OVER (
                ORDER BY r.timeKey ASC,
                         r.timelineOrder ASC,
                         r.conversation_id ASC, r.node_index ASC, r.id ASC
            ) - 1 AS globalOffset
        FROM ranked r
        WHERE r.copyNumber = 1
    )
    SELECT COALESCE((
        SELECT o.globalOffset
        FROM ordered o
        JOIN message_node n ON n.id = o.id
        WHERE n.conversation_id = ?
          AND EXISTS (
              SELECT 1
              FROM json_each(
                  CASE json_type(n.messages)
                      WHEN 'array' THEN n.messages
                      ELSE json_extract(n.messages, '$.messages')
                  END
              ) message
              WHERE json_extract(message.value, '$.id') = ?
          )
        LIMIT 1
    ), -1)
"""

internal const val IMPORTED_HISTORY_SQL = IMPORTED_HISTORY_BASE_SQL + """
    SELECT n.* FROM ranked r JOIN message_node n ON n.id = r.id WHERE copyNumber = 1
    ORDER BY r.timeKey ASC,
             r.timelineOrder ASC,
             r.conversation_id ASC, r.node_index ASC, r.id ASC
"""

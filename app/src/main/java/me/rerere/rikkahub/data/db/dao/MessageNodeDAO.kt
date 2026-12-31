package me.rerere.rikkahub.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import me.rerere.rikkahub.data.db.entity.MessageNodeEntity

private const val TIMELINE_PAGE_SIZE = 64

@Dao
interface MessageNodeDAO {
    @Query("SELECT * FROM message_node WHERE conversation_id = :window AND id = :nodeId LIMIT 1")
    suspend fun exactNode(window: String, nodeId: String): MessageNodeEntity?

    @Query("""SELECT * FROM message_node WHERE conversation_id = :window
        AND (id = :ref OR instr(messages, :ref) > 0) ORDER BY (id = :ref) DESC, node_index""")
    suspend fun sourceCandidates(window: String, ref: String): List<MessageNodeEntity>

    // The payload has two historical encodings. This is only a prefilter. Decode and
    // check lifecycle, owner and selected version before returning any archive content.
    @Query("""SELECT n.* FROM message_node n JOIN conversationentity c ON c.id = n.conversation_id
        WHERE c.assistant_id = :owner AND (:window IS NULL OR c.id = :window)
          AND (instr(n.messages, 'HIDDEN') > 0 OR instr(n.messages, '"hiddenSegments":["') > 0)
        ORDER BY c.update_at DESC, n.conversation_id, n.node_index DESC, n.id""")
    fun hiddenCandidates(owner: String, window: String?): kotlinx.coroutines.flow.Flow<List<MessageNodeEntity>>

    @androidx.room.RawQuery(observedEntities = [MessageNodeEntity::class, me.rerere.rikkahub.data.db.entity.ConversationEntity::class])
    fun observeActivityClocks(query: androidx.sqlite.db.SupportSQLiteQuery): kotlinx.coroutines.flow.Flow<List<me.rerere.rikkahub.data.archive.ChatMessageTime>>

    @androidx.room.RawQuery
    suspend fun linkedClocks(query: androidx.sqlite.db.SupportSQLiteQuery): List<LinkedMessageTime>

    @Query("SELECT * FROM message_node WHERE conversation_id = :conversationId AND id = :nodeId")
    fun observeBranchTopic(conversationId: String, nodeId: String): kotlinx.coroutines.flow.Flow<MessageNodeEntity?>

    // 使用与 messages 相同的 JSON 编码，保守保留所有分支中出现的 URL。
    @Query("SELECT EXISTS(SELECT 1 FROM message_node WHERE instr(messages, :encodedFileUrl) > 0)")
    suspend fun hasFileReference(encodedFileUrl: String): Boolean

    @Query("SELECT * FROM message_node WHERE conversation_id = :conversationId ORDER BY node_index ASC")
    suspend fun getNodesOfConversation(conversationId: String): List<MessageNodeEntity>

    @Query(
        "SELECT * FROM message_node WHERE conversation_id = :conversationId " +
            "ORDER BY node_index ASC LIMIT :limit OFFSET :offset"
    )
    suspend fun getNodesOfConversationPaged(
        conversationId: String,
        limit: Int,
        offset: Int
    ): List<MessageNodeEntity>

    @Query("""
        SELECT * FROM message_node
        WHERE conversation_id = :conversationId
        ORDER BY node_index DESC, id DESC LIMIT $TIMELINE_PAGE_SIZE
    """)
    suspend fun getLatestTimelineNodes(conversationId: String): List<MessageNodeEntity>

    // Resolve the visible node by ID so an intervening save can renumber the conversation.
    @Query("""
        SELECT n.* FROM message_node AS anchor
        JOIN message_node AS n ON n.conversation_id = anchor.conversation_id
        WHERE anchor.id = :beforeNodeId AND anchor.conversation_id = :conversationId
          AND n.node_index <= anchor.node_index
          AND (n.node_index < anchor.node_index OR n.id < anchor.id)
        ORDER BY n.node_index DESC, n.id DESC LIMIT $TIMELINE_PAGE_SIZE
    """)
    suspend fun getOlderTimelineNodes(conversationId: String, beforeNodeId: String): List<MessageNodeEntity>

    @Query("SELECT id FROM message_node WHERE id IN (:ids) AND conversation_id != :windowId")
    suspend fun nodesOutsideWindow(ids: List<String>, windowId: String): List<String>

    @Query("""SELECT * FROM message_node WHERE conversation_id = :id ORDER BY node_index, id""")
    fun readerPages(id: String): androidx.paging.PagingSource<Int, MessageNodeEntity>

    @Query("""SELECT COUNT(*) FROM message_node n JOIN message_node anchor
        ON anchor.id = :node AND anchor.conversation_id = :window AND n.conversation_id = anchor.conversation_id
        WHERE n.node_index < anchor.node_index OR (n.node_index = anchor.node_index AND n.id < anchor.id)""")
    suspend fun readerOffset(window: String, node: String): Int

    @androidx.room.RawQuery(observedEntities = [MessageNodeEntity::class, me.rerere.rikkahub.data.db.entity.ConversationEntity::class])
    fun importedReaderPages(query: androidx.sqlite.db.SupportSQLiteQuery): androidx.paging.PagingSource<Int, MessageNodeEntity>

    @androidx.room.RawQuery
    suspend fun importedReaderRows(query: androidx.sqlite.db.SupportSQLiteQuery): List<MessageNodeEntity>

    @androidx.room.RawQuery
    suspend fun importedReaderCount(query: androidx.sqlite.db.SupportSQLiteQuery): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(nodes: List<MessageNodeEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(node: MessageNodeEntity)

    @Update
    suspend fun update(node: MessageNodeEntity)

    @Query("DELETE FROM message_node WHERE conversation_id = :conversationId")
    suspend fun deleteByConversation(conversationId: String)

    @Query("DELETE FROM message_node WHERE id = :nodeId")
    suspend fun deleteById(nodeId: String)

    // 消息节点数（重新生成的分支不另算）
    @Query("SELECT COUNT(*) FROM message_node")
    suspend fun countAll(): Int
}

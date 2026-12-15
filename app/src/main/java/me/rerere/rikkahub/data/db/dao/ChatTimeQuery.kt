package me.rerere.rikkahub.data.db.dao

import androidx.sqlite.db.SimpleSQLiteQuery

// Keep JSON bodies inside SQLite. Both formats exist in restored databases.
private const val NODE_MESSAGES = """CASE json_type(n.messages) WHEN 'array' THEN n.messages
    ELSE json_extract(n.messages, '$.messages') END"""

private const val CLOCK_FIELDS = """
    CASE WHEN a.value IS NULL THEN 'exact' ELSE COALESCE(json_extract(a.value,'$.sourceTimePrecision'),'unknown') END AS precision,
    CASE WHEN a.value IS NULL THEN json_extract(m.value,'$.createdAt') ELSE json_extract(a.value,'$.sourceTime') END AS original,
    CASE WHEN a.value IS NULL THEN CAST(ROUND((julianday(json_extract(m.value,'$.createdAt'),'utc')-2440587.5)*86400000) AS INTEGER)
         ELSE json_extract(a.value,'$.sourceTimeEpochMillis') END AS epochMillis
"""

private const val CLOCK_JOIN = """JOIN json_each($NODE_MESSAGES) m
    LEFT JOIN json_each(m.value,'$.annotations') a ON json_extract(a.value,'$.type')='archive_origin'"""

internal const val CHAT_ACTIVITY_CLOCKS = """SELECT $CLOCK_FIELDS FROM message_node n
    JOIN conversationentity c ON c.id=n.conversation_id
    $CLOCK_JOIN
    WHERE m.key=n.select_index AND json_extract(m.value,'$.role') IN ('user','assistant')
      AND NOT EXISTS (SELECT 1 FROM json_each(m.value,'$.annotations') life
                      WHERE json_extract(life.value,'$.type')='message_lifecycle')
    GROUP BY c.assistant_id, json_extract(a.value,'$.source'), json_extract(a.value,'$.sourceConversationId'),
             COALESCE(json_extract(a.value,'$.sourceMessageId'),json_extract(m.value,'$.id'),n.id)"""

data class LinkedMessageTime(val messageId: String,
    @androidx.room.Embedded val clock: me.rerere.rikkahub.data.archive.ChatMessageTime)

internal fun linkedClockQuery(window: String, ownerIds: Set<String>, messageIds: Set<String>): SimpleSQLiteQuery {
    fun marks(size: Int) = List(size) { "?" }.joinToString()
    return SimpleSQLiteQuery("""SELECT json_extract(m.value,'$.id') AS messageId, $CLOCK_FIELDS
        FROM message_node n JOIN conversationentity c ON c.id=n.conversation_id
        $CLOCK_JOIN WHERE n.conversation_id=? AND c.assistant_id IN (${marks(ownerIds.size)})
        AND json_extract(m.value,'$.id') IN (${marks(messageIds.size)})""",
        (listOf(window) + ownerIds + messageIds).toTypedArray())
}

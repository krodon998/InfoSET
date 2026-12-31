package me.rerere.rikkahub.data.db.dao

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.rikkahub.data.db.entity.MailboxLetterEntity

/**
 * 未抵达信件的安全投影。查询层严格只携带标识与抵达时间，避免正文提前进入界面层。
 */
data class UpcomingLetterProjection(
    val id: String,
    @ColumnInfo("unlock_at") val unlockAt: Long,
)

data class ReadyLetterProjection(
    val id: String,
    @ColumnInfo("written_at") val writtenAt: Long,
    @ColumnInfo("unlock_at") val unlockAt: Long,
)

data class ArchivedLetterProjection(
    val id: String,
    @ColumnInfo("written_at") val writtenAt: Long,
    val title: String,
    val summary: String?,
    @ColumnInfo("unlock_at") val unlockAt: Long,
    @ColumnInfo("opened_at") val openedAt: Long,
)

/** Safe mailbox status metadata; no sealed title, body, summary or signature is selected. */
data class ActorMailboxStatus(
    val id: String,
    @ColumnInfo("unlock_at") val unlockAt: Long,
    @ColumnInfo("opened_at") val openedAt: Long?,
    @ColumnInfo("written_at") val writtenAt: Long?,
)

data class LetterReferenceAvailability(
    val id: String,
    @ColumnInfo("unlock_at") val unlockAt: Long,
)

@kotlinx.serialization.Serializable
data class HistoricalLetterMetadata(val title: String, val writtenAt: Long, val unlockAt: Long, val sourceRef: String?)

data class ImportedLetterLocation(val id: String, val sourceRef: String?)

data class SentHeading(val id: String, val title: String)

data class SentLetterCard(val id: String, val title: String, @ColumnInfo("written_at") val writtenAt: Long)

/** This projection must never fetch a title, body, signature or raw source metadata. */
data class ChatLetterHeader(
    val source: String,
    @ColumnInfo("unlock_at") val unlockAt: Long,
    @ColumnInfo("opened_at") val openedAt: Long?,
    val sender: String?,
    val recipient: String?,
)

data class ChatLetterRead(
    val status: String,
    val id: String,
    val unlockAt: Long? = null,
    val letter: MailboxLetterEntity? = null,
    val received: Boolean = false,
)

@Dao
interface MailboxLetterDAO {
    @Query("""SELECT source, unlock_at, opened_at,
        CASE WHEN json_valid(source_ref) THEN json_extract(source_ref,'$.senderId') END AS sender,
        CASE WHEN json_valid(source_ref) THEN json_extract(source_ref,'$.recipientId') END AS recipient
        FROM mailbox_letters WHERE id = :id LIMIT 1""")
    suspend fun chatLetterHeader(id: String): ChatLetterHeader?

    @Query("""SELECT state FROM object_source_state WHERE source_app_id = 'infoset.mailbox'
        AND source_object_type = 'letter' AND source_object_id = :id LIMIT 1""")
    suspend fun chatLetterBlock(id: String): String?

    @Query("""SELECT target_ref FROM source_object_registry WHERE object_id = :sourceId
        AND document_version > 0 AND state IN ('IMPORTED','MOVED') AND conflict_state IS NULL
        AND target_kind = 'mailbox' AND target_ref LIKE 'infoset.mailbox/letter/%' LIMIT 1""")
    suspend fun importedLetterTarget(sourceId: String): String?

    /** One transaction for identity, ownership, time and body. Only a real recipient may break a seal. */
    @Transaction
    suspend fun readChatLetter(
        requested: String, actor: String, now: Long, shares: Set<String>, hidden: Set<String>,
    ): ChatLetterRead {
        val prefix = "source-mailbox:"
        val full = "infoset.mailbox/letter/"
        val sourceId = requested.removePrefix(prefix)
        val alias = prefix + sourceId
        // Only accept a shortened UUID when the exact prefixed pointer is present in this chat.
        // Never reinterpret an existing native ID as a different letter.
        var id = requested
        var header = chatLetterHeader(id)
        val bySource = header == null && alias in shares && sourceId.isNotBlank()
        if (bySource) {
            id = alias
            header = chatLetterHeader(id)
            if (header == null) {
                val target = importedLetterTarget(sourceId)
                if (target != null && target.startsWith(full)) {
                    id = target.removePrefix(full)
                    header = chatLetterHeader(id)
                    if (header != null && header.source !in setOf("historical_letter", "import")) {
                        return ChatLetterRead("permission_denied", requested)
                    }
                }
            }
        }
        val keys = if (bySource) setOf(requested, alias, id) else setOf(id)
        for (key in keys) {
            if (key in hidden) return ChatLetterRead("removed", requested)
            val block = chatLetterBlock(key)
            if (block != null) return ChatLetterRead(if (block == "DELETED") "deleted" else "unrestored", requested)
        }
        val row = header ?: return ChatLetterRead("not_found", requested)
        val received = row.source == "user_sent"
        when (row.source) {
            "mailbox_draft" -> return ChatLetterRead("permission_denied", requested)
            "user_sent" -> if (actor == "user:self" || getRecipientAvailability(id, actor) == null)
                return ChatLetterRead("wrong_recipient", requested)
            "assistant_sent" -> if (row.sender != actor || (row.recipient != null && row.recipient != "user:self"))
                return ChatLetterRead("permission_denied", requested)
            else -> {
                // Imported/legacy letters live in the user's archive. They need an explicit
                // reference in the current chat, even when already opened by the user.
                if ((!bySource && id !in shares) ||
                    (row.sender != null && row.sender != actor) ||
                    (row.recipient != null && row.recipient != "user:self")
                ) return ChatLetterRead("permission_denied", requested)
            }
        }
        if (row.unlockAt > now) return ChatLetterRead("sealed", requested, row.unlockAt)
        if (!received && row.openedAt == null) return ChatLetterRead("unopened", requested)
        if (row.openedAt != null && row.openedAt !in row.unlockAt..now)
            return ChatLetterRead("invalid_open_state", requested)
        val letter = (if (received) open(id, now, actor) else getOpened(id, now))
            ?: return ChatLetterRead("permission_denied", requested)
        return ChatLetterRead("opened", id, row.unlockAt, letter, received)
    }

    @Query("SELECT id, title FROM mailbox_letters WHERE source = 'user_sent' ORDER BY written_at DESC")
    fun observeManagementSent(): Flow<List<SentHeading>>

    @Query("""SELECT id, source_ref AS sourceRef FROM mailbox_letters WHERE source = 'historical_letter'
        AND CASE WHEN json_valid(source_ref) THEN json_extract(source_ref, '$.collection') END = :collection""")
    suspend fun historicalLocations(collection: String): List<ImportedLetterLocation>

    @Query("""SELECT EXISTS(SELECT 1 FROM mailbox_letters WHERE id = :id AND source = 'historical_letter'
        AND CAST(body AS BLOB) = :bytes)""")
    suspend fun matchesRawLetter(id: String, bytes: ByteArray): Boolean

    @Query("""SELECT EXISTS(SELECT 1 FROM mailbox_letters WHERE id = :id AND source = 'import'
        AND CASE WHEN json_valid(source_ref) THEN json_extract(source_ref,'$.sourceObjectId') = :objectId
          AND json_extract(source_ref,'$.contentHash') = :hash AND json_extract(source_ref,'$.documentVersion') = :version END)""")
    suspend fun matchesManualLetter(id: String, objectId: String, hash: String, version: Int): Boolean

    @Query("""SELECT EXISTS(SELECT 1 FROM mailbox_letters WHERE id = :id OR
        (source = :source AND unlock_at = :unlockAt AND :hash IS NOT NULL AND
         CASE WHEN json_valid(source_ref) THEN json_extract(source_ref,'$.contentHash') END = :hash))""")
    suspend fun hasImported(id: String, source: String, unlockAt: Long, hash: String?): Boolean

    /** ZIP imports before path-independent IDs still carry the raw-byte hash in the locator. */
    @Query("""SELECT EXISTS(SELECT 1 FROM mailbox_letters
        WHERE source = 'monthly_life_letters' AND unlock_at = :unlockAt
        AND CASE WHEN json_valid(source_ref) THEN json_extract(source_ref,'$.contentHash') END = :hash)""")
    suspend fun hasMonthlyVersion(unlockAt: Long, hash: String): Boolean

    /** Fail closed if a historical locator survived a corrupt restore with different body bytes. */
    @Query("""SELECT EXISTS(SELECT 1 FROM mailbox_letters
        WHERE source = 'monthly_life_letters' AND unlock_at = :unlockAt AND body = :body
        AND CASE WHEN json_valid(source_ref) THEN json_extract(source_ref,'$.contentHash') END = :hash)""")
    suspend fun matchesMonthlyBody(unlockAt: Long, hash: String, body: String): Boolean

    /** Compatibility entry for callers of MonthlyLifeLettersImporter(dao). The app and
     * GitHub tool use HistoricalImportService for their encrypted rollback receipts. */
    @Transaction
    suspend fun insertMonthlyArchive(letters: List<MailboxLetterEntity>): Int {
        if (letters.isEmpty()) return 0
        require(letters.size == 12)
        var added = 0
        for (letter in letters) {
            require(letter.source == "monthly_life_letters" && letter.openedAt == null)
            val hash = Json.parseToJsonElement(requireNotNull(letter.sourceRef)).jsonObject
                .getValue("contentHash").jsonPrimitive.content
            if (!hasMonthlyVersion(letter.unlockAt, hash)) {
                insert(letter)
                added++
            }
        }
        return added
    }

    @Query("""SELECT EXISTS(SELECT 1 FROM mailbox_letters WHERE id = :id AND opened_at IS NULL
        AND source = 'monthly_life_letters' AND unlock_at = :unlockAt AND written_at = :writtenAt
        AND source_ref IS :ref AND title = :title AND summary IS :summary AND body = :body
        AND salutation IS NULL AND signature IS NULL)""")
    suspend fun canRollbackMonthly(id: String, unlockAt: Long, writtenAt: Long, ref: String?,
                                   title: String, summary: String?, body: String): Boolean

    @Query("""SELECT EXISTS(SELECT 1 FROM mailbox_letters WHERE id = :id AND title = :title AND
        body = :body AND written_at = :written AND unlock_at = :unlock AND signature IS :signature AND
        salutation IS :salutation AND summary IS :summary AND source = 'historical_letter' AND
        CASE WHEN json_valid(source_ref) THEN json_extract(source_ref,'$.author') END = :author)""")
    suspend fun matchesHistorical(id: String, title: String, body: String, written: Long, unlock: Long,
        signature: String?, salutation: String?, summary: String?, author: String): Boolean

    @Query("""SELECT EXISTS(SELECT 1 FROM mailbox_letters WHERE id = :id AND opened_at IS NULL AND
        title = :title AND summary IS :summary AND salutation IS :salutation AND body = :body AND
        signature IS :signature AND unlock_at = :unlockAt AND written_at = :writtenAt AND
        source = :source AND source_ref IS :ref)""")
    suspend fun unchangedSealed(id: String, title: String, summary: String?, salutation: String?,
        body: String, signature: String?, unlockAt: Long, writtenAt: Long, source: String, ref: String?): Boolean

    // Compare inside SQLite. An unopened letter's body never leaves this DAO.
    @Query("""DELETE FROM mailbox_letters WHERE id = :id AND opened_at IS NULL AND
        title = :title AND summary IS :summary AND salutation IS :salutation AND body = :body AND
        signature IS :signature AND unlock_at = :unlockAt AND written_at = :writtenAt AND
        source = :source AND source_ref IS :ref""")
    suspend fun removeUnchangedImport(id: String, title: String, summary: String?, salutation: String?,
        body: String, signature: String?, unlockAt: Long, writtenAt: Long, source: String, ref: String?): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(letter: MailboxLetterEntity)

    /**
     * Append-only imports use IGNORE so importing the same archive again is idempotent.
     * A changed source file receives a different content-addressed id and is appended.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(letter: MailboxLetterEntity): Long

    @Query(
        "SELECT id, unlock_at FROM mailbox_letters " +
            "WHERE source NOT IN ('user_sent','mailbox_draft') AND opened_at IS NULL AND unlock_at > :now ORDER BY unlock_at, id"
    )
    fun observeUpcoming(now: Long): Flow<List<UpcomingLetterProjection>>

    @Query(
        "SELECT id, written_at, unlock_at FROM mailbox_letters " +
            "WHERE source NOT IN ('user_sent','mailbox_draft') AND opened_at IS NULL AND unlock_at <= :now ORDER BY unlock_at, id"
    )
    fun observeReady(now: Long): Flow<List<ReadyLetterProjection>>

    /** Scheduler-safe projection: unread incoming letters expose only stable id + unlock time. */
    @Query(
        "SELECT id, unlock_at FROM mailbox_letters " +
            "WHERE source NOT IN ('user_sent','mailbox_draft') AND opened_at IS NULL ORDER BY unlock_at, id"
    )
    suspend fun getUnopenedReceived(): List<UpcomingLetterProjection>

    @Query(
        "SELECT id, title, summary, written_at, unlock_at, opened_at FROM mailbox_letters " +
            "WHERE source NOT IN ('user_sent','mailbox_draft') AND opened_at >= unlock_at AND opened_at <= :now ORDER BY opened_at DESC"
    )
    fun observeArchived(now: Long = System.currentTimeMillis()): Flow<List<ArchivedLetterProjection>>

    @Query("""SELECT * FROM mailbox_letters
        WHERE id = :id AND ((source NOT IN ('user_sent','mailbox_draft') AND :recipientId = 'user:self') OR
        (source = 'user_sent' AND (source_ref = :recipientId OR
         CASE WHEN json_valid(source_ref) THEN json_extract(source_ref,'$.recipientId') END = :recipientId)
         AND :recipientId != 'user:self')) AND opened_at >= unlock_at AND opened_at <= :now LIMIT 1""")
    suspend fun getOpened(id: String, now: Long, recipientId: String = "user:self"): MailboxLetterEntity?

    @Query("""SELECT id, unlock_at FROM mailbox_letters WHERE id > :after AND (
        (:box = 'sent' AND source = 'assistant_sent' AND
            CASE WHEN json_valid(source_ref) THEN json_extract(source_ref,'$.senderId') END = :actor)
        OR (source = 'user_sent' AND (source_ref = :actor OR
            CASE WHEN json_valid(source_ref) THEN json_extract(source_ref,'$.recipientId') END = :actor) AND (:box = 'inbox'
            OR (:box = 'ready' AND unlock_at <= :now AND opened_at IS NULL)
            OR (:box = 'opened' AND opened_at >= unlock_at AND opened_at <= :now)))
        ) ORDER BY id LIMIT :limit""")
    suspend fun queryActorMailbox(actor: String, box: String, now: Long, after: String, limit: Int): List<UpcomingLetterProjection>

    @Query("""SELECT id, unlock_at, opened_at,
        CASE WHEN source = 'assistant_sent' OR (opened_at >= unlock_at AND opened_at <= :now)
            THEN written_at END AS written_at FROM mailbox_letters
        WHERE id > :after AND unlock_at >= :from AND unlock_at <= :to AND (
        (source = 'assistant_sent' AND
            CASE WHEN json_valid(source_ref) THEN json_extract(source_ref,'$.senderId') END = :actor AND
            (:box = 'sent' OR (:box = 'sent_upcoming' AND unlock_at > :now AND opened_at IS NULL)
             OR (:box = 'sent_ready' AND unlock_at <= :now AND opened_at IS NULL)
             OR (:box = 'sent_opened' AND opened_at >= unlock_at AND opened_at <= :now)) AND
            (:query = '' OR instr(lower(id), lower(:query)) > 0))
        OR (source = 'user_sent' AND (source_ref = :actor OR
            CASE WHEN json_valid(source_ref) THEN json_extract(source_ref,'$.recipientId') END = :actor) AND
            (:box = 'inbox' OR (:box = 'upcoming' AND unlock_at > :now AND opened_at IS NULL)
             OR (:box = 'ready' AND unlock_at <= :now AND opened_at IS NULL)
             OR (:box = 'opened' AND opened_at >= unlock_at AND opened_at <= :now)) AND
            (:query = '' OR instr(lower(id), lower(:query)) > 0 OR
              (opened_at >= unlock_at AND opened_at <= :now AND
                (instr(lower(title), lower(:query)) > 0 OR instr(lower(body), lower(:query)) > 0))))
        ) ORDER BY id LIMIT :limit""")
    suspend fun queryActorMailboxStatus(actor: String, box: String, now: Long, after: String, limit: Int,
        query: String, from: Long, to: Long): List<ActorMailboxStatus>

    @Query("""SELECT * FROM mailbox_letters WHERE id IN (:ids) AND source = 'user_sent' AND
        (source_ref = :actor OR CASE WHEN json_valid(source_ref) THEN json_extract(source_ref,'$.recipientId') END = :actor)
        AND opened_at >= unlock_at AND opened_at <= :now""")
    suspend fun openedForExport(ids: List<String>, actor: String, now: Long): List<MailboxLetterEntity>

    @Query("""SELECT title, written_at AS writtenAt, unlock_at AS unlockAt, source_ref AS sourceRef
        FROM mailbox_letters WHERE id = :id AND source = :source AND source NOT IN ('user_sent','mailbox_draft','assistant_sent')""")
    suspend fun historicalMetadata(id: String, source: String): HistoricalLetterMetadata?

    @Query("""UPDATE mailbox_letters SET title = :title, written_at = :written, unlock_at = :unlock, source_ref = :ref
        WHERE id = :id AND source = :source AND source NOT IN ('user_sent','mailbox_draft','assistant_sent') AND (opened_at IS NULL OR opened_at >= :unlock)""")
    suspend fun replaceHistoricalMetadata(id: String, source: String, title: String, written: Long, unlock: Long, ref: String?): Int

    /** Safe resolver projection: locked letter text never crosses the DAO boundary. */
    @Query("SELECT id, unlock_at FROM mailbox_letters WHERE id = :id AND source NOT IN ('user_sent','mailbox_draft') LIMIT 1")
    suspend fun getReferenceAvailability(id: String): LetterReferenceAvailability?

    /** Safe projection for a future letter addressed to one assistant. No body crosses this query. */
    @Query("""SELECT id, unlock_at FROM mailbox_letters
        WHERE id = :id AND source = 'user_sent' AND
        (source_ref = :recipientId OR CASE WHEN json_valid(source_ref) THEN
         json_extract(source_ref,'$.recipientId') END = :recipientId) LIMIT 1""")
    suspend fun getRecipientAvailability(id: String, recipientId: String): LetterReferenceAvailability?

    @Query("""UPDATE mailbox_letters SET opened_at = :openedAt
        WHERE id = :id AND ((source NOT IN ('user_sent','mailbox_draft') AND :recipientId = 'user:self') OR
        (source = 'user_sent' AND (source_ref = :recipientId OR
         CASE WHEN json_valid(source_ref) THEN json_extract(source_ref,'$.recipientId') END = :recipientId)
         AND :recipientId != 'user:self')) AND opened_at IS NULL AND unlock_at <= :openedAt""")
    suspend fun markOpened(id: String, openedAt: Long, recipientId: String): Int

    @Transaction
    suspend fun open(id: String, now: Long, recipientId: String = "user:self"): MailboxLetterEntity? {
        markOpened(id, now, recipientId)
        return getOpened(id, now, recipientId)
    }

    @Query("SELECT id, unlock_at FROM mailbox_letters WHERE source = 'user_sent' ORDER BY written_at DESC, id")
    fun observeSentByUser(): Flow<List<UpcomingLetterProjection>>

    @Query("""SELECT id, unlock_at FROM mailbox_letters
        WHERE source = 'user_sent' AND
        (source_ref = :recipientId OR CASE WHEN json_valid(source_ref) THEN
         json_extract(source_ref,'$.recipientId') END = :recipientId)
        ORDER BY written_at DESC, id""")
    fun observeSentByUserTo(recipientId: String): Flow<List<UpcomingLetterProjection>>

    @Query("""SELECT id, title, written_at FROM mailbox_letters
        WHERE source = 'user_sent' AND
        (source_ref = :recipientId OR CASE WHEN json_valid(source_ref) THEN
         json_extract(source_ref,'$.recipientId') END = :recipientId)
        ORDER BY written_at DESC, id""")
    fun observeSentCardsTo(recipientId: String): Flow<List<SentLetterCard>>

    @Query("""SELECT * FROM mailbox_letters WHERE source = 'user_sent' AND id = :id AND
        (:recipientId IS NULL OR source_ref = :recipientId OR
         CASE WHEN json_valid(source_ref) THEN json_extract(source_ref,'$.recipientId') END = :recipientId)""")
    suspend fun getSentByUser(id: String, recipientId: String? = null): MailboxLetterEntity?

    @Query("""SELECT * FROM mailbox_letters WHERE source = 'mailbox_draft' AND
        CASE WHEN json_valid(source_ref) THEN json_extract(source_ref,'$.mailboxEnvelope.authorId') END = :authorId AND
        (:recipientId IS NULL OR CASE WHEN json_valid(source_ref) THEN
            json_extract(source_ref,'$.mailboxEnvelope.recipientId') END = :recipientId) AND
        (:includeArchived OR CASE WHEN json_valid(source_ref) THEN
            json_extract(source_ref,'$.mailboxEnvelope.archivedAt') END IS NULL)
        ORDER BY CASE WHEN json_valid(source_ref) THEN
            json_extract(source_ref,'$.mailboxEnvelope.updatedAt') END DESC, id""")
    fun observeDrafts(authorId: String, recipientId: String? = null, includeArchived: Boolean = false):
        Flow<List<MailboxLetterEntity>>

    @Query("""SELECT * FROM mailbox_letters WHERE source = 'mailbox_draft' AND
        CASE WHEN json_valid(source_ref) THEN json_extract(source_ref,'$.mailboxEnvelope.authorId') END = :authorId AND
        (:includeArchived OR CASE WHEN json_valid(source_ref) THEN
            json_extract(source_ref,'$.mailboxEnvelope.archivedAt') END IS NULL)
        ORDER BY CASE WHEN json_valid(source_ref) THEN
            json_extract(source_ref,'$.mailboxEnvelope.updatedAt') END DESC, id""")
    suspend fun listDrafts(authorId: String, includeArchived: Boolean = false): List<MailboxLetterEntity>

    @Query("""SELECT * FROM mailbox_letters WHERE id = :id AND source = 'mailbox_draft' AND
        CASE WHEN json_valid(source_ref) THEN json_extract(source_ref,'$.mailboxEnvelope.authorId') END = :authorId
        LIMIT 1""")
    suspend fun getDraftOwned(id: String, authorId: String): MailboxLetterEntity?

    @Query("""DELETE FROM mailbox_letters WHERE id = :id AND source = 'mailbox_draft' AND
        CASE WHEN json_valid(source_ref) THEN json_extract(source_ref,'$.mailboxEnvelope.authorId') END = :authorId""")
    suspend fun purgeOwnedDraft(id: String, authorId: String): Int

    // Source registry is an actor-scoped projection; even sent/locked bodies never leave SQL.
    @Query("""SELECT source_ref FROM mailbox_letters WHERE source_ref IS NOT NULL AND
        source IN ('mailbox_draft','assistant_sent','user_sent') AND
        CASE WHEN json_valid(source_ref) THEN json_extract(source_ref,'$.mailboxEnvelope.authorId') END = :actor""")
    suspend fun listOwnedSourceRefs(actor: String): List<String>

    @Query("SELECT * FROM mailbox_letters WHERE id = :id LIMIT 1")
    suspend fun getLetter(id: String): MailboxLetterEntity?

    @Update
    suspend fun update(letter: MailboxLetterEntity): Int

    suspend fun sendFromUser(
        body: String,
        unlockAt: Long,
        recipientId: String,
        now: Long = System.currentTimeMillis(),
        title: String = "未来信",
    ) {
        require(body.isNotBlank() && unlockAt > now && recipientId.isNotBlank() && recipientId != "user:self")
        insert(MailboxLetterEntity(
            id = java.util.UUID.randomUUID().toString(), title = title.ifBlank { "未来信" }, summary = null,
            salutation = null, body = body, signature = null, unlockAt = unlockAt,
            writtenAt = now, openedAt = null, source = "user_sent", sourceRef = recipientId,
        ))
    }
}

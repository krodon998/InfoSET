package me.rerere.rikkahub.data.db.dao

import androidx.room.Dao
import me.rerere.rikkahub.data.db.entity.AireEventRule
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow
import me.rerere.rikkahub.data.db.entity.AireInboxEventEntity
import me.rerere.rikkahub.data.db.entity.ReadingAnnotationEntity
import me.rerere.rikkahub.data.db.entity.ReadingCommentEntity
import me.rerere.rikkahub.data.db.entity.SharedStateEventEntity
import me.rerere.rikkahub.data.db.entity.SharedStateKinds

@Dao
interface SharedStateDAO {
    @androidx.room.Upsert
    suspend fun setEventRule(rule: AireEventRule)

    @Query("SELECT * FROM aire_event_rule WHERE recipient=:recipient")
    fun observeEventRules(recipient: String): Flow<List<AireEventRule>>

    @Query("SELECT * FROM aire_event_rule WHERE recipient=:recipient")
    suspend fun eventRules(recipient: String): List<AireEventRule>

    @Query("SELECT * FROM aire_event_inbox WHERE recipient_ref=:recipient ORDER BY occurred_at DESC,event_id DESC LIMIT :limit")
    fun observeEvents(recipient: String, limit: Int): Flow<List<AireInboxEventEntity>>

    @Query("""
        SELECT e.* FROM aire_event_inbox e
        WHERE recipient_ref=:recipient AND actor_ref='user:self'
          AND status IN ('PENDING','DELIVERED') AND type NOT LIKE 'now.state.%'
          AND NOT EXISTS (SELECT 1 FROM aire_event_rule r WHERE r.recipient=e.recipient_ref
              AND r.scope IN (e.source_app,e.type) AND r.mode IN ('OFF','MUTE'))
        ORDER BY CASE WHEN source_app IN ('diary','mailbox','calendar') OR type IN
           ('now.comment.created','now.reply.created','now.mention.created','now.post.mentioned','reading.comment.created') THEN 0 ELSE 1 END,
           occurred_at,event_id LIMIT 100
    """)
    suspend fun waitingEvents(recipient: String): List<AireInboxEventEntity>

    @Query("""SELECT COUNT(*) FROM aire_event_inbox e
        WHERE recipient_ref=:recipient AND actor_ref='user:self'
          AND status IN ('PENDING','DELIVERED') AND type NOT LIKE 'now.state.%'
          AND NOT EXISTS (SELECT 1 FROM aire_event_rule r WHERE r.recipient=e.recipient_ref
              AND r.scope IN (e.source_app,e.type) AND r.mode IN ('OFF','MUTE'))""")
    suspend fun waitingEventCount(recipient: String): Int

    @Query("""SELECT COUNT(*) FROM aire_event_inbox e WHERE recipient_ref=:recipient AND actor_ref='user:self'
          AND (:source IS NULL OR source_app=:source) AND (:state IS NULL OR status=:state)
          AND (:batch IS NULL OR batch_id=:batch) AND (:kind IS NULL OR type=:kind)
          AND NOT EXISTS (SELECT 1 FROM aire_event_rule r WHERE r.recipient=e.recipient_ref
              AND r.scope IN (e.source_app,e.type) AND r.mode='OFF')""")
    suspend fun eventTotal(recipient: String, source: String?, state: String?, batch: String?, kind: String?): Int

    @Query("""
        SELECT * FROM aire_event_inbox WHERE recipient_ref=:recipient AND actor_ref='user:self'
          AND (occurred_at < :at OR (occurred_at = :at AND event_id < :after))
          AND (:source IS NULL OR source_app=:source) AND (:state IS NULL OR status=:state)
          AND (:batch IS NULL OR batch_id=:batch) AND (:kind IS NULL OR type=:kind)
          AND NOT EXISTS (SELECT 1 FROM aire_event_rule r WHERE r.recipient=aire_event_inbox.recipient_ref
              AND r.scope IN (aire_event_inbox.source_app,aire_event_inbox.type) AND r.mode='OFF')
        ORDER BY occurred_at DESC,event_id DESC LIMIT :limit
    """)
    suspend fun eventPage(recipient: String, at: Long, after: String, source: String?, state: String?,
                          batch: String?, kind: String?, limit: Int): List<AireInboxEventEntity>

    @Query("UPDATE aire_event_inbox SET status=:next, receipt_id=:receipt, acknowledged_at=:now WHERE recipient_ref=:recipient AND event_id=:id AND batch_id=:batch AND status IN ('DELIVERED','ACKNOWLEDGED') AND status!=:next")
    suspend fun markEvent(recipient: String, id: String, batch: String, next: String, receipt: String, now: Long): Int

    @Query("""SELECT substr(coalesce(p.body,''),1,160) FROM dynamic_post p
        WHERE p.id=:id AND p.author_id='user:self' AND p.status='PUBLISHED' AND p.deleted_at IS NULL
          AND NOT EXISTS (SELECT 1 FROM object_source_state m WHERE m.source_object_id=p.id
              AND m.source_app_id='infoset.now' AND m.source_object_type='post')""")
    suspend fun eventPost(id: String): String?

    @Query("""SELECT substr(i.value,1,160) FROM dynamic_post_interaction i JOIN dynamic_post p ON p.id=i.post_id
        WHERE i.id=:id AND p.id=:post AND i.actor_id='user:self' AND i.deleted_at IS NULL
          AND i.type IN ('COMMENT','REPLY','REACTION') AND p.status='PUBLISHED' AND p.deleted_at IS NULL
          AND NOT EXISTS (SELECT 1 FROM object_source_state m WHERE m.source_object_id=p.id
              AND m.source_app_id='infoset.now' AND m.source_object_type='post')""")
    suspend fun eventComment(id: String, post: String): String?

    @Query("""SELECT coalesce(p.body,'') FROM dynamic_post p WHERE p.id=:id AND p.author_id='user:self'
          AND p.status='PUBLISHED' AND p.deleted_at IS NULL
          AND NOT EXISTS (SELECT 1 FROM object_source_state m WHERE m.source_object_id=p.id
              AND m.source_app_id='infoset.now' AND m.source_object_type='post')""")
    suspend fun eventPostBody(id: String): String?

    @Query("""SELECT i.value FROM dynamic_post_interaction i JOIN dynamic_post p ON p.id=i.post_id
        WHERE i.id=:id AND p.id=:post AND i.actor_id=:actor AND i.deleted_at IS NULL
          AND i.type IN ('COMMENT','REPLY','REACTION') AND p.status='PUBLISHED' AND p.deleted_at IS NULL
          AND (:parent IS NULL OR (i.type='REPLY' AND i.parent_interaction_id=:parent))
          AND NOT EXISTS (SELECT 1 FROM object_source_state m WHERE m.source_object_id=p.id
              AND m.source_app_id='infoset.now' AND m.source_object_type='post')""")
    suspend fun eventInteractionBody(id: String, post: String, actor: String, parent: String?): String?

    @Query("SELECT substr(title,1,100) FROM calendar_event WHERE removedAt IS NULL AND id=:id AND owner='user:self'")
    suspend fun eventCalendar(id: String): String?

    @Query("SELECT * FROM calendar_event WHERE removedAt IS NULL AND id=:id AND owner='user:self'")
    suspend fun eventCalendarRecord(id: String): me.rerere.rikkahub.data.db.entity.CalendarEvent?

    // The UI trims unsaved draws to ten. The immutable event still names the exact source/version.
    @Query("""SELECT v.bytes FROM aire_event_inbox e JOIN source_document_version v
        ON e.interaction_ref='source/'||v.object_id AND e.revision=v.document_version
        WHERE e.event_id='draw:'||:id AND e.object_ref='infoset.lottery/draw/'||:id
          AND e.type='lottery.draw.created' AND e.status!='RETRACTED'
          AND v.document_version=:version AND v.object_id=:source""")
    suspend fun eventDraw(id: String, source: String, version: Long): ByteArray?

    @Query("""SELECT substr(title,1,160) FROM mailbox_letters WHERE id=:id AND opened_at=:openedAt
        AND source NOT IN ('user_sent','mailbox_draft')""")
    suspend fun eventLetterTitle(id: String, openedAt: Long): String?

    @Query("""SELECT substr(coalesce(nullif(a.note,''),a.quote),1,120) FROM reading_annotation a
        WHERE a.annotation_id=:id AND a.actor_id='user:self' AND a.reading_item_id=:item
          AND a.document_version=:version AND NOT EXISTS (
              SELECT 1 FROM reading_group_membership g WHERE g.reading_item_id=a.reading_item_id
              AND g.group_id='infoset:reading:removed:user:self')""")
    suspend fun eventNote(id: String, item: String, version: Long): String?

    @Query("""SELECT substr(c.body,1,120) FROM reading_comment c JOIN reading_annotation a ON a.annotation_id=c.annotation_id
        WHERE c.comment_id=:id AND c.actor_id='user:self' AND c.annotation_id=:note AND a.reading_item_id=:item
          AND NOT EXISTS (SELECT 1 FROM reading_group_membership g WHERE g.reading_item_id=a.reading_item_id
              AND g.group_id='infoset:reading:removed:user:self')""")
    suspend fun eventBookComment(id: String, note: String, item: String): String?

    @Query("""SELECT a.* FROM reading_annotation a
        JOIN reading_item i ON i.reading_item_id=a.reading_item_id
        JOIN source_document_version v ON v.object_id=i.source_object_id AND v.document_version=a.document_version
        WHERE a.annotation_id=:note AND a.reading_item_id=:item AND a.actor_id IN ('user:self',:recipient)
          AND NOT EXISTS (SELECT 1 FROM reading_group_membership g WHERE g.reading_item_id=a.reading_item_id
              AND g.group_id='infoset:reading:removed:user:self')""")
    suspend fun eventAnnotation(note: String, item: String, recipient: String): ReadingAnnotationEntity?

    @Query("""SELECT * FROM reading_comment WHERE annotation_id=:note AND comment_id=:id AND actor_id=:actor""")
    suspend fun eventThreadComment(note: String, id: String, actor: String): ReadingCommentEntity?

    @Insert
    suspend fun insert(event: SharedStateEventEntity)

    @Query(
        "SELECT * FROM shared_state_event WHERE actor_id = :actorId AND kind = :kind " +
            "AND started_at <= :now AND ended_at IS NULL AND expected_end_at > :now " +
            "ORDER BY started_at DESC, created_at DESC, id DESC LIMIT 1"
    )
    suspend fun getActive(actorId: String, kind: String, now: Long): SharedStateEventEntity?

    @Insert
    suspend fun enqueue(event: AireInboxEventEntity)

    @Query("SELECT * FROM aire_event_inbox WHERE event_id = :id")
    suspend fun notice(id: String): AireInboxEventEntity?

    @Query(
        "SELECT * FROM aire_event_inbox WHERE recipient_ref = :recipient AND source_app = 'now' " +
            "AND type LIKE 'now.state.%' ORDER BY occurred_at DESC"
    )
    fun observeNotices(recipient: String): Flow<List<AireInboxEventEntity>>

    @Query(
        "UPDATE aire_event_inbox SET status = 'RETRACTED' WHERE source_app = 'now' " +
            "AND type LIKE 'now.state.%' AND actor_ref = :actor AND status IN ('PENDING','DELIVERED') " +
            "AND NOT EXISTS (SELECT 1 FROM shared_state_event s WHERE s.id = aire_event_inbox.event_id " +
            "AND s.actor_id = :actor AND s.ended_at IS NULL AND s.expected_end_at > :now " +
            "AND s.visible_to_partner = 1 AND s.affects_context = 1)"
    )
    suspend fun retractUnavailable(actor: String, now: Long)

    @Query(
        "UPDATE aire_event_inbox SET status = 'DELIVERED', batch_id = :batch, delivered_at = :now " +
            "WHERE recipient_ref = :recipient AND event_id IN (:ids) AND status IN ('PENDING','DELIVERED') " +
            "AND (type NOT LIKE 'now.state.%' OR EXISTS (SELECT 1 FROM shared_state_event s WHERE s.id = aire_event_inbox.event_id " +
            "AND s.actor_id = aire_event_inbox.actor_ref AND s.started_at <= :now AND s.ended_at IS NULL " +
            "AND s.expected_end_at > :now AND s.visible_to_partner = 1 AND s.affects_context = 1))"
    )
    suspend fun delivered(recipient: String, ids: List<String>, batch: String, now: Long): Int

    @Query(
        "UPDATE aire_event_inbox SET status = 'ACKNOWLEDGED', receipt_id = :receipt, acknowledged_at = :now " +
            "WHERE recipient_ref = :recipient AND batch_id = :batch AND status = 'DELIVERED'"
    )
    suspend fun acknowledge(recipient: String, batch: String, receipt: String, now: Long): Int

    /** Resolve the newest value before checking permissions. A hidden replacement must shadow older rows. */
    @Transaction
    suspend fun currentFor(
        assistant: String,
        partner: String?,
        now: Long,
    ): List<Pair<SharedStateEventEntity, AireInboxEventEntity?>> {
        val result = mutableListOf<Pair<SharedStateEventEntity, AireInboxEventEntity?>>()
        if (partner != null) retractUnavailable(partner, now)
        for (kind in SharedStateKinds.ALL) {
            getActive(assistant, kind, now)?.takeIf { it.affectsContext }?.let { result.add(it to null) }
            if (partner == null) continue
            val row = getActive(partner, kind, now) ?: continue
            if (!row.visibleToPartner || !row.affectsContext) continue
            // Only still-current pre-v60 values can lack an envelope. Pin one time under this transaction.
            val event = notice(row.id) ?: AireInboxEventEntity.state(row, assistant).also { enqueue(it) }
            if (event.recipientRef == assistant && event.actorRef == partner && event.status != "RETRACTED") {
                result.add(row to event)
            }
        }
        return result
    }

    @Query(
        "SELECT * FROM shared_state_event WHERE actor_id = :actorId " +
            "ORDER BY started_at DESC, updated_at DESC LIMIT :limit"
    )
    fun observeHistory(actorId: String, limit: Int = 100): Flow<List<SharedStateEventEntity>>

    @Query("SELECT * FROM shared_state_event WHERE id = :id AND actor_id = :actorId LIMIT 1")
    suspend fun getOwned(actorId: String, id: String): SharedStateEventEntity?

    @Query("DELETE FROM shared_state_event WHERE id = :id AND actor_id = :actorId")
    suspend fun deleteOwned(actorId: String, id: String): Int

    @Query(
        "SELECT duration_ms FROM shared_state_event WHERE actor_id = :actorId " +
            "ORDER BY updated_at DESC LIMIT 1"
    )
    suspend fun getLastDurationMs(actorId: String): Long?

    @Query(
        "UPDATE shared_state_event SET ended_at = expected_end_at, updated_at = :now " +
            "WHERE actor_id = :actorId AND ended_at IS NULL AND expected_end_at <= :now"
    )
    suspend fun expireDue(actorId: String, now: Long): Int

    @Query(
        "UPDATE shared_state_event SET expected_end_at = :expectedEndAt, duration_ms = :durationMs, " +
            "updated_at = :updatedAt WHERE actor_id = :actorId AND ended_at IS NULL " +
            "AND expected_end_at > :updatedAt"
    )
    suspend fun retimeActive(
        actorId: String,
        expectedEndAt: Long,
        durationMs: Long,
        updatedAt: Long,
    ): Int

    @Query(
        "UPDATE shared_state_event SET ended_at = :endedAt, updated_at = :updatedAt " +
            "WHERE actor_id = :actorId AND kind = :kind AND ended_at IS NULL AND expected_end_at > :endedAt"
    )
    suspend fun endActiveKind(
        actorId: String,
        kind: String,
        endedAt: Long,
        updatedAt: Long,
    ): Int

    @Query(
        "UPDATE shared_state_event SET ended_at = :endedAt, updated_at = :updatedAt " +
            "WHERE actor_id = :actorId AND ended_at IS NULL AND expected_end_at > :endedAt"
    )
    suspend fun endAllActive(actorId: String, endedAt: Long, updatedAt: Long): Int

    @Transaction
    suspend fun applyEdits(events: List<SharedStateEventEntity>, recipient: String?) {
        val first = events.first()
        val actor = first.actorId
        val now = first.startedAt
        expireDue(actor, now)
        retimeActive(actor, first.expectedEndAt, first.durationMs, now)
        for (row in events) {
            val previous = if (recipient != null) getActive(actor, row.kind, now)?.let { notice(it.id) } else null
            endActiveKind(actor, row.kind, now, now)
            insert(row)
            if (recipient != null && row.visibleToPartner && row.affectsContext) {
                val folded = previous?.takeIf {
                    it.recipientRef == recipient && it.status == "PENDING" && now - it.occurredAt in 0..120_000L
                }?.changeCount ?: 0
                enqueue(AireInboxEventEntity.state(row, recipient, folded + 1))
            }
        }
        if (recipient != null) retractUnavailable(actor, now)
    }

    @Transaction
    suspend fun finish(actor: String, kind: String?, now: Long): Int {
        expireDue(actor, now)
        val count = if (kind == null) endAllActive(actor, now, now) else endActiveKind(actor, kind, now, now)
        retractUnavailable(actor, now)
        return count
    }

    @Transaction
    suspend fun removeState(actor: String, id: String, now: Long): Int {
        val count = deleteOwned(actor, id)
        retractUnavailable(actor, now)
        return count
    }
}

package me.rerere.rikkahub.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow
import me.rerere.rikkahub.data.db.entity.AireInboxEventEntity
import me.rerere.rikkahub.data.db.entity.SharedStateEventEntity
import me.rerere.rikkahub.data.db.entity.SharedStateKinds

@Dao
interface SharedStateDAO {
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
            "AND EXISTS (SELECT 1 FROM shared_state_event s WHERE s.id = aire_event_inbox.event_id " +
            "AND s.actor_id = aire_event_inbox.actor_ref AND s.started_at <= :now AND s.ended_at IS NULL " +
            "AND s.expected_end_at > :now AND s.visible_to_partner = 1 AND s.affects_context = 1)"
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

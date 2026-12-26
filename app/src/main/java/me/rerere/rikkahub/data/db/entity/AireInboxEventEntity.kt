package me.rerere.rikkahub.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** Durable envelope. Content stays with the source object and is re-authorized on every read. */
@Entity(
    tableName = "aire_event_inbox",
    indices = [Index(value = ["recipient_ref", "source_app", "status", "occurred_at"])],
)
data class AireInboxEventEntity(
    @PrimaryKey @ColumnInfo("event_id") val eventId: String,
    @ColumnInfo("source_app") val sourceApp: String,
    val type: String,
    @ColumnInfo("actor_ref") val actorRef: String,
    @ColumnInfo("recipient_ref") val recipientRef: String,
    @ColumnInfo("object_ref") val objectRef: String,
    @ColumnInfo("occurred_at") val occurredAt: Long,
    val status: String = "PENDING",
    @ColumnInfo("batch_id") val batchId: String? = null,
    @ColumnInfo("delivered_at") val deliveredAt: Long? = null,
    @ColumnInfo("acknowledged_at") val acknowledgedAt: Long? = null,
    @ColumnInfo("receipt_id") val receiptId: String? = null,
    @ColumnInfo("change_count") val changeCount: Int = 1,
    @ColumnInfo("interaction_ref") val interactionRef: String? = null,
    @ColumnInfo(name = "revision", defaultValue = "1") val revision: Long = 1L,
) {
    companion object {
        // Each published value already has its own immutable UUID. Retiming creates no new event.
        fun state(row: SharedStateEventEntity, recipient: String, changes: Int = 1) = AireInboxEventEntity(
            eventId = row.id,
            sourceApp = "now",
            type = "now.state." + row.kind.lowercase() + ".updated",
            actorRef = row.actorId,
            recipientRef = recipient,
            objectRef = "infoset.now/state/" + row.id,
            occurredAt = row.startedAt,
            changeCount = changes,
        )
    }
}

/** One row per partner and app or exact event type. The empty owner is reserved for routing. */
@Entity(tableName = "aire_event_rule", primaryKeys = ["recipient", "scope"])
data class AireEventRule(val recipient: String, val scope: String, val mode: String)

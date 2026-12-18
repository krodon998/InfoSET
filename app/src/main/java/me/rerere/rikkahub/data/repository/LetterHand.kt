package me.rerere.rikkahub.data.repository

import androidx.room.withTransaction
import java.util.UUID
import kotlinx.serialization.json.*
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.*
import me.rerere.rikkahub.data.sync.EncryptedSnapshotStore

/** Only the actor's own native import can be undone. There is no permission to open a letter. */
internal class LetterHand(
    private val db: AppDatabase,
    private val snapshots: EncryptedSnapshotStore<HistoricalAdditions>,
) {
    private val audit get() = db.daddyHomeDao()
    private val mailbox get() = db.mailboxLetterDao()
    private fun index(actor: String, id: String) = "letter-index/" + handDigest(actor, id)
    private fun marker(actor: String, batch: String, id: String) = "letter-state/" + handDigest(actor, batch, id)

    suspend fun link(actor: String, batch: String, id: String) {
        audit.upsertAuditEvent(ActorAuditEventEntity(
            id = index(actor, id), actorId = actor, action = "letter_index", executionSource = "IMPORT",
            targetRef = letterRef(id).stableKey, sourceRef = batch, result = "SUCCEEDED",
            occurredAt = System.currentTimeMillis()
        ))
    }

    suspend fun archived(actor: String, batch: String, id: String) =
        audit.letterOperation(actor, marker(actor, batch, id))?.action == "letter_undo"

    private suspend fun find(actor: String, id: String): Pair<ActorAuditEventEntity, MailboxLetterEntity>? {
        val batch = audit.letterOperation(actor, index(actor, id))?.sourceRef
        val candidates = if (batch == null) audit.recentLetterImports(actor)
            else listOfNotNull(audit.historicalReceipt(batch, actor))
        // Old installations have encrypted batches without the per-letter index.
        for (row in candidates) {
            if (row.action != "historical_import" || audit.historicalReceipt("undo/" + row.id, actor) != null) continue
            val snap = runCatching { snapshots.read(UUID.fromString(row.id)) }.getOrNull() ?: continue
            if (snap.actor != actor || snap.life == null) continue
            val letter = snap.letters.singleOrNull { it.id == id && it.source == "historical_letter" } ?: continue
            return row to letter
        }
        return null
    }

    suspend fun operate(
        actor: String, binding: String, repo: String, id: String, action: String,
        expectedRevision: String? = null, requestId: String? = null,
        allowedTree: Map<String, String>? = null,
    ): JsonObject = db.withTransaction {
        val conflict = handIssue("CONFLICT", "重新预览，核对来源、拆信状态、时间顺序与引用。保留两件。")
        val unavailable = handIssue("NOT_AVAILABLE", "请确认当前助手有该绑定及原始迁入回执。旧批次可在迁入记录核对。")
        if (!id.startsWith("historical-letter-")) return@withTransaction unavailable
        val (batch, letter) = find(actor, id) ?: return@withTransaction unavailable
        val key = GitLetterKey.parse(letter.sourceRef) ?: return@withTransaction unavailable
        if (key.binding != binding || key.repo != repo ||
            (allowedTree != null && allowedTree[key.path] != key.blob)) return@withTransaction unavailable
        val sources = db.sourceMigrationDao()
        val matches = db.letterSourcesFor(key)
        if (matches.size > 1) return@withTransaction handIssue("AMBIGUOUS", "同一路径有多个来源，请在搬家中心核对。")
        val source = matches.singleOrNull() ?: return@withTransaction conflict
        if (allowedTree != null && allowedTree[source.currentPath] != source.blobSha) return@withTransaction unavailable
        val kept = try { db.manualLetterFor(letter) } catch (failure: kotlinx.coroutines.CancellationException) { throw failure }
            catch (_: IllegalStateException) { null }
            ?: return@withTransaction conflict
        if (source.updatedAt >= batch.occurredAt ||
            !sources.matchesSnapshot(source.objectId, source.documentVersion, source.contentSha256, letter.body.toByteArray()) ||
            sources.targetsLetter(letterRef(id).stableKey) ||
            db.objectReferenceDao().referencesImportedObject(InfoSetObjectTypes.MAILBOX_APP, id)) return@withTransaction conflict

        suspend fun unchanged() = mailbox.unchangedSealed(id, letter.title, letter.summary, letter.salutation,
            letter.body, letter.signature, letter.unlockAt, letter.writtenAt, letter.source, letter.sourceRef)
        val stateId = marker(actor, batch.id, id)
        val state = audit.letterOperation(actor, stateId)
        val hidden = state?.action == "letter_undo"
        if (if (hidden) mailbox.getReferenceAvailability(id) != null else !unchanged()) return@withTransaction conflict
        val ref = letterRef(id)
        fun revision(last: String) = handDigest(actor, binding, repo, batch.id, id, kept, source.contentSha256,
            source.documentVersion.toString(), source.currentPath, source.updatedAt.toString(), last)
        val current = revision(state?.detail.orEmpty())
        val mutation = if (hidden) "letter_restore" else "letter_undo"
        fun response(status: String, removed: Boolean, version: String, receipt: String? = null) = buildJsonObject {
            put("status", status)
            put("object", HandObject(ref, "user:self", actor, "own_import", version,
                listOf("letter_preview", if (removed) "letter_restore" else "letter_undo"), removed).describe())
            put("bindingId", binding)
            put("sourceObjectId", source.objectId)
            put("canonicalObjectRef", letterRef(kept).stableKey)
            put("importOperationId", batch.id)
            put("readback", buildJsonObject { put("originalPresent", true); put("duplicatePresent", !removed) })
            put("next", if (removed) "letter_restore 可按当前版本恢复新件" else "letter_undo 仅移除本件，保留原信与同批其他对象")
            if (receipt != null) {
                put("operationId", receipt)
                put("requestId", requestId)
                put("before", expectedRevision)
                put("after", version)
            }
        }
        if (action == "letter_preview") return@withTransaction response("preview", hidden, current)
        if (requestId.isNullOrBlank() || requestId.length > 128 || expectedRevision.isNullOrBlank()) {
            return@withTransaction handIssue("NEEDS_PREVIEW", "传入 requestId 和预览中的 currentRevision 作为 expectedRevision。")
        }
        val op = "letter-hand/" + handDigest(actor, requestId)
        val fingerprint = handDigest(action, ref.stableKey, batch.id, expectedRevision)
        audit.letterOperation(actor, op)?.let { prior ->
            if (prior.detail != fingerprint || state?.detail != op) return@withTransaction conflict
            return@withTransaction response("no-op", hidden, current, op)
        }
        if (action != mutation || current != expectedRevision) return@withTransaction conflict
        if (hidden) mailbox.insert(letter)
        else check(mailbox.removeUnchangedImport(id, letter.title, letter.summary, letter.salutation, letter.body,
            letter.signature, letter.unlockAt, letter.writtenAt, letter.source, letter.sourceRef) == 1)
        val event = ActorAuditEventEntity(
            id = op, actorId = actor, action = action, executionSource = "CHAT_TOOL",
            targetRef = ref.stableKey, sourceRef = batch.id, result = "SUCCEEDED",
            detail = fingerprint, occurredAt = System.currentTimeMillis()
        )
        link(actor, batch.id, id)
        audit.upsertAuditEvent(event)
        audit.upsertAuditEvent(event.copy(id = stateId, detail = op))
        check(archived(actor, batch.id, id) == !hidden && db.manualLetterFor(letter) == kept)
        check(if (hidden) unchanged() else mailbox.getReferenceAvailability(id) == null)
        response("changed", !hidden, revision(op), op)
    }
}

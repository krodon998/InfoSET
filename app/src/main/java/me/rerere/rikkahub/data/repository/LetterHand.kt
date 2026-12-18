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

    private fun fromBatch(actor: String, id: String, batch: String): MailboxLetterEntity? {
        val snap = snapshots.read(UUID.fromString(batch))
        if (snap.actor != actor || snap.life == null) return null
        return snap.letters.singleOrNull { it.id == id && it.source == "historical_letter" }
    }

    // Read at most eight legacy snapshots per call. A status query never advances the cursor.
    private suspend fun lookup(
        actor: String, binding: String, repo: String, id: String, action: String, operationId: String?,
    ): JsonObject? {
        val job = "letter-lookup/" + handDigest(actor, binding, repo, id)
        val previous = audit.letterOperation(actor, job)
        val initial = LetterLookup.decode(previous?.detail)
        val control = action in setOf("letter_resume", "letter_status", "letter_cancel")
        if (control && (previous == null || operationId != job)) {
            return handIssue("NOT_AVAILABLE", "请使用本次预览返回的 operationId 和原绑定。")
        }
        suspend fun save(next: LetterLookup): JsonObject {
            if (next != initial) audit.upsertAuditEvent(ActorAuditEventEntity(
                id = job, actorId = actor, action = "letter_lookup", executionSource = "CHAT_TOOL",
                sourceRef = handDigest(binding, repo), targetRef = id, detail = next.encode(),
                result = "SUCCEEDED", occurredAt = System.currentTimeMillis()
            ))
            return buildJsonObject {
                put("operationId", job)
                put("stage", "finding_import_receipt")
                put("status", next.phase)
                put("checkedBatches", next.checked)
                put("needsForeground", false)
                put("next", when (next.phase) {
                    "searching" -> "用同一 bindingId 和 operationId 执行 letter_resume、letter_status 或 letter_cancel。"
                    "cancelled" -> "已取消查找，信件未改变。可重新预览。"
                    "ready" -> "使用原 objectId 执行 letter_preview。"
                    else -> "未找到可核验的本助手回执，请核对迁入记录。"
                })
            }
        }
        if (action == "letter_status") return save(initial)
        if (action == "letter_cancel") return save(
            if (initial.phase == "searching") initial.copy(phase = "cancelled") else initial
        )
        if (action == "letter_resume" && initial.phase != "searching") return save(initial)
        if (audit.letterOperation(actor, index(actor, id)) != null) return null
        if (action != "letter_preview" && action != "letter_resume") {
            return handIssue("NEEDS_PREVIEW", "先按 objectId 预览并核验当前助手的迁入回执。")
        }
        if (action == "letter_preview" && previous != null && initial.phase == "searching") return save(initial)
        val cursor = if (action == "letter_resume") initial else LetterLookup()
        val rows = audit.recentLetterImports(actor, cursor.before, cursor.after)
        for ((offset, row) in rows.take(LetterLookup.PAGE).withIndex()) {
            val rowLetter = try {
                fromBatch(actor, id, row.id)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                return handIssue("NOT_AVAILABLE", "迁入回执暂时无法读取，请恢复本机加密快照后重试。")
            } ?: continue
            val key = GitLetterKey.parse(rowLetter.sourceRef)
            if (key == null || key.binding != binding || key.repo != repo) return handIssue("NOT_AVAILABLE", "请核对原迁入绑定。")
            link(actor, row.id, id)
            if (previous != null) save(cursor.copy(phase = "ready", checked = cursor.checked + offset + 1))
            return null
        }
        if (rows.size <= LetterLookup.PAGE) {
            if (previous == null) return handIssue("NOT_AVAILABLE", "请核对当前助手和原迁入记录。")
            return save(cursor.copy(checked = cursor.checked + rows.size, phase = "not_found"))
        }
        val tail = rows[LetterLookup.PAGE - 1]
        return save(LetterLookup(tail.occurredAt, tail.id, cursor.checked + LetterLookup.PAGE))
    }

    suspend fun operate(
        actor: String, binding: String, repo: String, id: String, action: String,
        expectedRevision: String? = null, requestId: String? = null,
        allowedTree: Map<String, String>? = null,
        operationId: String? = null,
    ): JsonObject = db.withTransaction {
        val conflict = handIssue("CONFLICT", "重新预览，核对来源、拆信状态、时间顺序与引用。保留两件。")
        val unavailable = handIssue("NOT_AVAILABLE", "请确认当前助手有该绑定及原始迁入回执。旧批次可在迁入记录核对。")
        if (!id.startsWith("historical-letter-") || id.length > 96) return@withTransaction unavailable
        lookup(actor, binding, repo, id, action, operationId)?.let { return@withTransaction it }
        val batchId = audit.letterOperation(actor, index(actor, id))?.sourceRef ?: return@withTransaction unavailable
        val batch = audit.historicalReceipt(batchId, actor) ?: return@withTransaction unavailable
        if (batch.action != "historical_import" || audit.historicalReceipt("undo/$batchId", actor) != null) {
            return@withTransaction unavailable
        }
        val letter = fromBatch(actor, id, batchId) ?: return@withTransaction unavailable
        val key = GitLetterKey.parse(letter.sourceRef) ?: return@withTransaction unavailable
        if (key.binding != binding || key.repo != repo ||
            (allowedTree != null && allowedTree[key.path] != key.blob)) return@withTransaction unavailable
        val sources = db.sourceMigrationDao()
        val matches = db.letterSourcesFor(key)
        if (matches.size > 1) return@withTransaction handIssue("AMBIGUOUS", "同一路径有多个来源，请在搬家中心核对。")
        suspend fun unchanged() = mailbox.unchangedSealed(id, letter.title, letter.summary, letter.salutation,
            letter.body, letter.signature, letter.unlockAt, letter.writtenAt, letter.source, letter.sourceRef)
        val ref = letterRef(id)
        val match = matches.singleOrNull()
        // A historical import may already be the only target of a later manual import.
        // Report its identity, but never offer to remove the sole copy.
        if (match == null || match.targetRef == ref.stableKey) {
            if (action !in setOf("letter_preview", "letter_resume") || !unchanged() ||
                (match != null && (match.conflictState != null || match.sourceRepo != repo ||
                    match.blobSha != key.blob || !sources.matchesSnapshot(match.objectId,
                        match.documentVersion, match.contentSha256, letter.body.toByteArray())))) {
                return@withTransaction conflict
            }
            val version = handDigest(actor, batch.id, id, key.blob, match?.updatedAt.toString())
            return@withTransaction buildJsonObject {
                put("status", "preview")
                put("object", HandObject(ref, "user:self", actor, "own_import", version,
                    listOf("letter_preview"), false).describe())
                put("canonicalObjectRef", ref.stableKey)
                put("bindingId", binding)
                put("importOperationId", batch.id)
                match?.let { put("sourceObjectId", it.objectId) }
                put("readback", buildJsonObject { put("originalPresent", true); put("duplicatePresent", false) })
                put("next", "已核对原信，没有可撤回的重复件。")
            }
        }
        val source = match
        if (allowedTree != null && allowedTree[source.currentPath] != source.blobSha) return@withTransaction unavailable
        val kept = try { db.manualLetterFor(letter) } catch (failure: kotlinx.coroutines.CancellationException) { throw failure }
            catch (_: IllegalStateException) { null }
            ?: return@withTransaction conflict
        if (source.updatedAt >= batch.occurredAt ||
            !sources.matchesSnapshot(source.objectId, source.documentVersion, source.contentSha256, letter.body.toByteArray()) ||
            sources.targetsLetter(letterRef(id).stableKey) ||
            db.objectReferenceDao().referencesImportedObject(InfoSetObjectTypes.MAILBOX_APP, id)) return@withTransaction conflict

        val stateId = marker(actor, batch.id, id)
        val state = audit.letterOperation(actor, stateId)
        val hidden = state?.action == "letter_undo"
        if (if (hidden) mailbox.getReferenceAvailability(id) != null else !unchanged()) return@withTransaction conflict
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
        if (action == "letter_preview" || action == "letter_resume") return@withTransaction response("preview", hidden, current)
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

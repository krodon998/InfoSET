package me.rerere.rikkahub.data.repository

import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import me.rerere.rikkahub.data.db.entity.MAILBOX_DRAFT_SOURCE
import me.rerere.rikkahub.data.db.entity.MailboxEnvelopeMetadata
import me.rerere.rikkahub.data.db.entity.MailboxLetterEntity
import me.rerere.rikkahub.data.db.entity.MailboxLetterLifecycle
import me.rerere.rikkahub.data.db.entity.MailboxSourceDescriptor
import me.rerere.rikkahub.data.db.entity.mailboxEnvelope
import me.rerere.rikkahub.data.db.entity.mailboxSourceRef

@Serializable
data class MailboxDraftPatch(
    val title: String? = null,
    val body: String? = null,
    val summary: String? = null,
    val salutation: String? = null,
    val signature: String? = null,
    val recipientId: String? = null,
)

@Serializable
data class MailboxDraftImportDocument(
    val title: String,
    val body: String,
    val writtenAt: Long,
    val recipientId: String = INFOSET_USER_ACTOR_ID,
    val summary: String? = null,
    val salutation: String? = null,
    val signature: String? = null,
    val source: MailboxSourceDescriptor,
)

data class MailboxDraftBatchResult(
    val operationId: String,
    val discovered: Int,
    val accepted: Int,
    val inserted: Int,
    val updated: Int,
    val skippedDuplicate: Int,
    val conflicted: Int,
    val failed: Int,
    val stableIds: List<String>,
)

class MailboxDraftService internal constructor(
    private val repository: MailboxRepository,
    private val historical: HistoricalImportService,
    private val home: DaddyHomeRepository,
    private val scheduler: RecoverySchedulerRepository,
) {
    fun observeDrafts(
        actorId: String,
        recipientId: String? = null,
        includeArchived: Boolean = false,
    ): Flow<List<MailboxLetterEntity>> =
        repository.observeDrafts(actorId, recipientId, includeArchived)

    suspend fun listDrafts(actorId: String, includeArchived: Boolean = false): List<MailboxLetterEntity> =
        repository.listDrafts(actorId, includeArchived)

    internal suspend fun sourceBindings(actorId: String): List<MailboxSourceDescriptor> =
        repository.listOwnedSourceRefs(actorId).mapNotNull { ref ->
            val envelope = Json.parseToJsonElement(ref).jsonObject["mailboxEnvelope"] ?: return@mapNotNull null
            Json.decodeFromJsonElement(MailboxEnvelopeMetadata.serializer(), envelope).sourceDescriptor
        }

    suspend fun readDraft(actorId: String, letterId: String): MailboxLetterEntity =
        requireOwnedDraft(actorId, letterId)

    suspend fun createDraft(
        actorId: String,
        recipientId: String,
        title: String,
        body: String,
        summary: String? = null,
        salutation: String? = null,
        signature: String? = null,
        writtenAt: Long = System.currentTimeMillis(),
        source: MailboxSourceDescriptor? = null,
        executionSource: String = "CHAT_TOOL",
        id: String = UUID.randomUUID().toString(),
    ): MailboxLetterEntity {
        validateActorAndRecipient(actorId, recipientId)
        require(body.isNotBlank()) { "Draft body must not be blank" }
        require(writtenAt >= 0) { "writtenAt must not be negative" }
        val now = System.currentTimeMillis()
        val metadata = MailboxEnvelopeMetadata(
            lifecycle = MailboxLetterLifecycle.DRAFT,
            authorId = actorId,
            recipientId = recipientId,
            updatedAt = now,
            localRevision = if (source == null) 1 else 0,
            sourceDescriptor = source,
        )
        val draft = MailboxLetterEntity(
            id = id,
            title = title.trim().ifBlank { "未命名草稿" },
            summary = summary.cleanNullable(),
            salutation = salutation.cleanNullable(),
            body = body,
            signature = signature.cleanNullable(),
            unlockAt = 0L,
            writtenAt = writtenAt,
            openedAt = null,
            source = MAILBOX_DRAFT_SOURCE,
            sourceRef = mailboxSourceRef(metadata),
        )
        repository.insert(draft)
        audit("MAILBOX_DRAFT_CREATE", actorId, draft.id, executionSource, "recipient=$recipientId")
        return draft
    }

    suspend fun updateDraft(
        actorId: String,
        letterId: String,
        patch: MailboxDraftPatch,
        now: Long = System.currentTimeMillis(),
        executionSource: String = "CHAT_TOOL",
    ): MailboxLetterEntity {
        val current = requireOwnedDraft(actorId, letterId)
        val metadata = requireNotNull(current.mailboxEnvelope())
        check(metadata.archivedAt == null) { "Restore the draft before editing it" }
        val recipient = patch.recipientId?.trim()?.also { validateActorAndRecipient(actorId, it) }
            ?: metadata.recipientId
        val title = patch.title?.trim()?.also { require(it.isNotBlank()) { "Draft title must not be blank" } }
            ?: current.title
        val body = patch.body?.also { require(it.isNotBlank()) { "Draft body must not be blank" } } ?: current.body
        val updatedMetadata = metadata.copy(
            recipientId = recipient,
            updatedAt = now,
            localRevision = metadata.localRevision + 1,
        )
        val updated = current.copy(
            title = title,
            body = body,
            summary = patch.summary.applyNullablePatch(current.summary),
            salutation = patch.salutation.applyNullablePatch(current.salutation),
            signature = patch.signature.applyNullablePatch(current.signature),
            sourceRef = mailboxSourceRef(updatedMetadata),
        )
        repository.update(updated)
        audit("MAILBOX_DRAFT_UPDATE", actorId, letterId, executionSource, "revision=${updatedMetadata.localRevision}")
        return updated
    }

    suspend fun archiveDraft(
        actorId: String,
        letterId: String,
        now: Long = System.currentTimeMillis(),
        executionSource: String = "CHAT_TOOL",
    ): MailboxLetterEntity {
        val current = requireOwnedDraft(actorId, letterId)
        val metadata = requireNotNull(current.mailboxEnvelope())
        if (metadata.archivedAt != null) return current
        val updated = current.copy(sourceRef = mailboxSourceRef(metadata.copy(
            archivedAt = now,
            updatedAt = now,
            localRevision = metadata.localRevision + 1,
        )))
        repository.update(updated)
        audit("MAILBOX_DRAFT_ARCHIVE", actorId, letterId, executionSource, null)
        return updated
    }

    suspend fun restoreDraft(
        actorId: String,
        letterId: String,
        now: Long = System.currentTimeMillis(),
        executionSource: String = "CHAT_TOOL",
    ): MailboxLetterEntity {
        val current = requireOwnedDraft(actorId, letterId)
        val metadata = requireNotNull(current.mailboxEnvelope())
        if (metadata.archivedAt == null) return current
        val updated = current.copy(sourceRef = mailboxSourceRef(metadata.copy(
            archivedAt = null,
            updatedAt = now,
            localRevision = metadata.localRevision + 1,
        )))
        repository.update(updated)
        audit("MAILBOX_DRAFT_RESTORE", actorId, letterId, executionSource, null)
        return updated
    }

    suspend fun sendNow(
        actorId: String,
        letterId: String,
        now: Long = System.currentTimeMillis(),
        executionSource: String = "CHAT_TOOL",
    ): MailboxLetterEntity = send(actorId, letterId, now, now, executionSource)

    suspend fun sendLater(
        actorId: String,
        letterId: String,
        unlockAt: Long,
        now: Long = System.currentTimeMillis(),
        executionSource: String = "CHAT_TOOL",
    ): MailboxLetterEntity {
        require(unlockAt > now) { "unlockAt must be in the future" }
        return send(actorId, letterId, unlockAt, now, executionSource)
    }

    suspend fun importDrafts(
        actorId: String,
        documents: List<MailboxDraftImportDocument>,
        discovered: Int = documents.size,
        failed: Int = 0,
        executionSource: String = "CHAT_TOOL",
    ): MailboxDraftBatchResult {
        require(actorId.isNotBlank())
        val candidates = documents.map { document ->
            validateActorAndRecipient(actorId, document.recipientId)
            require(document.body.isNotBlank())
            require(document.source.sourceType.isNotBlank())
            require(!document.source.contentHash.isNullOrBlank()) { "Historical draft source needs a content hash" }
            val id = stableImportId(actorId, document)
            val now = System.currentTimeMillis()
            val metadata = MailboxEnvelopeMetadata(
                lifecycle = MailboxLetterLifecycle.DRAFT,
                authorId = actorId,
                recipientId = document.recipientId,
                updatedAt = now,
                localRevision = 0,
                sourceDescriptor = mergeMailboxSourceProvenance(null, document.source, now),
            )
            MailboxLetterEntity(
                id = id,
                title = document.title.trim().ifBlank { "未命名草稿" },
                summary = document.summary.cleanNullable(),
                salutation = document.salutation.cleanNullable(),
                body = document.body,
                signature = document.signature.cleanNullable(),
                unlockAt = 0L,
                writtenAt = document.writtenAt,
                openedAt = null,
                source = MAILBOX_DRAFT_SOURCE,
                sourceRef = mailboxSourceRef(metadata),
            )
        }
        val persisted = historical.applyMailboxDrafts(actorId, candidates, executionSource, discovered, failed)
        return MailboxDraftBatchResult(
            operationId = persisted.operationId,
            discovered = discovered,
            accepted = candidates.size,
            inserted = persisted.inserted,
            updated = persisted.updated,
            skippedDuplicate = persisted.duplicates,
            conflicted = persisted.conflicts,
            failed = failed,
            stableIds = persisted.stableIds,
        )
    }

    internal suspend fun importReceipt(actorId: String, operationId: String): MailboxDraftImportReceipt =
        historical.mailboxDraftReceipt(actorId, operationId)

    internal suspend fun rollbackImport(
        actorId: String,
        operationId: String,
        executionSource: String = "CHAT_TOOL",
    ): MailboxDraftRollbackResult =
        historical.rollbackMailboxDrafts(actorId, operationId, executionSource)

    private suspend fun send(
        actorId: String,
        letterId: String,
        unlockAt: Long,
        now: Long,
        executionSource: String,
    ): MailboxLetterEntity {
        val current = requireOwnedDraft(actorId, letterId)
        val metadata = requireNotNull(current.mailboxEnvelope())
        check(metadata.archivedAt == null) { "Restore the draft before sending it" }
        val recipient = metadata.recipientId
        validateActorAndRecipient(actorId, recipient)
        val sentSource = when {
            actorId == INFOSET_USER_ACTOR_ID && recipient != INFOSET_USER_ACTOR_ID -> "user_sent"
            actorId != INFOSET_USER_ACTOR_ID && recipient == INFOSET_USER_ACTOR_ID -> "assistant_sent"
            else -> error("This mailbox currently delivers only between the user and an assistant")
        }
        val sentMetadata = metadata.copy(
            lifecycle = MailboxLetterLifecycle.SENT,
            updatedAt = now,
            sentAt = now,
            archivedAt = null,
        )
        val sent = current.copy(
            unlockAt = unlockAt,
            openedAt = null,
            source = sentSource,
            sourceRef = mailboxSourceRef(sentMetadata),
        )
        repository.update(sent)
        scheduler.reconcile(RecoveryReconcileReason.APP_START, now)
        audit(
            action = if (unlockAt == now) "MAILBOX_DRAFT_SEND_NOW" else "MAILBOX_DRAFT_SEND_LATER",
            actorId = actorId,
            target = letterId,
            executionSource = executionSource,
            detail = "recipient=$recipient unlockAt=$unlockAt",
        )
        return sent
    }

    private suspend fun requireOwnedDraft(actorId: String, letterId: String): MailboxLetterEntity {
        val draft = repository.getOwnedDraft(letterId, actorId) ?: error("Draft is unavailable")
        val metadata = requireNotNull(draft.mailboxEnvelope()) { "Draft metadata is missing" }
        check(metadata.lifecycle == MailboxLetterLifecycle.DRAFT && metadata.authorId == actorId) {
            "Only the author can change an unsent draft"
        }
        return draft
    }

    private fun validateActorAndRecipient(actorId: String, recipientId: String) {
        require(actorId.isNotBlank() && recipientId.isNotBlank())
        require(actorId != recipientId) { "Author and recipient must be different" }
        if (actorId != INFOSET_USER_ACTOR_ID) {
            require(recipientId == INFOSET_USER_ACTOR_ID) {
                "Assistant drafts can only be addressed to the user in the current mailbox model"
            }
        }
    }

    private fun stableImportId(actorId: String, document: MailboxDraftImportDocument): String {
        val authorLabel = document.source.metadata?.get("author")?.let {
            (it as? JsonPrimitive)?.contentOrNull
        }.orEmpty()
        val logical = document.source.externalId?.trim()?.takeIf(String::isNotEmpty)
            ?: framed(document.title.trim(), document.writtenAt.toString(), authorLabel)
        val key = framed("mailbox-draft", actorId, document.source.sourceType, logical)
        return "mailbox-draft-" + UUID.nameUUIDFromBytes(key.toByteArray(Charsets.UTF_8))
    }

    private suspend fun audit(
        action: String,
        actorId: String,
        target: String,
        executionSource: String,
        detail: String?,
    ) {
        home.recordAudit(
            action = action,
            capability = DaddyCapability.TOOL_EXECUTE,
            sourceRef = actorId,
            targetRef = target,
            result = "SUCCEEDED",
            detail = detail,
            executionSource = executionSource,
        )
    }
}

internal fun mailboxContentHash(text: String): String =
    MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

private fun framed(vararg fields: String): String =
    fields.joinToString("") { "${it.length}:$it" }

private fun String?.cleanNullable(): String? = this?.trim()?.takeIf(String::isNotEmpty)

private fun String?.applyNullablePatch(current: String?): String? =
    if (this == null) current else trim().takeIf(String::isNotEmpty)

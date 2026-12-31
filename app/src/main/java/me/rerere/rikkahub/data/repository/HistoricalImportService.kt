package me.rerere.rikkahub.data.repository

import androidx.room.withTransaction
import java.io.File
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import me.rerere.rikkahub.data.db.dao.HistoricalLetterMetadata
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.*
import me.rerere.rikkahub.data.sync.EncryptedSnapshotStore

@Serializable
internal data class HistoricalAdditions(
    val actor: String,
    val posts: List<DynamicPostEntity>,
    val letters: List<MailboxLetterEntity>,
    val objects: Map<String, List<DynamicPostObjectEntity>> = emptyMap(),
    val postSourceUpdatesBefore: List<DynamicPostEntity> = emptyList(),
    val postSourceUpdatesAfter: List<DynamicPostEntity> = emptyList(),
    val mailboxDraftUpdatesBefore: List<MailboxLetterEntity> = emptyList(),
    val mailboxDraftUpdatesAfter: List<MailboxLetterEntity> = emptyList(),
    val mailboxDraftStableIds: List<String> = emptyList(),
    val mailboxDraftDiscovered: Int = 0,
    val mailboxDraftAccepted: Int = 0,
    val mailboxDraftDuplicates: Int = 0,
    val mailboxDraftConflicts: Int = 0,
    val mailboxDraftFailed: Int = 0,
    val comments: List<DynamicPostInteractionEntity> = emptyList(),
    val monthlyPin: String? = null,
    val monthlyVersions: List<MonthlyVersion> = emptyList(),
    val life: NativeReceipt? = null,
    val reusedLetters: Map<String, String> = emptyMap(),
)

@Serializable
internal data class MonthlyVersion(val unlockAt: Long, val hash: String)

/** A receipt contains no message, title, path to a body or excerpt. */
internal data class MonthlyReceipt(
    val pin: String,
    val total: Int,
    val inserted: Int,
    val existing: Int,
    val verified: Int,
    val unlockAt: List<Long>,
    val rolledBack: Boolean,
    val rollbackAvailable: Boolean,
)

@Serializable
private data class LetterCorrection(val actor: String, val batch: String, val letterId: String,
    val source: String, val before: HistoricalLetterMetadata, val after: HistoricalLetterMetadata)

internal data class HistoricalImportResult(
    val operationId: String,
    val inserted: Int,
    val duplicates: Int,
    val sourceRelocated: Int = 0,
    val commentsInserted: Int = 0,
    val commentsExisting: Int = 0,
    val monthlyReceipt: MonthlyReceipt? = null,
)

internal data class MailboxDraftPersistenceResult(
    val operationId: String,
    val inserted: Int,
    val updated: Int,
    val duplicates: Int,
    val conflicts: Int,
    val stableIds: List<String>,
)

internal data class MailboxDraftImportReceipt(
    val operationId: String,
    val discovered: Int,
    val accepted: Int,
    val inserted: Int,
    val updated: Int,
    val duplicates: Int,
    val conflicts: Int,
    val failed: Int,
    val stableIds: List<String>,
)

internal data class MailboxDraftRollbackResult(
    val operationId: String,
    val removed: Int,
    val restored: Int,
    val conflicted: Int,
)

internal class HistoricalImportService(private val db: AppDatabase, directory: File) {
    private val snapshots = EncryptedSnapshotStore(directory, HistoricalAdditions.serializer())
    val lifeScans = LifeScanStore(directory)

    suspend fun committedScan(scan: LifeScan): JsonObject? {
        val row = db.daddyHomeDao().committedLifeImport(scan.actor, "life-commit/" + scan.operationId) ?: return null
        check(row.detail == scan.scanHash)
        return verifyLife(scan.actor, requireNotNull(row.targetRef))
    }

    /** Store the scan to batch link in the same transaction as every target and its original receipt. */
    suspend fun commitScan(scan: LifeScan, write: suspend () -> JsonObject): JsonObject = db.withTransaction {
        check(scan.ready)
        committedScan(scan)?.let { return@withTransaction it }
        val receipt = write()
        check(receipt.getValue("scanHash").jsonPrimitive.content == scan.scanHash)
        record("life-commit/" + scan.operationId, scan.actor, "life_import_commit",
            receipt.getValue("operationId").jsonPrimitive.content, scan.scanHash)
        requireNotNull(committedScan(scan))
    }


    internal val letterHand = LetterHand(db, snapshots)
    private val corrections = EncryptedSnapshotStore(File(directory, "letter-revisions"), LetterCorrection.serializer())

    suspend fun listImportedLetters(actor: String, batch: String): List<String> {
        val id = UUID.fromString(batch)
        require(db.daddyHomeDao().historicalReceipt(id.toString(), actor)?.action == "historical_import")
        return snapshots.read(id).also { check(it.actor == actor) }.letters.map { it.id }
    }

    suspend fun editLetter(actor: String, batch: String, letterId: String, title: String?, written: Long?,
                           unlock: Long?, location: String?, author: String?): String = db.withTransaction {
        val id = UUID.fromString(batch)
        require(db.daddyHomeDao().historicalReceipt(id.toString(), actor)?.action == "historical_import")
        check(db.daddyHomeDao().historicalReceipt("undo/$id", actor) == null) { "导入批次已撤销" }
        val letter = snapshots.read(id).also { check(it.actor == actor) }.letters.first { it.id == letterId }
        val dao = db.mailboxLetterDao()
        val before = requireNotNull(dao.historicalMetadata(letter.id, letter.source))
        val reference = if (location == null && author == null) before.sourceRef else {
            require(letter.source == "historical_letter") { "此来源使用不同的元数据格式" }
            buildJsonObject {
                Json.parseToJsonElement(requireNotNull(before.sourceRef)).jsonObject.forEach { (k,v) -> put(k,v) }
                location?.let { require(it.isNotBlank()); put("location", it) }
                author?.let { require(it.isNotBlank()); put("author", it) }
            }.toString()
        }
        val after = HistoricalLetterMetadata(title?.also { require(it.isNotBlank()) } ?: before.title,
            written ?: before.writtenAt, unlock ?: before.unlockAt, reference)
        val receipt = UUID.randomUUID()
        val change = LetterCorrection(actor, batch, letter.id, letter.source, before, after)
        corrections.write(receipt, change)
        check(corrections.read(receipt) == change)
        check(dao.replaceHistoricalMetadata(letter.id, letter.source, after.title, after.writtenAt, after.unlockAt, after.sourceRef) == 1)
        record(receipt.toString(), actor, "letter_metadata_edit", batch, letter.id)
        receipt.toString()
    }

    suspend fun undoLetterEdit(actor: String, receipt: String) = db.withTransaction {
        val id = UUID.fromString(receipt)
        require(db.daddyHomeDao().hasLetterChange(id.toString(), actor, "letter_metadata_edit"))
        if (db.daddyHomeDao().hasLetterChange("undo/$id", actor, "letter_metadata_undo")) return@withTransaction
        val change = corrections.read(id)
        check(change.actor == actor)
        val dao = db.mailboxLetterDao()
        check(dao.historicalMetadata(change.letterId, change.source) == change.after) { "信件元数据已有后续修改" }
        val before = change.before
        check(dao.replaceHistoricalMetadata(change.letterId, change.source, before.title, before.writtenAt, before.unlockAt, before.sourceRef) == 1)
        record("undo/$id", actor, "letter_metadata_undo", receipt, change.letterId)
    }

    suspend fun applyMailboxDrafts(
        actor: String,
        drafts: List<MailboxLetterEntity>,
        executionSource: String,
        discovered: Int = drafts.size,
        failed: Int = 0,
    ): MailboxDraftPersistenceResult {
        require(actor.isNotBlank())
        require(discovered >= drafts.size && failed >= 0)
        require(drafts.groupBy { it.id }.values.all { rows ->
            rows.map { row -> row.mailboxEnvelope()?.sourceDescriptor?.let { Triple(it.sourcePath, it.contentHash, it.sourceVersion) } }.distinct().size == 1
        }) { "Batch contains conflicting snapshots for the same source identity" }
        val operation = UUID.randomUUID()
        return db.withTransaction {
            val dao = db.mailboxLetterDao()
            val inserted = mutableListOf<MailboxLetterEntity>()
            val before = mutableListOf<MailboxLetterEntity>()
            val after = mutableListOf<MailboxLetterEntity>()
            var duplicates = 0
            var conflicts = 0
            for (incoming in drafts) {
                val incomingEnvelope = requireNotNull(incoming.mailboxEnvelope())
                require(incoming.source == MAILBOX_DRAFT_SOURCE &&
                    incomingEnvelope.lifecycle == MailboxLetterLifecycle.DRAFT &&
                    incomingEnvelope.authorId == actor)
                val prior = dao.getLetter(incoming.id)
                if (prior == null) {
                    dao.insert(incoming)
                    inserted += incoming
                    continue
                }
                val priorEnvelope = prior.mailboxEnvelope()
                val oldSource = priorEnvelope?.sourceDescriptor
                val newSource = requireNotNull(incomingEnvelope.sourceDescriptor)
                val sameSnapshot = priorEnvelope?.authorId == actor && oldSource?.contentHash != null &&
                    oldSource.contentHash == newSource.contentHash
                when {
                    sameSnapshot -> {
                        duplicates++
                        // A sent letter stays frozen. For drafts, rebind provenance without changing
                        // the user's local body, archive flag, or edit revision.
                        if (prior.source == MAILBOX_DRAFT_SOURCE && priorEnvelope != null) {
                            val merged = mergeMailboxSourceProvenance(oldSource, newSource, incomingEnvelope.updatedAt)
                            if (merged != oldSource) {
                                val rebound = prior.withMailboxEnvelope(priorEnvelope.copy(sourceDescriptor = merged))
                                check(dao.update(rebound) == 1)
                                before += prior
                                after += rebound
                            }
                        }
                    }
                    prior.source != MAILBOX_DRAFT_SOURCE ||
                        priorEnvelope?.lifecycle != MailboxLetterLifecycle.DRAFT ||
                        priorEnvelope.authorId != actor ||
                        priorEnvelope.localRevision > 0 -> conflicts++
                    else -> {
                        val merged = mergeMailboxSourceProvenance(oldSource, newSource, incomingEnvelope.updatedAt)
                        val updated = incoming.withMailboxEnvelope(incomingEnvelope.copy(sourceDescriptor = merged))
                        check(dao.update(updated) == 1)
                        before += prior
                        after += updated
                    }
                }
            }
            val snapshot = HistoricalAdditions(
                actor = actor,
                posts = emptyList(),
                letters = inserted,
                mailboxDraftUpdatesBefore = before,
                mailboxDraftUpdatesAfter = after,
                mailboxDraftStableIds = drafts.map { it.id },
                mailboxDraftDiscovered = discovered,
                mailboxDraftAccepted = drafts.size,
                mailboxDraftDuplicates = duplicates,
                mailboxDraftConflicts = conflicts,
                mailboxDraftFailed = failed,
            )
            snapshots.write(operation, snapshot)
            check(snapshots.read(operation) == snapshot)
            record(
                operation.toString(),
                actor,
                "historical_draft_import",
                null,
                "discovered=$discovered accepted=${drafts.size} inserted=${inserted.size} updated=${after.size} duplicates=$duplicates conflicts=$conflicts failed=$failed",
                executionSource,
            )
            MailboxDraftPersistenceResult(
                operation.toString(), inserted.size, after.size, duplicates, conflicts, drafts.map { it.id },
            )
        }
    }

    suspend fun mailboxDraftReceipt(actor: String, operationId: String): MailboxDraftImportReceipt {
        val id = UUID.fromString(operationId)
        require(db.daddyHomeDao().historicalReceipt(operationId, actor)?.action == "historical_draft_import")
        val snapshot = snapshots.read(id).also { check(it.actor == actor) }
        return MailboxDraftImportReceipt(
            operationId = operationId,
            discovered = snapshot.mailboxDraftDiscovered,
            accepted = snapshot.mailboxDraftAccepted,
            inserted = snapshot.letters.count { it.source == MAILBOX_DRAFT_SOURCE },
            updated = snapshot.mailboxDraftUpdatesAfter.size,
            duplicates = snapshot.mailboxDraftDuplicates,
            conflicts = snapshot.mailboxDraftConflicts,
            failed = snapshot.mailboxDraftFailed,
            stableIds = snapshot.mailboxDraftStableIds,
        )
    }

    suspend fun rollbackMailboxDrafts(
        actor: String,
        operationId: String,
        executionSource: String,
    ): MailboxDraftRollbackResult {
        val id = UUID.fromString(operationId)
        require(db.daddyHomeDao().historicalReceipt(operationId, actor)?.action == "historical_draft_import")
        return db.withTransaction {
            val undoId = "undo/$operationId"
            db.daddyHomeDao().historicalReceipt(undoId, actor)?.let {
                return@withTransaction MailboxDraftRollbackResult(undoId, 0, 0, 0)
            }
            val snapshot = snapshots.read(id).also { check(it.actor == actor) }
            val dao = db.mailboxLetterDao()
            var removed = 0
            var restored = 0
            var conflicts = 0
            snapshot.letters.filter { it.source == MAILBOX_DRAFT_SOURCE }.forEach { inserted ->
                val current = dao.getLetter(inserted.id)
                when {
                    current == null -> Unit
                    current == inserted -> {
                        removed += dao.removeUnchangedImport(
                            inserted.id, inserted.title, inserted.summary, inserted.salutation, inserted.body,
                            inserted.signature, inserted.unlockAt, inserted.writtenAt, inserted.source, inserted.sourceRef,
                        )
                    }
                    else -> conflicts++
                }
            }
            snapshot.mailboxDraftUpdatesBefore.zip(snapshot.mailboxDraftUpdatesAfter).forEach { (before, after) ->
                val current = dao.getLetter(after.id)
                when {
                    current == before -> Unit
                    current == after -> {
                        check(dao.update(before) == 1)
                        restored++
                    }
                    else -> conflicts++
                }
            }
            record(
                undoId,
                actor,
                "historical_draft_rollback",
                operationId,
                "removed=$removed restored=$restored conflicts=$conflicts",
                executionSource,
            )
            MailboxDraftRollbackResult(undoId, removed, restored, conflicts)
        }
    }

    // Preflight and commit use the same graph checks. Parents can appear after their children.
    private suspend fun planComments(
        posts: List<DynamicPostEntity>, comments: List<DynamicPostInteractionEntity>
    ): List<DynamicPostInteractionEntity> {
        val dao = db.dynamicPostDao()
        val incoming = posts.associateBy { it.id }
        val left = comments.associateBy { it.id }.toMutableMap()
        require(left.size == comments.size) { "DUPLICATE_COMMENT_ID" }
        val added = mutableListOf<DynamicPostInteractionEntity>()
        val resolved = mutableMapOf<String, DynamicPostInteractionEntity>()
        while (left.isNotEmpty()) {
            val next = left.values.firstOrNull { it.parentInteractionId?.let(left::containsKey) != true }
                ?: error("COMMENT_PARENT_CYCLE")
            val post = dao.getPost(next.postId) ?: incoming[next.postId]
            require(post != null && post.status == DynamicPostStatuses.PUBLISHED && post.deletedAt == null) {
                "POST_NOT_AVAILABLE"
            }
            next.parentInteractionId?.let { id ->
                val parent = resolved[id] ?: dao.getInteraction(id)
                require(parent != null && parent.deletedAt == null && parent.postId == next.postId &&
                    parent.type in setOf(DynamicPostInteractionTypes.COMMENT, DynamicPostInteractionTypes.REPLY)) {
                    "COMMENT_PARENT_NOT_AVAILABLE"
                }
            }
            val prior = dao.getInteraction(next.id)
            if (prior == null) added += next else {
                check(prior.copy(actorLabel = next.actorLabel) == next) { "COMMENT_ID_CONFLICT" }
            }
            resolved[next.id] = next
            left.remove(next.id)
        }
        return added
    }

    suspend fun scanComments(posts: List<DynamicPostEntity>, comments: List<DynamicPostInteractionEntity>) =
        db.withTransaction { planComments(posts, comments).size }

    private fun monthlyVersions(letters: List<MailboxLetterEntity>): List<MonthlyVersion> {
        require(letters.size == 12) { "需要完整的十二封生活信。" }
        return letters.map { letter ->
            require(letter.source == "monthly_life_letters" && letter.openedAt == null)
            val ref = Json.parseToJsonElement(requireNotNull(letter.sourceRef)).jsonObject
            require(ref["kind"]?.jsonPrimitive?.content == "MONTHLY_LIFE_LETTER")
            require(ref["timezone"]?.jsonPrimitive?.content == "Asia/Shanghai")
            MonthlyVersion(letter.unlockAt, ref.getValue("contentHash").jsonPrimitive.content)
        }.also { require(it.distinct().size == 12) { "生活信存在重复版本。" } }
    }

    private suspend fun alreadyImportedMonthly(row: MailboxLetterEntity, hash: String): Boolean {
        val dao = db.mailboxLetterDao()
        if (!dao.hasMonthlyVersion(row.unlockAt, hash)) return false
        check(dao.matchesMonthlyBody(row.unlockAt, hash, row.body)) { "生活信版本与原始字节不一致。" }
        return true
    }

    suspend fun countExistingMonthly(letters: List<MailboxLetterEntity>): Int = db.withTransaction {
        monthlyVersions(letters).zip(letters).count { (version, row) -> alreadyImportedMonthly(row, version.hash) }
    }

    /** Check recorded versions, including pre-existing rows. Neither verification nor rollback
     * eligibility calls open() or projects unopened content out of the mailbox. */
    suspend fun verifyMonthly(actor: String, operationId: String): MonthlyReceipt = db.withTransaction {
        val id = UUID.fromString(operationId)
        require(db.daddyHomeDao().historicalReceipt(id.toString(), actor)?.action == "historical_import")
        val snapshot = snapshots.read(id)
        check(snapshot.actor == actor)
        val rolledBack = db.daddyHomeDao().historicalReceipt("undo/$id", actor) != null
        monthlyReceipt(snapshot, rolledBack)
    }

    private suspend fun monthlyReceipt(snapshot: HistoricalAdditions, rolledBack: Boolean): MonthlyReceipt {
        val pin = requireNotNull(snapshot.monthlyPin) { "请使用生活信导入批次。" }
        val versions = snapshot.monthlyVersions
        val dao = db.mailboxLetterDao()
        val verified = versions.count { dao.hasMonthlyVersion(it.unlockAt, it.hash) }
        val reversible = !rolledBack && snapshot.letters.isNotEmpty() && snapshot.letters.all { row ->
            !db.objectReferenceDao().referencesImportedObject(InfoSetObjectTypes.MAILBOX_APP, row.id) &&
                dao.canRollbackMonthly(row.id, row.unlockAt, row.writtenAt, row.sourceRef, row.title, row.summary, row.body)
        }
        return MonthlyReceipt(
            pin, versions.size, snapshot.letters.size, versions.size - snapshot.letters.size, verified,
            versions.map { it.unlockAt }, rolledBack, reversible,
        )
    }

    suspend fun apply(actor: String, posts: List<DynamicPostEntity>, letters: List<MailboxLetterEntity>,
                      objects: Map<String, List<DynamicPostObjectDraft>> = emptyMap(),
                      comments: List<DynamicPostInteractionEntity> = emptyList(),
                      monthlyPin: String? = null,
                      life: NativeReceipt? = null): HistoricalImportResult {
        val versions = if (monthlyPin == null) emptyList() else {
            require(monthlyPin.isNotBlank() && posts.isEmpty() && comments.isEmpty() && objects.isEmpty())
            monthlyVersions(letters)
        }
        require(objects.keys.all { key -> posts.any { it.id == key } })
        val operation = UUID.randomUUID()
        return db.withTransaction {
            val additions = planComments(posts, comments)
            val newPosts = mutableListOf<DynamicPostEntity>()
            val newLetters = mutableListOf<MailboxLetterEntity>()
            val reused = mutableMapOf<String, String>()
            val addedObjects = mutableMapOf<String, List<DynamicPostObjectEntity>>()
            val sourceUpdatesBefore = mutableListOf<DynamicPostEntity>()
            val sourceUpdatesAfter = mutableListOf<DynamicPostEntity>()
            for (post in posts) {
                val refs = objects[post.id].orEmpty().mapIndexed { index, draft ->
                    require(draft.kind.isNotBlank() && draft.ref.isNotBlank())
                    val key = UUID.nameUUIDFromBytes("historical-object/${post.id}/$index".toByteArray(Charsets.UTF_8))
                    DynamicPostObjectEntity(key.toString(), post.id, draft.kind, draft.ref, draft.label,
                        draft.payloadJson, index, post.createdAt)
                }
                require(post.status == DynamicPostStatuses.PUBLISHED && post.publishedAt != null && (!post.body.isNullOrBlank() || refs.isNotEmpty()))
                val prior = db.dynamicPostDao().getPost(post.id)
                if (prior == null) {
                    db.dynamicPostDao().insertPostWithObjects(post, refs)
                    if (refs.isNotEmpty()) addedObjects[post.id] = refs
                    newPosts += post
                } else {
                    check(prior.originalText == post.originalText && prior.originalCreatedAt == post.originalCreatedAt &&
                        prior.publishedAt == post.publishedAt && prior.authorId == post.authorId &&
                        prior.sourceKind == post.sourceKind &&
                        db.dynamicPostDao().getObjects(post.id) == refs) { "相同来源 ID 的动态内容有冲突" }
                    val relocatedRef = mergeHistoricalPostSourceRef(prior.sourceRef, post.sourceRef)
                    if (relocatedRef != prior.sourceRef) {
                        val relocated = prior.copy(sourceRef = relocatedRef)
                        check(db.dynamicPostDao().updatePost(relocated) == 1)
                        sourceUpdatesBefore += prior
                        sourceUpdatesAfter += relocated
                    }
                }
            }
            for (comment in additions) db.dynamicPostDao().insertPublishedComment(comment)
            for (letter in letters) {
                require(letter.openedAt == null && letter.source != "user_sent")
                val original = db.manualLetterFor(letter)
                if (original != null) {
                    reused[letter.id] = original
                    continue
                }
                val hash = letter.sourceRef?.let { runCatching { Json.parseToJsonElement(it).jsonObject["contentHash"]?.jsonPrimitive?.content }.getOrNull() }
                val exists = if (letter.source == "monthly_life_letters" && hash != null) {
                    alreadyImportedMonthly(letter, hash)
                } else {
                    db.mailboxLetterDao().hasImported(letter.id, letter.source, letter.unlockAt, hash)
                }
                if (!exists) {
                    db.mailboxLetterDao().insert(letter)
                    if (life != null && GitLetterKey.parse(letter.sourceRef) != null) {
                        letterHand.link(actor, operation.toString(), letter.id)
                    }
                    newLetters += letter
                } else if (letter.source == "historical_letter") {
                    val author = Json.parseToJsonElement(requireNotNull(letter.sourceRef)).jsonObject.getValue("author").jsonPrimitive.content
                    check(db.mailboxLetterDao().matchesHistorical(letter.id, letter.title, letter.body, letter.writtenAt,
                        letter.unlockAt, letter.signature, letter.salutation, letter.summary, author)) {
                        "相同来源 ID 的信件有不同内容，已保留原件"
                    }
                }
            }
            val snapshot = HistoricalAdditions(
                actor = actor,
                posts = newPosts,
                comments = additions,
                monthlyPin = monthlyPin,
                life = life,
                monthlyVersions = versions,
                letters = newLetters,
                reusedLetters = reused,
                objects = addedObjects,
                postSourceUpdatesBefore = sourceUpdatesBefore,
                postSourceUpdatesAfter = sourceUpdatesAfter,
            )
            val count = newPosts.size + newLetters.size
            val duplicates = posts.size + letters.size - count
            record(operation.toString(), actor, "historical_import", null,
                "inserted=$count existing=$duplicates commentsInserted=${additions.size} commentsExisting=${comments.size - additions.size} commentsFailed=0 sourceRelocated=" + sourceUpdatesAfter.size)
            // Verify the complete batch while a failed read-back can still abort every insert.
            // The same actor-scoped receipt remains usable for explicit verification or undo.
            val receipt = monthlyPin?.let {
                check(db.daddyHomeDao().historicalReceipt(operation.toString(), actor)?.action == "historical_import")
                monthlyReceipt(snapshot, rolledBack = false).also {
                    check(it.verified == versions.size && (count == 0 || it.rollbackAvailable))
                }
            }
            // Never leave a snapshot for a rejected batch. The rollback data must also round-trip
            // before the mailbox and its audit row can commit.
            try {
                snapshots.write(operation, snapshot)
                check(snapshots.read(operation) == snapshot)
            } catch (failure: Exception) {
                runCatching { snapshots.discard(operation) }
                throw failure
            }
            HistoricalImportResult(operation.toString(), count, duplicates, sourceUpdatesAfter.size,
                additions.size, comments.size - additions.size, receipt)
        }
    }

    suspend fun verifyLife(actor: String, operation: String): JsonObject = db.withTransaction {
        val id = UUID.fromString(operation)
        check(db.daddyHomeDao().historicalReceipt(id.toString(), actor)?.action == "historical_import")
        val saved = snapshots.read(id)
        check(saved.actor == actor)
        val receipt = checkNotNull(saved.life)
        val undone = db.daddyHomeDao().historicalReceipt("undo/$id", actor) != null
        val archived = saved.letters.filter { letterHand.archived(actor, id.toString(), it.id) }.map { it.id }.toSet()
        if (!undone) {
            receipt.verifyNative(db)
            for (original in saved.reusedLetters.values) {
                check(db.mailboxLetterDao().getReferenceAvailability(original) != null) { "原信已变化，请核对迁入记录" }
            }
            for (post in saved.posts) {
                check(db.dynamicPostDao().getPost(post.id) == post)
                check(db.dynamicPostDao().getObjects(post.id) == saved.objects[post.id].orEmpty())
            }
            for (item in saved.comments) check(db.dynamicPostDao().getInteraction(item.id) == item)
            for (letter in saved.letters) {
                if (letter.id in archived) {
                    check(db.mailboxLetterDao().getReferenceAvailability(letter.id) == null)
                    continue
                }
                check(db.mailboxLetterDao().hasImported(letter.id, letter.source, letter.unlockAt, null))
            }
        }
        buildJsonObject {
            put("operationId", operation)
            put("status", if (undone) "rolled_back" else "verified")
            put("files", receipt.files)
            put("individuallyArchived", archived.size)
            if (!undone) put("letterTargets", buildJsonArray {
                for (letter in saved.letters.filter { GitLetterKey.parse(it.sourceRef) != null }) add(buildJsonObject {
                    put("objectId", letter.id)
                    put("objectRef", letterRef(letter.id).stableKey)
                    put("archived", letter.id in archived)
                    put("action", "letter_preview")
                })
                for ((alias, original) in saved.reusedLetters) add(buildJsonObject {
                    put("sourceAlias", alias)
                    put("objectId", original)
                    put("objectRef", letterRef(original).stableKey)
                    put("status", "existing")
                })
            })
            put("scanHash", receipt.hash)
            put("inserted", saved.posts.size + saved.letters.size + saved.comments.size + receipt.inserted)
        }
    }

    suspend fun rollback(actor: String, operation: String): Int = db.withTransaction {
        val id = UUID.fromString(operation)
        check(db.daddyHomeDao().historicalReceipt(id.toString(), actor)?.action == "historical_import")
        val undo = "undo/$id"
        db.daddyHomeDao().historicalReceipt(undo, actor)?.let { return@withTransaction 0 }
        val snapshot = snapshots.read(id)
        check(snapshot.actor == actor)
        snapshot.life?.undoNative(db)
        var sourceRestored = 0
        snapshot.postSourceUpdatesBefore.zip(snapshot.postSourceUpdatesAfter).forEach { (before, after) ->
            val current = db.dynamicPostDao().getPost(after.id)
            when {
                current == before -> Unit
                current == after -> {
                    check(db.dynamicPostDao().updatePost(before) == 1)
                    sourceRestored++
                }
                else -> error("动态来源在导入后已有修改，已保留现状")
            }
        }
        for (row in snapshot.comments.asReversed()) {
            check(db.dynamicPostDao().getInteraction(row.id) == row &&
                db.dynamicPostDao().removeHistoricalComment(row.id) == 1) { "评论已变化或有后续回复，已保留整批" }
        }
        for (post in snapshot.posts) {
            check(db.dynamicPostDao().getObjects(post.id) == snapshot.objects[post.id].orEmpty()) { "动态对象引用已变化" }
            if (!snapshot.objects[post.id].isNullOrEmpty()) db.dynamicPostDao().deleteObjects(post.id)
            check(db.dynamicPostDao().getPost(post.id) == post &&
                !db.objectReferenceDao().referencesImportedObject(InfoSetObjectTypes.NOW_APP, post.id) &&
                db.dynamicPostDao().removeUnreferencedImport(post.id) == 1) { "动态已有修改或互动，已保留整批" }
        }
        val removable = snapshot.letters.filterNot { letterHand.archived(actor, id.toString(), it.id) }
        for (letter in removable) {
            check(!db.sourceMigrationDao().targetsLetter(letterRef(letter.id).stableKey)) { "信箱仍有迁入来源引用" }
            check(!db.objectReferenceDao().referencesImportedObject(InfoSetObjectTypes.MAILBOX_APP, letter.id))
            check(db.mailboxLetterDao().removeUnchangedImport(letter.id, letter.title, letter.summary,
                letter.salutation, letter.body, letter.signature, letter.unlockAt, letter.writtenAt,
                letter.source, letter.sourceRef) == 1) { "信件已打开或有修改，已保留整批" }
        }
        val removed = snapshot.posts.size + removable.size + snapshot.comments.size + (snapshot.life?.inserted ?: 0)
        record(undo, actor, "historical_rollback", operation,
            "removed=$removed sourceRestored=" + sourceRestored)
        removed
    }

    private fun mergeHistoricalPostSourceRef(previous: String?, incoming: String?): String? {
        if (incoming == null || incoming == previous) return previous ?: incoming
        val next = runCatching { Json.parseToJsonElement(incoming).jsonObject }.getOrNull() ?: return incoming
        val old = previous?.let { runCatching { Json.parseToJsonElement(it).jsonObject }.getOrNull() }
        val oldExternal = old?.get("externalId")?.jsonPrimitive?.contentOrNull
        val nextExternal = next["externalId"]?.jsonPrimitive?.contentOrNull
        if (oldExternal != null && nextExternal != null) {
            require(oldExternal == nextExternal) { "Historical post externalId changed during source relocation" }
        }
        val locations = linkedSetOf<String>()
        val history = linkedSetOf<JsonObject>()
        fun snapshot(obj: JsonObject): JsonObject = buildJsonObject {
            obj.forEach { (key, value) ->
                if (key != "locationHistory" && key != "sourceHistory") put(key, value)
            }
        }
        fun collect(obj: JsonObject?) {
            obj ?: return
            obj["locationHistory"]?.let { value ->
                runCatching { value.jsonArray }.getOrNull()?.forEach { item ->
                    item.jsonPrimitive.contentOrNull?.takeIf(String::isNotBlank)?.let(locations::add)
                }
            }
            obj["sourceHistory"]?.let { value ->
                runCatching { value.jsonArray }.getOrNull()?.forEach { item ->
                    runCatching { item.jsonObject }.getOrNull()?.let(history::add)
                }
            }
            obj["location"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)?.let(locations::add)
            history += snapshot(obj)
        }
        collect(old)
        collect(next)
        return buildJsonObject {
            old?.forEach { (key, value) ->
                if (key != "locationHistory" && key != "sourceHistory") put(key, value)
            }
            next.forEach { (key, value) ->
                if (key != "locationHistory" && key != "sourceHistory") put(key, value)
            }
            if (locations.size > 1) put("locationHistory", JsonArray(locations.map(::JsonPrimitive)))
            if (history.size > 1) put("sourceHistory", JsonArray(history.toList()))
        }.toString()
    }

    private suspend fun record(
        id: String,
        actor: String,
        action: String,
        target: String?,
        counts: String,
        executionSource: String = if (actor == INFOSET_USER_ACTOR_ID) "UI" else "CHAT_TOOL",
    ) {
        db.daddyHomeDao().upsertAuditEvent(ActorAuditEventEntity(id = id, actorId = actor, action = action,
            executionSource = executionSource, targetRef = target, result = "SUCCEEDED",
            detail = counts, occurredAt = System.currentTimeMillis()))
    }
}

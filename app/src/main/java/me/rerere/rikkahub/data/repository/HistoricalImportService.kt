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
)

@Serializable
private data class LetterCorrection(val actor: String, val batch: String, val letterId: String,
    val source: String, val before: HistoricalLetterMetadata, val after: HistoricalLetterMetadata)

internal data class HistoricalImportResult(val operationId: String, val inserted: Int, val duplicates: Int)

internal class HistoricalImportService(private val db: AppDatabase, directory: File) {
    private val snapshots = EncryptedSnapshotStore(directory, HistoricalAdditions.serializer())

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

    suspend fun apply(actor: String, posts: List<DynamicPostEntity>, letters: List<MailboxLetterEntity>,
                      objects: Map<String, List<DynamicPostObjectDraft>> = emptyMap()): HistoricalImportResult {
        require(objects.keys.all { key -> posts.any { it.id == key } })
        val operation = UUID.randomUUID()
        return db.withTransaction {
            val newPosts = mutableListOf<DynamicPostEntity>()
            val newLetters = mutableListOf<MailboxLetterEntity>()
            val addedObjects = mutableMapOf<String, List<DynamicPostObjectEntity>>()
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
                        db.dynamicPostDao().getObjects(post.id) == refs) { "相同来源 ID 的动态内容有冲突" }
                }
            }
            for (letter in letters) {
                require(letter.openedAt == null && letter.source != "user_sent")
                val hash = letter.sourceRef?.let { runCatching { Json.parseToJsonElement(it).jsonObject["contentHash"]?.jsonPrimitive?.content }.getOrNull() }
                if (!db.mailboxLetterDao().hasImported(letter.id, letter.source, letter.unlockAt, hash)) {
                    db.mailboxLetterDao().insert(letter)
                    newLetters += letter
                } else if (letter.source == "historical_letter") {
                    val author = Json.parseToJsonElement(requireNotNull(letter.sourceRef)).jsonObject.getValue("author").jsonPrimitive.content
                    check(db.mailboxLetterDao().matchesHistorical(letter.id, letter.title, letter.body, letter.writtenAt,
                        letter.unlockAt, letter.signature, letter.salutation, letter.summary, author)) {
                        "相同来源 ID 的信件有不同内容，已保留原件"
                    }
                }
            }
            val snapshot = HistoricalAdditions(actor, newPosts, newLetters, addedObjects)
            snapshots.write(operation, snapshot)
            check(snapshots.read(operation) == snapshot)
            val count = newPosts.size + newLetters.size
            val duplicates = posts.size + letters.size - count
            record(operation.toString(), actor, "historical_import", null, "inserted=$count existing=$duplicates")
            HistoricalImportResult(operation.toString(), count, duplicates)
        }
    }

    suspend fun rollback(actor: String, operation: String): Int = db.withTransaction {
        val id = UUID.fromString(operation)
        check(db.daddyHomeDao().historicalReceipt(id.toString(), actor)?.action == "historical_import")
        val undo = "undo/$id"
        db.daddyHomeDao().historicalReceipt(undo, actor)?.let { return@withTransaction 0 }
        val snapshot = snapshots.read(id)
        check(snapshot.actor == actor)
        for (post in snapshot.posts) {
            check(db.dynamicPostDao().getObjects(post.id) == snapshot.objects[post.id].orEmpty()) { "动态对象引用已变化" }
            if (!snapshot.objects[post.id].isNullOrEmpty()) db.dynamicPostDao().deleteObjects(post.id)
            check(db.dynamicPostDao().getPost(post.id) == post &&
                !db.objectReferenceDao().referencesImportedObject(InfoSetObjectTypes.NOW_APP, post.id) &&
                db.dynamicPostDao().removeUnreferencedImport(post.id) == 1) { "动态已有修改或互动，已保留整批" }
        }
        for (letter in snapshot.letters) {
            check(!db.objectReferenceDao().referencesImportedObject(InfoSetObjectTypes.MAILBOX_APP, letter.id))
            check(db.mailboxLetterDao().removeUnchangedImport(letter.id, letter.title, letter.summary,
                letter.salutation, letter.body, letter.signature, letter.unlockAt, letter.writtenAt,
                letter.source, letter.sourceRef) == 1) { "信件已打开或有修改，已保留整批" }
        }
        val removed = snapshot.posts.size + snapshot.letters.size
        record(undo, actor, "historical_rollback", operation, "removed=$removed")
        removed
    }

    private suspend fun record(id: String, actor: String, action: String, target: String?, counts: String) {
        db.daddyHomeDao().upsertAuditEvent(ActorAuditEventEntity(id = id, actorId = actor, action = action,
            executionSource = if (actor == INFOSET_USER_ACTOR_ID) "UI" else "CHAT_TOOL",
            targetRef = target, result = "SUCCEEDED", detail = counts, occurredAt = System.currentTimeMillis()))
    }
}

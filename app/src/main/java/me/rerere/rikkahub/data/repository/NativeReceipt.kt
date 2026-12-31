package me.rerere.rikkahub.data.repository

import java.util.UUID
import kotlinx.serialization.Serializable
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.*

@Serializable
internal data class NativeChange(
    val before: SourceObjectEntity?,
    val after: SourceObjectEntity,
    val operation: String?,
    val book: ReadingItemEntity? = null,
    val priorBook: ReadingItemEntity? = null,
    val member: LifeRandomPoolMemberEntity? = null,
)

@Serializable
internal data class NativeReceipt(
    val hash: String,
    val files: Int,
    val changes: List<NativeChange>,
    val seriesBefore: Map<String, ReadingSeriesEntity?>,
    val seriesAfter: Map<String, ReadingSeriesEntity>,
) {
    val inserted get() = changes.count { it.operation != null }
}

internal suspend fun NativeReceipt.verifyNative(db: AppDatabase) {
    val store = SourceMigrationStore(db)
    for (change in changes) {
        val obj = change.after
        val row = checkNotNull(db.sourceMigrationDao().getObject(obj.objectId))
        check(row.documentVersion == obj.documentVersion && row.contentSha256 == obj.contentSha256)
        check(store.verifyStoredSnapshot(obj.objectId, obj.documentVersion))
        change.book?.let { item ->
            val live = checkNotNull(db.readingDao().getItem(item.readingItemId))
            check(live.sourceObjectId == obj.objectId && live.documentVersion == obj.documentVersion)
            if (item.seriesId != null) check(db.readingDao().seriesMembers(item.seriesId).any {
                it.readingItemId == item.readingItemId && it.orderIndex == item.seriesOrder
            })
        }
        change.member?.let { check(it in db.lifeRandomDao().membersForSource(obj.objectId)) }
    }
}

// All changes, including checks for later activity, run inside HistoricalImportService's Room transaction.
internal suspend fun NativeReceipt.undoNative(db: AppDatabase) {
    val read = db.readingDao()
    val source = db.sourceMigrationDao()
    for ((key, row) in seriesAfter) check(read.getSeries(key) == row)
    for (change in changes.asReversed()) {
        val obj = change.after
        if (change.before == obj) continue
        check(source.getObject(obj.objectId) == obj)
        if (change.operation != null) {
            change.book?.let { item ->
                val id = item.readingItemId
                check(read.getItem(id) == item)
                check(!db.objectReferenceDao().referencesImportedObject(InfoSetObjectTypes.READING_APP, id))
                check(read.removeUnusedImport(id) == 1)
                item.seriesId?.let { series -> check(read.removeImportMember(series, id) == 1) }
            }
            change.member?.let {
                check(it in db.lifeRandomDao().membersForSource(obj.objectId))
                check(db.lifeRandomDao().removeUndrawnImport(it.poolId, obj.objectId) == 1)
            }
            SourceMigrationStore(db).rollback(change.operation)
        } else {
            change.priorBook?.let {
                check(read.getItem(it.readingItemId) == change.book)
                read.upsertItem(it)
            }
            source.upsertObject(checkNotNull(change.before))
        }
    }
    for ((key, row) in seriesBefore) {
        if (row == null) check(read.removeEmptyImportSeries(key) == 1) else read.upsertSeries(row)
    }
}

internal class NativeLifeWriter(
    private val db: AppDatabase,
    private val reading: ReadingRepository,
    private val tree: Map<String, String>,
) {
    private val source = db.sourceMigrationDao()
    private val read = db.readingDao()
    private val changes = mutableListOf<NativeChange>()
    private val series = mutableMapOf<String, ReadingSeriesEntity?>()

    suspend fun add(file: SourceInspection, desc: LifeDescription) {
        val front = file.frontmatter?.infosetId
        val old = source.objectsForBinding(file.bindingId)
        val atPath = old.filter { it.currentPath == file.path }
        check(atPath.size <= 1)
        val byPath = atPath.singleOrNull()
        val moves = old.filter { it.currentPath !in tree && it.blobSha == file.blobSha }
        val prior = when {
            front != null -> source.getObject(front)
            byPath != null -> byPath
            moves.isEmpty() -> null
            else -> {
                check(moves.size == 1 && tree.values.count { it == file.blobSha } == 1)
                moves.single()
            }
        }
        val id = front ?: prior?.objectId ?: UUID.randomUUID().toString()
        check(changes.none { it.after.objectId == id })
        check(byPath == null || byPath.objectId == id)
        val isBook = desc.target == LifeMigrationTargets.READING
        val existing = read.getItemBySource(id)
        if (prior != null) {
            check(prior.sourceBindingId == file.bindingId && prior.conflictState == null)
            check(prior.currentPath == file.path || prior.currentPath !in tree)
            // Leave edited or pre-existing objects alone. A change is not evidence of a second work.
            if (prior.documentVersion > 0) {
                check(prior.contentSha256 == file.contentSha256 && prior.targetKind == desc.target)
                check(if (isBook) existing != null else db.lifeRandomDao().membersForSource(id).isNotEmpty())
            }
        }
        val result = SourceMigrationStore(db).importSnapshot(
            SourceSnapshotInput(id, file.bindingId, file.sourceRepo, file.path, file.revision, file.blobSha,
                file.bytes, file.sourceKind, desc.target,
                if (front == null) SourceIdentityKinds.SIDECAR else SourceIdentityKinds.FRONTMATTER, file.contentSha256),
            allowRelocation = prior != null && prior.currentPath != file.path,
        )
        if (!result.inserted && prior?.currentPath == file.path) {
            // A duplicate must not invalidate the original rollback receipt by touching its timestamps.
            source.upsertObject(checkNotNull(prior))
        }
        if (isBook) {
            if (result.inserted) {
                check(existing == null)
                val group = desc.series?.takeIf { lifeVolume(file.path) == null }?.let {
                    "life:" + UUID.nameUUIDFromBytes((file.bindingId + "\u0000" + it).toByteArray())
                }
                val before = read.importSeriesSnapshot().associateBy { it.seriesId }
                val item = reading.materializeSourceObject(id, desc.title, desc.author, group, desc.series, desc.order)
                item.seriesId?.let { key -> if (key !in series) series[key] = before[key] }
                check(source.setTarget(id, desc.target, readingItemRef(item.readingItemId).stableKey, System.currentTimeMillis()) == 1)
            } else if (existing != null && prior?.currentPath != file.path && existing.sourcePath != file.path) {
                read.upsertItem(existing.copy(sourcePath = file.path))
            }
        } else if (result.inserted) {
            check(db.lifeRandomDao().membersForSource(id).isEmpty())
            LifeRandomRepository(db).routeImported(id, desc.target)
        }
        changes += NativeChange(
            prior, checkNotNull(source.getObject(id)), result.operationId,
            if (isBook) checkNotNull(read.getItemBySource(id)) else null, existing,
            if (!isBook) db.lifeRandomDao().membersForSource(id).single() else null,
        )
    }

    suspend fun receipt(hash: String, count: Int) = NativeReceipt(
        hash, count, changes, series, series.keys.associateWith { checkNotNull(read.getSeries(it)) }
    )
}

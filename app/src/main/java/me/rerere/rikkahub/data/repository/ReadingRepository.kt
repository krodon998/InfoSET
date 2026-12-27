package me.rerere.rikkahub.data.repository

import android.content.Context
import androidx.room.withTransaction
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import me.rerere.document.EpubParser
import me.rerere.document.PdfParser
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.*

internal fun authoredSource(actor: String, request: String, target: String, text: String): SourceSnapshotInput {
    require(actor.isNotBlank() && request.matches(Regex("[a-zA-Z0-9_-]{1,100}"))) { "请提供稳定的 request_id" }
    val binding = "infoset:author:$actor:$target"
    val id = "authored-" + UUID.nameUUIDFromBytes("$binding/$request".toByteArray())
    val bytes = if (target == "reading") readingTextBytes(text, chapterTool = true) else {
        require(text.isNotBlank() && text.length <= 200_000)
        text.toByteArray()
    }
    val hash = sourceSha256(bytes)
    return SourceSnapshotInput(id, binding, "infoset://author/$actor", "$target/$id.md",
        "local:$hash", hash, bytes, "markdown", target, SourceIdentityKinds.SIDECAR, hash)
}


data class ReadingDocument(val item: ReadingItemEntity, val documentVersion: Int, val sections: List<ReadingSection>)
data class ReadingSyncResult(val imported: Int, val updated: Int, val skipped: Int)
data class ReadingMigrationResult(
    val discovered: Int,
    val imported: Int,
    val updated: Int,
    val skipped: Int,
    val failedPaths: List<String>,
)

private val KnownReadingMigrationRoots = listOf(
    "档案馆/成人创作/隐秘许可/",
    "档案馆/成人创作/待回收原文/",
    "档案馆/5.6Sol留存/待迁入生活内容/小说/",
    "档案馆/文游/",
)

private data class ReadingSeriesRule(val id: String, val title: String, val pathMarker: String)
private val BuiltInReadingSeries = listOf(
    ReadingSeriesRule("aire-memory:rebellion", "反叛篇", "反叛篇/"),
    ReadingSeriesRule("aire-memory:bad-student-good-teacher", "坏学生和好老师", "坏学生和好老师/"),
)

fun readingItemIdForSource(sourceObjectId: String): String = "reading:" + sourceObjectId
fun readingItemRef(itemId: String): ObjectRef =
    ObjectRef(InfoSetObjectTypes.READING_APP, InfoSetObjectTypes.READING_ITEM, itemId)

class ReadingRepository(
    private val context: Context,
    private val db: AppDatabase,
    private val sourceMigration: SourceMigrationRepository?,
) {
    internal constructor(context: Context, db: AppDatabase) : this(context, db, null)

    private val dao = db.readingDao()
    private val sourceDao = db.sourceMigrationDao()
    private val library = ReadingSeriesStore(db)

    fun observeMarks(item: String, version: Int, partner: String) =
        dao.observeMarks(item,version,INFOSET_USER_ACTOR_ID,partner)
    fun shelfMarks(partner: String) = dao.shelfMarks(INFOSET_USER_ACTOR_ID, partner)
    suspend fun volumeBytes(item: ReadingItemEntity) = dao.volumeBytes(item.sourceObjectId, item.documentVersion)

    private fun SourceDocumentVersionEntity.verifiedText(): String {
        require(sourceKind == "markdown" || sourceKind == "text") { "仅支持读取 Markdown 或 TXT 原文" }
        check(byteCount == bytes.size.toLong() && contentSha256.equals(sourceSha256(bytes), ignoreCase = true)) {
            "原文长度或内容校验失败，请核对来源与版本"
        }
        return decodeReadingText(bytes)
    }

    private suspend fun originalVersion(book: ReadingItemEntity, version: Int): SourceDocumentVersionEntity {
        require(version > 0) { "document_version 必须为正整数" }
        require(book.sourceKind == "markdown" || book.sourceKind == "text") { "仅支持读取 Markdown 或 TXT 原文" }
        return requireNotNull(sourceDao.getVersion(book.sourceObjectId, version)) { "找不到指定版本的原文" }
    }

    suspend fun editableText(book: ReadingItemEntity): String? =
        if (book.sourceKind in setOf("markdown", "text")) {
            originalVersion(book, book.documentVersion).verifiedText()
        } else null

    /** Resolve a registered shelf item, never a path. A continuation must name its original revision. */
    internal suspend fun readOriginal(
        itemId: String, version: Int? = null, offset: Int = 0, maxChars: Int = DEFAULT_ORIGINAL_PAGE,
    ): ReadingOriginalPage = withContext(Dispatchers.IO) {
        require(offset == 0 || version != null) { "续读请沿用首页的 document_version" }
        val book = requireNotNull(dao.getItem(itemId)) { "找不到指定的书架条目" }
        val source = originalVersion(book, version ?: book.documentVersion)
        val text = source.verifiedText()
        ReadingOriginalPage(book.readingItemId, source.documentVersion, offset, text.readingSlice(offset, maxChars),
            text.length, source.byteCount, source.contentSha256)
    }

    suspend fun editBook(book: ReadingItemEntity, title: String, author: String, body: String?,
                         before: Set<String>, after: Set<String>) = db.withTransaction {
        val current = requireNotNull(dao.getItem(book.readingItemId)) { "该条目已不存在" }
        require(current == book) { "书籍已更新，请重新打开后再编辑" }
        require(title.isNotBlank()) { "标题不能为空" }
        var version = current.documentVersion
        if (body != null && body != editableText(current)) {
            val bytes = readingTextBytes(body, chapterTool = false)
            version = requireNotNull(sourceMigration) { "原文版本服务不可用" }
                .saveReadingEdition(current.sourceObjectId, version, bytes)
        }
        val edited = current.copy(title = title.trim(), author = author.trim().ifEmpty { null },
            documentVersion = version, updatedAt = System.currentTimeMillis())
        dao.upsertItem(edited)
        verifyReadingWrite(edited, body)
        if (before != after) changeMyBookClassifications(current.readingItemId, before, after)
    }

    private suspend fun verifyReadingWrite(item: ReadingItemEntity, body: String?) {
        check(dao.getItem(item.readingItemId) == item) { "写入后的章节信息不一致，操作已撤回" }
        if (body != null) {
            check(editableText(item) == body) { "写入后的正文与原文不一致，操作已撤回" }
        }
    }

    fun observeItems(): Flow<List<ReadingItemEntity>> = dao.observeItems()
    fun observeSeries(): Flow<List<ReadingSeriesEntity>> = dao.observeSeries()
    internal fun observeSeriesActivity() =
        dao.observeSeriesActivity(removedReadingGroupId(INFOSET_USER_ACTOR_ID)).distinctUntilChanged()
    fun observeGroups(): Flow<List<ReadingGroupEntity>> = dao.observeGroups()
    fun observeGroupedIds() = dao.observeGroupedItems().map { it.toSet() }
    internal fun observeOwnedGroupMemberships(actor: String) = dao.observeOwnedGroupMemberships(actor)

    internal data class BookClassificationSnapshot(
        val ownGroups: List<ReadingGroupEntity>,
        val selected: Set<String>,
        val otherGroups: List<ReadingGroupEntity>,
    )

    /** Classification follows the whole visible book, not whichever chapter represents its card. */
    private suspend fun classifiableBookIds(itemId: String): List<String> {
        val book = requireNotNull(dao.getItem(itemId)) { "该条目已不存在" }
        val removed = dao.groupMembers(removedReadingGroupId(INFOSET_USER_ACTOR_ID)).mapTo(hashSetOf()) { it.readingItemId }
        require(itemId !in removed) { "请先恢复书籍再修改分类" }
        return (book.seriesId?.let { id -> dao.seriesMembers(id).map { it.readingItemId } }.orEmpty() + itemId)
            .distinct().filter { it !in removed }
    }

    internal suspend fun bookClassifications(itemId: String): BookClassificationSnapshot = db.withTransaction {
        val ids = classifiableBookIds(itemId).toSet()
        val groups = dao.groupsNow()
        val selected = groups.filter { group -> dao.groupMembers(group.groupId).any { it.readingItemId in ids } }
        BookClassificationSnapshot(
            ownGroups = groups.filter { it.ownerActorId == INFOSET_USER_ACTOR_ID },
            selected = selected.filter { it.ownerActorId == INFOSET_USER_ACTOR_ID }.mapTo(hashSetOf()) { it.groupId },
            otherGroups = selected.filter { it.ownerActorId != INFOSET_USER_ACTOR_ID },
        )
    }

    /** Classification-only save does not touch the book record, edition, or any foreign links. */
    internal suspend fun updateMyBookClassifications(itemId: String, before: Set<String>, after: Set<String>) =
        db.withTransaction { changeMyBookClassifications(itemId, before, after) }

    private suspend fun changeMyBookClassifications(itemId: String, before: Set<String>, after: Set<String>) {
        val ids = classifiableBookIds(itemId)
        val groups = dao.groupsNow().filter { it.ownerActorId == INFOSET_USER_ACTOR_ID }
        val allowed = groups.mapTo(hashSetOf()) { it.groupId }
        require(allowed.containsAll(before) && allowed.containsAll(after)) { "只能管理自己的分类" }
        val idSet = ids.toSet()
        suspend fun membership() = groups.filter { group ->
            dao.groupMembers(group.groupId).any { it.readingItemId in idSet }
        }.mapTo(hashSetOf()) { it.groupId }
        check(membership() == before) { "分类已变化，请重新打开书籍后再编辑" }
        for (group in before - after) changeMemberships(group, ids, included = false)
        for (group in after - before) changeMemberships(group, ids, included = true)
        check(membership() == after) { "分类保存后核对失败，已撤回本次修改" }
    }

    /** Permission and edition existence only; do not open the book merely to share its pointer. */
    suspend fun canShareReference(id: String, version: Int, actorId: String): Boolean = db.withTransaction {
        if (id.isBlank() || version <= 0 || actorId.isBlank()) return@withTransaction false
        val row = dao.getItem(id) ?: return@withTransaction false
        if (listOf(INFOSET_USER_ACTOR_ID, actorId).distinct().any { actor ->
                dao.groupMembers(removedReadingGroupId(actor)).any { it.readingItemId == id }
            }) return@withTransaction false
        dao.volumeBytes(row.sourceObjectId, version) != null
    }

    fun observeRemovedIds(actorId: String): Flow<Set<String>> =
        dao.observeGroupItemIds(removedReadingGroupId(actorId), actorId).map { it.toSet() }

    internal suspend fun listSharedRemoved(actor: String, offset: Int = 0, limit: Int = 30): SharedRemovedPage {
        require(actor.isNotBlank()) { "缺少当前读者身份" }
        val owner = INFOSET_USER_ACTOR_ID
        return sharedRemovedPage(offset, limit) { size, start ->
            dao.sharedRemoved(removedReadingGroupId(owner), owner, actor, "infoset:author:$actor:reading", size, start)
        }
    }

    fun observeGroupItemIds(groupId: String): Flow<Set<String>> =
        dao.observeGroupItemIds(ordinaryReadingGroup(groupId), null).map { it.toSet() }

    // Historical quotes stay linked to their own version, including after a newer edition arrives.
    fun observeShelfNotes(actor: String): Flow<List<ReadingAnnotationEntity>> =
        dao.observeShelfNotes(INFOSET_USER_ACTOR_ID, actor, removedReadingGroupId(INFOSET_USER_ACTOR_ID))

    /** Temporary seekable copy, restricted to the current locally registered PDF/EPUB version. */
    internal suspend fun <T> withCoverFile(book: ReadingItemEntity, read: (File) -> T?): T? =
        withContext(Dispatchers.IO) {
            if (book.sourceKind !in setOf("pdf", "epub")) return@withContext null
            // Avoid loading the whole document into a CursorWindow or a second JVM byte array.
            val database = db.openHelper.readableDatabase
            val query = """
                SELECT substr(v.bytes, ?, 524288), v.byte_count, v.content_sha256
                FROM source_document_version v JOIN reading_item b
                  ON b.source_object_id=v.object_id AND b.document_version=v.document_version
                WHERE b.reading_item_id=? AND v.object_id=? AND v.document_version=?
                  AND v.source_kind=? AND b.source_kind=v.source_kind
                  AND v.byte_count BETWEEN 1 AND 67108864 AND length(v.bytes)=v.byte_count
            """.trimIndent()
            val file = File.createTempFile("shelf-", "." + book.sourceKind, context.cacheDir)
            try {
                file.outputStream().buffered().use { out ->
                    var offset = 0L
                    var size = 0L
                    var hash: String? = null
                    do {
                        currentCoroutineContext().ensureActive()
                        val args = arrayOf<Any>(offset + 1, book.readingItemId, book.sourceObjectId,
                            book.documentVersion, book.sourceKind)
                        database.query(query, args).use { cursor ->
                            if (!cursor.moveToFirst()) return@withContext null
                            if (offset == 0L) {
                                size = cursor.getLong(1)
                                hash = cursor.getString(2)
                            } else if (hash != cursor.getString(2) || size != cursor.getLong(1)) {
                                return@withContext null
                            }
                            val chunk = cursor.getBlob(0)
                            if (chunk.isEmpty()) return@withContext null
                            out.write(chunk)
                            offset += chunk.size
                        }
                    } while (offset < size)
                }
                currentCoroutineContext().ensureActive()
                read(file)
            } finally {
                file.delete()
            }
        }

    /** Resolve only a shelf entry's registered original version. Never accept a path from the caller. */
    suspend fun pdfBytes(itemId: String, version: Int): ByteArray = withContext(Dispatchers.IO) {
        require(version > 0)
        val item = requireNotNull(dao.getItem(itemId)) { "Reading item not found" }
        require(item.sourceKind.equals("pdf", ignoreCase = true)) { "Reading item is not a PDF" }
        val original = requireNotNull(sourceDao.getVersion(item.sourceObjectId, version)) {
            "Reading source version not found"
        }
        require(original.sourceKind.equals("pdf", ignoreCase = true)) { "Source version is not a PDF" }
        original.bytes
    }

    fun observePreference(): Flow<ReadingPreferenceEntity?> = dao.observePreference()
    fun observeAnnotations(itemId: String, version: Int): Flow<List<ReadingAnnotationEntity>> = dao.observeAnnotations(itemId, version)
    fun observeComments(annotationId: String): Flow<List<ReadingCommentEntity>> = dao.observeComments(annotationId)

    suspend fun allItems(): List<ReadingItemEntity> = dao.allItems()
    suspend fun getItem(itemId: String): ReadingItemEntity? = dao.getItem(itemId)
    suspend fun progress(actorId: String, itemId: String, version: Int): ReadingProgressEntity? =
        dao.getProgress(actorId, itemId, version)
            ?: dao.progressHistory(actorId, itemId).firstOrNull()?.copy(documentVersion = version)
    suspend fun exactProgress(actorId: String, itemId: String, version: Int): ReadingProgressEntity? = dao.getProgress(actorId, itemId, version)
    suspend fun groupMembers(groupId: String): List<ReadingGroupMembershipEntity> = dao.groupMembers(ordinaryReadingGroup(groupId))
    suspend fun seriesMembers(seriesId: String): List<ReadingSeriesMemberEntity> = dao.seriesMembers(seriesId)

    suspend fun materializeSourceObject(
        sourceObjectId: String,
        titleOverride: String? = null,
        authorOverride: String? = null,
        seriesIdOverride: String? = null,
        seriesTitleOverride: String? = null,
        seriesOrderOverride: Int? = null,
        now: Long = System.currentTimeMillis(),
    ): ReadingItemEntity = db.withTransaction {
        val source = requireNotNull(sourceDao.getObject(sourceObjectId)) { "Source object not found" }
        require(source.documentVersion > 0) { "Source object has not been imported" }
        require(source.sourceKind in setOf("markdown","text","epub","pdf")) { "Unsupported reading source: " + source.sourceKind }
        val version = requireNotNull(sourceDao.getVersion(sourceObjectId, source.documentVersion))
        // A chapter's own Markdown (including "---" or "series_id:") is never import metadata.
        val authored = source.sourceBindingId.isReadingAuthor()
        val id = readingItemIdForSource(sourceObjectId)
        val prior = dao.getItem(id)
        val metadata = when {
            authored -> ReadingImportMetadata(prior?.title, prior?.author, null, null, null)
            source.sourceKind in setOf("markdown", "text") -> textMetadata(version.bytes, source.currentPath)
            else -> ReadingImportMetadata(source.currentPath.substringAfterLast('/').substringBeforeLast('.'), null, null, null, null)
        }
        val rule = BuiltInReadingSeries.firstOrNull { lifeVolume(source.currentPath) == it.title }
        val inferred = if (!authored && source.sourceKind in setOf("markdown", "text"))
            classifyLife(source.currentPath, decodeUtf8(version.bytes), null) else null
        val group = inferred?.series?.let { title ->
            "life:" + UUID.nameUUIDFromBytes((source.sourceBindingId + "\u0000" + title).toByteArray())
        }
        val standalone = archiveBook(source.currentPath) && rule == null && inferred?.series == null
        val oldAutoGroup = standalone && prior?.seriesId?.let { series ->
            dao.getSeries(series)?.title?.trim('《', '》') == "隐秘许可"
        } == true
        // A committed local assignment survives sync, relocation and changes to front matter.
        val assignment = prior?.takeUnless { oldAutoGroup }?.let { row ->
            dao.membershipsForChapter(id).singleOrNull { it.seriesId == row.seriesId }
        }
        var item = ReadingItemEntity(
            readingItemId = id,
            sourceObjectId = sourceObjectId,
            sourceRef = source.targetRef ?: sourceObjectRef(sourceObjectId).stableKey,
            documentVersion = source.documentVersion,
            title = titleOverride?.trim()?.takeIf(String::isNotEmpty) ?: metadata.title ?: source.currentPath.substringAfterLast('/').substringBeforeLast('.'),
            author = authorOverride?.trim()?.takeIf(String::isNotEmpty) ?: metadata.author,
            sourceKind = source.sourceKind,
            sourcePath = source.currentPath,
            seriesId = assignment?.seriesId ?: rule?.id ?: seriesIdOverride ?:
                metadata.seriesId?.takeUnless { standalone && metadata.seriesTitle?.trim('《', '》') == "隐秘许可" }
                ?: prior?.seriesId?.takeUnless { oldAutoGroup } ?: group,
            seriesOrder = assignment?.orderIndex ?: seriesOrderOverride ?: metadata.seriesOrder ?: prior?.seriesOrder
                ?: inferred?.order,
            favorite = prior?.favorite ?: false,
            createdAt = prior?.createdAt ?: now,
            updatedAt = now,
            lastOpenedAt = prior?.lastOpenedAt,
        )
        if (prior != null && prior.documentVersion == source.documentVersion && titleOverride == null && authorOverride == null)
            item = item.copy(title = prior.title, author = prior.author)
        prior?.seriesId?.takeIf { it != item.seriesId }?.let {
            dao.removeImportMember(it, item.readingItemId)
            dao.removeEmptyImportSeries(it)
        }
        dao.upsertItem(item)
        item.seriesId?.let { seriesId ->
            val existing = dao.getSeries(seriesId)
            dao.upsertSeries(ReadingSeriesEntity(
                seriesId = seriesId,
                title = existing?.title?.takeIf { rule != null && it.isNotBlank() }
                    ?: rule?.title ?: seriesTitleOverride ?: existing?.title ?: metadata.seriesTitle ?: inferred?.series ?: seriesId,
                ownerActorId = existing?.ownerActorId ?: INFOSET_USER_ACTOR_ID,
                status = ReadingSeriesStates.ONGOING,
                createdAt = existing?.createdAt ?: now,
                updatedAt = now,
            ))
            val members = dao.seriesMembers(seriesId)
            val order = item.seriesOrder?.takeUnless { pos ->
                members.any { it.orderIndex == pos && it.readingItemId != id }
            } ?: nextChapterPosition(members)
            dao.upsertSeriesMember(ReadingSeriesMemberEntity(seriesId, item.readingItemId, order))
            if (item.seriesOrder != order) {
                item = item.copy(seriesOrder = order)
                dao.upsertItem(item)
            }
        }
        if (source.targetKind == "reading" && source.targetRef.isNullOrBlank()) {
            check(sourceDao.setTarget(source.objectId, "reading", readingItemRef(item.readingItemId).stableKey, now) == 1)
        }
        item
    }

    internal fun observeItem(id: String) = dao.observeItem(id).distinctUntilChanged()

    internal fun observeBookChapters(series: String?): Flow<List<ReadingItemEntity>> =
        if (series.isNullOrBlank()) flowOf(emptyList())
        else dao.observeChapters(series, removedReadingGroupId(INFOSET_USER_ACTOR_ID))
            .distinctUntilChanged()

    suspend fun bookChapters(book: ReadingItemEntity): List<ReadingItemEntity> =
        observeBookChapters(dao.getItem(book.readingItemId)?.seriesId).first()

    suspend fun recoverSeries() = withContext(Dispatchers.IO) {
        library.repairKnownContinuation()
        val existing = dao.allItems().associateBy { it.sourceObjectId }
        val removed = dao.groupMembers(removedReadingGroupId(INFOSET_USER_ACTOR_ID)).mapTo(hashSetOf()) { it.readingItemId }
        val sources = sourceDao.allObjects().sortedBy { it.currentPath }
        var failed = 0
        for (source in sources) {
            val rule = BuiltInReadingSeries.firstOrNull { lifeVolume(source.currentPath) == it.title }
            if (!archiveBook(source.currentPath) && rule == null) continue
            val prior = existing[source.objectId]
            if (source.documentVersion <= 0 || source.sourceKind !in setOf("markdown", "text") ||
                lifeIndex(source.currentPath) || source.state == SourceObjectStates.CONFLICT ||
                source.targetKind !in setOf("reading", "document", UNCLASSIFIED, "markdown", "text")) continue
            if (prior != null && prior.readingItemId in removed) {
                if (source.targetKind == "reading") db.withTransaction {
                    if (sourceDao.getObject(source.objectId) == source &&
                        dao.groupMembers(removedReadingGroupId(INFOSET_USER_ACTOR_ID)).any { it.readingItemId == prior.readingItemId })
                        sourceDao.setTarget(source.objectId, "removed_reading", source.targetRef, System.currentTimeMillis())
                }
                continue
            }
            val staleLibrary = rule == null && prior?.seriesId?.let {
                dao.getSeries(it)?.title?.trim('《', '》') == "隐秘许可"
            } == true
            if (!staleLibrary && prior != null && source.targetKind == "reading" && prior.documentVersion == source.documentVersion &&
                (rule == null || prior.seriesId == rule.id)) continue
            try {
                db.withTransaction {
                    if (sourceDao.getObject(source.objectId) != source) return@withTransaction
                    val bytes = sourceDao.getVersion(source.objectId, source.documentVersion)?.bytes ?: return@withTransaction
                    val chapter = classifyLife(source.currentPath, bytes.decodeToString(), parseSourceFrontmatter(bytes)?.kind)
                    if (chapter.target != LifeMigrationTargets.READING || chapter.unlock != null || chapter.invalidUnlock)
                        return@withTransaction
                    val item = materializeSourceObject(source.objectId, seriesIdOverride = rule?.id,
                        seriesTitleOverride = rule?.title, seriesOrderOverride = chapter.order)
                    check(sourceDao.setTarget(source.objectId, "reading", readingItemRef(item.readingItemId).stableKey, System.currentTimeMillis()) == 1)
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { failed++ }
        }
        check(failed == 0) { "有 $failed 项未能恢复，请核对迁入记录" }
    }

    suspend fun syncImportedSources(now: Long = System.currentTimeMillis()): ReadingSyncResult {
        library.repairKnownContinuation()
        val sources = sourceDao.allObjects().filter {
            it.documentVersion > 0 && it.targetKind != "removed_reading" && !lifeIndex(it.currentPath) &&
                (it.targetKind == "reading" || lifeVolume(it.currentPath) != null ||
                    suggestLifeTarget(it.targetKind, it.currentPath) == LifeMigrationTargets.READING) &&
                it.sourceKind in setOf("markdown","text","epub","pdf")
        }.sortedWith(compareBy({ lifeVolume(it.currentPath).orEmpty() },
            { classifyLife(it.currentPath, "", null).order ?: Int.MAX_VALUE }, { it.currentPath }))
        var imported = 0; var updated = 0; var skipped = 0
        val counters = mutableMapOf<String,Int>()
        for (source in sources) {
            val rule = BuiltInReadingSeries.firstOrNull { lifeVolume(source.currentPath) == it.title }
            val order = rule?.let { r -> counters.getOrDefault(r.id,0).also { counters[r.id] = it + 1 } }
            val prior = dao.getItemBySource(source.objectId)
            if (prior != null && source.sourceBindingId.startsWith("infoset:author:")) {
                skipped++
                continue
            }
            val item = try {
                materializeSourceObject(source.objectId, seriesIdOverride = rule?.id, seriesTitleOverride = rule?.title, seriesOrderOverride = order, now = now)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { skipped++; continue }
            if (prior == null) imported++ else if (prior != item) updated++ else skipped++
        }
        return ReadingSyncResult(imported,updated,skipped)
    }

    suspend fun importLocal(sourceLocator: String, relativePath: String, bytes: ByteArray, objectId: String? = null): ReadingItemEntity {
        val migration = requireNotNull(sourceMigration) { "Source migration service is unavailable" }
        val imported = migration.importLocalDocument(
            sourceLocator = sourceLocator,
            relativePath = relativePath,
            bytes = bytes,
            objectId = objectId,
            targetKind = "reading",
        )
        return reimportBook(imported.objectId)
    }

    private suspend fun reimportBook(sourceId: String): ReadingItemEntity = db.withTransaction {
        val item = materializeSourceObject(sourceId)
        setShelfRemoved(INFOSET_USER_ACTOR_ID, listOf(item.readingItemId), false)
        check(sourceDao.setTarget(sourceId, "reading", readingItemRef(item.readingItemId).stableKey, System.currentTimeMillis()) == 1)
        item
    }

    suspend fun importKnownAireMemoryWorks(): ReadingMigrationResult {
        val migration = requireNotNull(sourceMigration) { "Source migration service is unavailable" }
        val binding = migration.sourceBindings().firstOrNull { it.label == "krodon998/Aire-memory" }
            ?: error("Aire-memory source is not bound")
        val entries = linkedMapOf<String, SourceTreeEntry>()
        for (root in KnownReadingMigrationRoots) {
            var after = ""
            do {
                val page = migration.listSourceTree(
                    bindingId = binding.id,
                    revisionOrBranch = binding.defaultBranch,
                    query = root,
                    after = after,
                    limit = 500,
                )
                page.entries
                    .filter { it.path.startsWith(root) }
                    .filter { it.path.substringAfterLast('/').lowercase() != "readme.md" }
                    .filter { sourceKindForPath(it.path) in setOf("markdown", "text", "epub", "pdf") }
                    .forEach { entries[it.path] = it }
                after = page.next.orEmpty()
            } while (after.isNotEmpty())
        }

        var importedCount = 0
        var updatedCount = 0
        var skippedCount = 0
        val failed = mutableListOf<String>()
        for ((path, entry) in entries) {
            val prior = sourceDao.objectAtPath(binding.id, path)
            val result = try {
                migration.importDocument(
                    bindingId = binding.id,
                    path = path,
                    revisionOrBranch = binding.defaultBranch,
                    expectedBlobSha = entry.blobSha,
                    targetKind = "reading",
                )
            } catch (_: Exception) {
                failed += path
                continue
            }
            runCatching { reimportBook(result.objectId) }
                .onFailure { failed += path }
                .onSuccess {
                    when {
                        prior == null -> importedCount++
                        result.inserted -> updatedCount++
                        else -> skippedCount++
                    }
                }
        }
        syncImportedSources()
        return ReadingMigrationResult(
            discovered = entries.size,
            imported = importedCount,
            updated = updatedCount,
            skipped = skippedCount,
            failedPaths = failed.distinct(),
        )
    }

    suspend fun openDocument(itemId: String, version: Int? = null, markOpened: Boolean = true, now: Long = System.currentTimeMillis()): ReadingDocument =
        withContext(Dispatchers.IO) {
            var item = requireNotNull(dao.getItem(itemId)) { "Reading item not found" }
            val registry = sourceDao.getObject(item.sourceObjectId)
            if (registry != null && (item.documentVersion != registry.documentVersion || item.sourcePath != registry.currentPath)) {
                item = materializeSourceObject(item.sourceObjectId, now = now)
            }
            val targetVersion = version ?: item.documentVersion
            val source = requireNotNull(sourceDao.getVersion(item.sourceObjectId,targetVersion)) { "Reading source version not found" }
            val sections = when(source.sourceKind.lowercase()) {
                "markdown" -> if (source.sourceBindingId.isReadingAuthor()) {
                    markdownSections(source.verifiedText(), authored = true)
                } else markdownSections(decodeUtf8(source.bytes))
                "text" -> textSections(decodeUtf8(source.bytes))
                "epub" -> parseEpubSections(source.bytes)
                "pdf" -> parsePdfSections(source.bytes)
                else -> error("Unsupported reading source: " + source.sourceKind)
            }
            if (markOpened) { dao.markOpened(itemId,now); item = item.copy(lastOpenedAt=now) }
            ReadingDocument(item,targetVersion,sections)
        }

    suspend fun saveProgress(actorId:String,itemId:String,documentVersion:Int,sectionId:String,anchorOffset:Int,progress:Float,now:Long=System.currentTimeMillis()) {
        require(actorId.isNotBlank()); require(sectionId.isNotBlank())
        dao.upsertProgress(ReadingProgressEntity(actorId,itemId,documentVersion,sectionId,anchorOffset.coerceAtLeast(0),progress.coerceIn(0f,1f),now))
    }
    suspend fun setFavorite(itemId: String, favorite: Boolean, now: Long = System.currentTimeMillis()) = db.withTransaction {
        val row = checkNotNull(dao.getItem(itemId)) { "书架里找不到这篇作品，请刷新书架" }
        // A series is one shelf book. Both UI and tool requests address it by any chapter ID.
        val chapters = row.seriesId?.takeIf { it.isNotBlank() }?.let { dao.seriesItems(it) } ?: listOf(row)
        check(chapters.any { it.readingItemId == itemId }) { "书籍目录不一致，请刷新书架" }
        for (chapter in chapters) {
            if (chapter.favorite != favorite) check(dao.setFavorite(chapter.readingItemId, favorite, now) == 1) {
                "收藏状态没有保存，请重新打开作品"
            }
            check(dao.getItem(chapter.readingItemId)?.favorite == favorite) { "收藏状态没有保存，请重新打开作品" }
        }
    }

    suspend fun createGroup(actorId:String,name:String,now:Long=System.currentTimeMillis()):ReadingGroupEntity {
        require(actorId.isNotBlank())
        val clean=name.trim(); require(clean.isNotEmpty())
        val group=ReadingGroupEntity(UUID.randomUUID().toString(),actorId,clean,dao.nextGroupSortIndex(actorId),now,now)
        dao.upsertGroup(group); return group
    }
    /**
     * Copy the selected partner's visible classification into the user's own shelf.
     * Never impersonate the partner: retain the source group and all shared documents,
     * progress, annotations, and removed-state memberships. The copy owns only its new links.
     */
    internal suspend fun copyPartnerGroupToMyShelf(
        actorId: String, partnerId: String, sourceGroupId: String, name: String,
    ): ReadingGroupEntity = db.withTransaction {
        require(actorId == INFOSET_USER_ACTOR_ID && partnerId.isNotBlank() && partnerId != actorId)
        val source = requireNotNull(dao.getGroup(ordinaryReadingGroup(sourceGroupId))) { "原分类已移除，请刷新" }
        requireReadingGroupOwner(partnerId, source.ownerActorId)
        require(name.isNotBlank()) { "分类名称不能为空" }
        val members = dao.groupMembers(source.groupId).map { it.readingItemId }
        val result = createGroup(actorId, name)
        changeMemberships(result.groupId, members, included = true)
        check(dao.getGroup(result.groupId) == result &&
            dao.groupMembers(result.groupId).map { it.readingItemId } == members) {
            "副本未完整写入，本次复制已撤回"
        }
        result
    }

    /** Human shelf UI only: explicitly authorized administration of the currently visible partner.
     * This removes category links only and never touches source documents, reading data or trash.
     * Keep the ordinary owner-only methods and Agent tool contract unchanged. */
    private suspend fun requireHumanPartnerGroup(actorId: String, visiblePartner: String, groupId: String): ReadingGroupEntity {
        require(actorId == INFOSET_USER_ACTOR_ID && visiblePartner.isNotBlank() && visiblePartner != actorId) {
            "仅当前人类读者可以管理正在查看的伴侣分类"
        }
        return requireNotNull(dao.getGroup(ordinaryReadingGroup(groupId))) { "原分类已移除，请刷新" }.also {
            requireReadingGroupOwner(visiblePartner, it.ownerActorId)
        }
    }

    internal suspend fun humanRemovePartnerGroup(actorId: String, visiblePartner: String, groupId: String) =
        db.withTransaction {
            val group = requireHumanPartnerGroup(actorId, visiblePartner, groupId)
            dao.deleteMembershipsForGroup(group.groupId)
            check(dao.deleteGroup(group.groupId) == 1 && dao.getGroup(group.groupId) == null &&
                dao.groupMembers(group.groupId).isEmpty()) { "分类关系仍有残留，本次删除已撤回" }
        }

    internal suspend fun humanUnlinkPartnerGroupBooks(actorId: String, visiblePartner: String, groupId: String,
        itemIds: Collection<String>): Int = db.withTransaction {
        val group = requireHumanPartnerGroup(actorId, visiblePartner, groupId)
        val ids = itemIds.distinct()
        require(ids.isNotEmpty()) { "请先选择书籍" }
        val changed = changeMemberships(group.groupId, ids, included = false)
        check(dao.groupMembers(group.groupId).none { it.readingItemId in ids }) {
            "分类关系核对失败，本次修改已撤回"
        }
        changed
    }

    suspend fun renameGroup(actorId: String, groupId: String, name: String) = db.withTransaction {
        val group = requireNotNull(dao.getGroup(ordinaryReadingGroup(groupId)))
        requireReadingGroupOwner(actorId, group.ownerActorId)
        require(name.isNotBlank())
        dao.upsertGroup(group.copy(name = name.trim(), updatedAt = System.currentTimeMillis()))
    }

    suspend fun deleteGroup(actorId: String, groupId: String, removeBooks: Boolean = false) {
        db.withTransaction {
            val group = requireNotNull(dao.getGroup(ordinaryReadingGroup(groupId)))
            requireReadingGroupOwner(actorId, group.ownerActorId)
            if (removeBooks) {
                val ids = dao.groupMembers(groupId).map { it.readingItemId }
                setShelfRemoved(actorId, ids, true)
            }
            dao.deleteMembershipsForGroup(groupId)
            check(dao.deleteGroup(groupId) == 1)
        }
    }

    suspend fun addToGroup(actorId: String, groupId: String, itemId: String) {
        setGroupMembers(actorId, groupId, listOf(itemId), included = true)
    }

    suspend fun removeFromGroup(actorId: String, groupId: String, itemId: String) {
        setGroupMembers(actorId, groupId, listOf(itemId), included = false)
    }

    suspend fun setGroupMembers(
        actorId: String,
        groupId: String,
        itemIds: Collection<String>,
        included: Boolean,
    ): Int {
        val ids = itemIds.distinct()
        return db.withTransaction {
            val group = requireNotNull(dao.getGroup(ordinaryReadingGroup(groupId)))
            requireReadingGroupOwner(actorId, group.ownerActorId)
            val changed = changeMemberships(group.groupId, ids, included)
            val after = dao.groupMembers(group.groupId).mapTo(hashSetOf()) { it.readingItemId }
            check(ids.all { (it in after) == included }) { "分类归属核对失败，操作已撤回" }
            changed
        }
    }

    suspend fun purgeShelf(actorId: String, ids: List<String>) = db.withTransaction {
        require(actorId == INFOSET_USER_ACTOR_ID)
        val removed = dao.groupMembers(removedReadingGroupId(actorId)).map { it.readingItemId }.toSet()
        require(removed.containsAll(ids))
        ids.distinct().forEach { id ->
            val item = requireNotNull(dao.getItem(id))
            check(!dao.hasOtherReader(id, actorId)) { "书中有另一位读者的记录，已保留" }
            dao.purgeComments(id)
            dao.purgeAnnotations(id)
            dao.purgeProgress(id)
            dao.purgeGroups(id)
            dao.purgeSeriesMembership(id)
            item.seriesId?.let { dao.removeEmptyImportSeries(it) }
            check(dao.purgeItem(id) == 1)
            sourceDao.setTarget(item.sourceObjectId, "removed_reading", "", System.currentTimeMillis())
        }
    }

    /** Ordinary groups, progress and chapter metadata stay intact when moving a shelf entry. */
    suspend fun setShelfRemoved(actorId: String, itemIds: Collection<String>, removed: Boolean): Int {
        val id = removedReadingGroupId(actorId)
        val ids = itemIds.distinct()
        if (ids.isEmpty()) return 0
        return db.withTransaction {
            if (!removed) {
                for (page in ids.chunked(800)) {
                    require(dao.countItems(page) == page.size) { "待恢复的条目已不存在，请刷新已移除清单" }
                }
            }
            val group = dao.getGroup(id)
            if (group == null) {
                if (!removed) return@withTransaction 0
                val now = System.currentTimeMillis()
                dao.upsertGroup(ReadingGroupEntity(id, actorId, "已从书架移除", -1, now, now))
            } else {
                requireReadingGroupOwner(actorId, group.ownerActorId)
            }
            val changed = changeMemberships(id, ids, removed)
            if (actorId == INFOSET_USER_ACTOR_ID && changed > 0) {
                val target = if (removed) "removed_reading" else "reading"
                for (itemId in ids) {
                    val item = checkNotNull(dao.getItem(itemId)) { "找不到书架条目，操作已撤回" }
                    val source = checkNotNull(sourceDao.getObject(item.sourceObjectId)) {
                        "找不到《${item.title}》的原始来源，操作已撤回"
                    }
                    if (source.targetKind in setOf("reading", "removed_reading", "document")) {
                        val ref = readingItemRef(itemId).stableKey
                        check(sourceDao.setTarget(item.sourceObjectId, target, ref, System.currentTimeMillis()) == 1) {
                            "《${item.title}》的来源状态更新失败，操作已撤回"
                        }
                    }
                }
            }
            val after = dao.groupMembers(id).mapTo(hashSetOf()) { it.readingItemId }
            check(ids.all { (it in after) == removed }) { "书架状态核对失败，操作已撤回" }
            changed
        }
    }

    // The caller holds the transaction. Validate the complete batch before touching any membership.
    private suspend fun changeMemberships(groupId: String, ids: List<String>, included: Boolean): Int {
        if (ids.isEmpty()) return 0
        // Keep bind counts below older SQLite limits even for select-all on large libraries.
        val pages = ids.chunked(800)
        if (!included) {
            var removed = 0
            for (page in pages) removed += dao.removeMemberships(groupId, page)
            return removed
        }
        for (page in pages) {
            require(dao.countItems(page) == page.size) { "Reading item not found" }
        }
        val added = addedReadingMemberships(groupId, dao.groupMembers(groupId), ids)
        if (added.isNotEmpty()) dao.upsertMemberships(added)
        return added.size
    }

    internal suspend fun writeChapter(actor: String, request: String, series: String?, book: String?,
        title: String, body: String, author: String): ReadingItemEntity = db.withTransaction {
        require(title.isNotBlank() && title.length <= 180) { "章节标题不能为空或超过 180 个字符" }
        require(author.isNotBlank()) { "作者不能为空" }
        val input = authoredSource(actor, request, "reading", body)
        val sid = series ?: "novel:" + input.objectId
        if (sid.startsWith("aire-memory:")) library.repairKnownContinuation(sid)
        val prior = sourceDao.getObject(input.objectId)
        if (prior != null) {
            val row = requireNotNull(dao.getItemBySource(input.objectId)) { "该请求已有来源，找不到关联的章节" }
            require(prior.sourceBindingId == input.sourceBindingId && prior.targetKind == "reading" &&
                row.title == title.trim() && row.author == author.trim() && prior.contentSha256 == input.blobSha &&
                (if (series != null) row.seriesId == sid else
                    row.seriesId == sid && dao.getSeries(sid)?.title == book?.trim() ||
                        row.seriesId != sid && dao.getSeries(sid) == null && row.seriesId != null)) {
                "该 request_id 已被使用，先读回原章节"
            }
            check(row.documentVersion == prior.documentVersion) { "原章节版本不一致，请重新读取" }
            library.verifyMember(row)
            verifyReadingWrite(row, body)
            return@withTransaction row
        }
        if (series == null) {
            require(dao.getSeries(sid) == null) { "这本书已存在，请核对 request_id" }
            require(!book.isNullOrBlank()) { "书名不能为空" }
            library.insertSeries(actor, book, sid, System.currentTimeMillis())
        }
        val position = if (series == null) 0 else {
            library.writableChapters(actor, sid)
            nextChapterPosition(dao.seriesMembers(sid))
        }
        SourceMigrationStore(db).importSnapshot(input)
        val row = materializeSourceObject(input.objectId, titleOverride = title, authorOverride = author,
            seriesIdOverride = sid, seriesOrderOverride = position)
        check(sourceDao.setTarget(input.objectId, "reading", readingItemRef(row.readingItemId).stableKey, System.currentTimeMillis()) == 1) {
            "章节来源关联失败，操作已撤回"
        }
        check(row.seriesId == sid && row.title == title.trim()) { "章节归属或标题不一致，操作已撤回" }
        library.verifyMember(row)
        verifyReadingWrite(row, body)
        row
    }

    internal suspend fun reviseChapter(actor: String, series: String, id: String, expected: Int,
        title: String?, body: String?): ReadingItemEntity = db.withTransaction {
        val row = requireNotNull(library.writableChapters(actor, series).singleOrNull { it.readingItemId == id }) {
            "这本书中找不到指定的章节"
        }
        val source = requireNotNull(sourceDao.getObject(row.sourceObjectId)) { "找不到原文章节的来源" }
        library.requireAuthor(actor, row)
        require(source.targetKind == "reading") { "请先恢复该章节再编辑" }
        require(row.documentVersion == expected && source.documentVersion == expected) {
            "章节版本已变化，请读回当前版本后再编辑"
        }
        require(title != null || body != null) { "请提供新标题或完整正文" }
        val name = title?.trim() ?: row.title
        require(name.isNotBlank() && name.length <= 180) { "章节标题不能为空或超过 180 个字符" }
        val version = if (body == null) expected else {
            val bytes = readingTextBytes(body, chapterTool = true)
            val hash = sourceSha256(bytes)
            SourceMigrationStore(db).importSnapshot(SourceSnapshotInput(row.sourceObjectId, source.sourceBindingId,
                source.sourceRepo, source.currentPath, "local:$hash", hash, bytes, source.sourceKind,
                source.targetKind, source.identityKind, hash)).documentVersion
        }
        val now = System.currentTimeMillis()
        val edited = row.copy(title = name, documentVersion = version, updatedAt = now)
        dao.upsertItem(edited)
        check(sourceDao.setTarget(row.sourceObjectId, "reading", readingItemRef(id).stableKey, now) == 1) {
            "章节来源更新失败，操作已撤回"
        }
        verifyReadingWrite(edited, body)
        edited
    }

    internal suspend fun arrangeChapters(actor: String, series: String, order: List<String>) = db.withTransaction {
        if (series.startsWith("aire-memory:")) library.repairKnownContinuation(series)
        val chapters = library.writableChapters(actor, series).associateBy { it.readingItemId }
        require(chapters.isNotEmpty() && chapters.size == order.size && chapters.keys == order.toSet()) {
            "请按新顺序提交全书章节 ID，含已移除章节"
        }
        val base = chapters.values.minOf { requireNotNull(it.seriesOrder) }
        order.forEachIndexed { i, id -> library.assign(id, series, Math.addExact(base, i)) }
        dao.upsertSeries(requireNotNull(dao.getSeries(series)).copy(updatedAt = System.currentTimeMillis()))
        check(library.writableChapters(actor, series).map { it.readingItemId } == order) { "目录读回不一致，已撤回" }
    }

    internal suspend fun shelveWriting(actor: String, series: String, id: String?, removed: Boolean) = db.withTransaction {
        val selected = library.writableChapters(actor, series).filter { id == null || it.readingItemId == id }
        require(selected.isNotEmpty()) { "这本书中找不到指定的章节" }
        selected.forEach { library.requireAuthor(actor, it) }
        setShelfRemoved(INFOSET_USER_ACTOR_ID, selected.map { it.readingItemId }, removed)
    }

    suspend fun createSeries(
        actorId: String, title: String, seriesId: String = UUID.randomUUID().toString(),
        now: Long = System.currentTimeMillis(), itemIds: List<String> = emptyList(),
    ) = library.create(actorId, title, seriesId, now, itemIds)

    suspend fun addToSeries(
        actorId: String, seriesId: String, itemId: String, orderIndex: Int? = null,
        now: Long = System.currentTimeMillis(),
    ) = db.withTransaction {
        if (seriesId.startsWith("aire-memory:")) library.repairKnownContinuation(seriesId)
        library.attach(actorId, seriesId, itemId, orderIndex, now)
    }

    suspend fun addAnnotation(actorId:String,itemId:String,documentVersion:Int,sectionId:String,startOffset:Int,endOffset:Int,quote:String,note:String?,now:Long=System.currentTimeMillis()):ReadingAnnotationEntity {
        require(startOffset>=0 && endOffset>=startOffset); require(quote.isNotBlank())
        val a=ReadingAnnotationEntity(UUID.randomUUID().toString(),actorId,itemId,documentVersion,sectionId,startOffset,endOffset,quote,note?.trim()?.takeIf(String::isNotEmpty),now,now)
        return db.withTransaction {
            dao.upsertAnnotation(a)
            check(dao.getAnnotation(a.annotationId) == a) { "批注保存后核对失败，已撤回本次修改" }
            a
        }
    }
    suspend fun removeAnnotation(actor:String,id:String) = db.withTransaction {
        val current = checkNotNull(dao.getAnnotation(id)) { "这条批注已移除，请刷新章节" }
        check(current.actorId == actor) { "只能删除自己写的批注" }
        dao.clearThread(id)
        check(dao.deleteOwnedMark(id, actor) == 1 && dao.getAnnotation(id) == null && dao.comments(id).isEmpty()) {
            "批注或回复仍有残留，本次删除已撤回"
        }
    }

    suspend fun reply(actorId:String,annotationId:String,body:String,now:Long=System.currentTimeMillis()):ReadingCommentEntity {
        val clean = body.trim()
        require(clean.isNotEmpty()) { "回复内容不能为空" }
        return db.withTransaction {
            checkNotNull(dao.getAnnotation(annotationId)) { "原批注已移除，回复仍留在输入框" }
            val c = ReadingCommentEntity(UUID.randomUUID().toString(), annotationId, actorId, clean, now)
            dao.upsertComment(c)
            check(dao.comments(annotationId).any { it == c }) { "回复写入后核对失败，已撤回本次发送" }
            c
        }
    }

    suspend fun preference():ReadingPreferenceEntity=dao.getPreference()?:ReadingPreferenceEntity()
    suspend fun setPreference(transform:(ReadingPreferenceEntity)->ReadingPreferenceEntity,now:Long=System.currentTimeMillis()):ReadingPreferenceEntity {
        val t=transform(preference())
        val n=t.copy(id=ReadingPreferenceEntity.GLOBAL_ID,fontScale=t.fontScale.coerceIn(.7f,2f),lineSpacing=t.lineSpacing.coerceIn(1f,2.4f),paragraphSpacing=t.paragraphSpacing.coerceIn(0f,2.5f),brightness=t.brightness.coerceIn(.25f,1f),autoPageIntervalMs=t.autoPageIntervalMs.coerceIn(3000L,120000L),updatedAt=now)
        dao.upsertPreference(n); return n
    }

    // Keep reads available even if a repair needs attention. Only a shelf recovery or
    // a validated write may change membership. Read titles and item projections together.
    internal suspend fun shelfSnapshot() = db.withTransaction {
        dao.importSeriesSnapshot().associate { it.seriesId to it.title } to dao.allItems()
    }

    /** Resolve only the currently visible shelf items requested by the reading tool, never the registry as a whole. */
    internal suspend fun sourceLocations(items: List<ReadingItemEntity>): Map<String, ReadingSourceLocation> =
        db.withTransaction {
            items.mapNotNull { item ->
                // Resolve provider/repository scope from the item's actual materialized source binding.
                val row = sourceDao.getObject(item.sourceObjectId) ?: return@mapNotNull null
                // Membership follows the already materialized visible ReadingItem, not the import target label.
                item.readingItemId to ReadingSourceLocation(row.sourceBindingId, row.sourceRepo, item.sourcePath)
            }.toMap()
        }

    suspend fun search(query: String): List<ReadingSearchHit> = withContext(Dispatchers.IO) {
        val needle = query.trim()
        if (needle.isEmpty()) return@withContext emptyList()
        val (titles, items) = shelfSnapshot()
        buildList {
            for (item in items) {
                currentCoroutineContext().ensureActive()
                val title = item.seriesId?.takeIf { it.isNotBlank() }?.let(titles::get)
                val metadata = item.matchReadingMetadata(needle, title)
                if (metadata != null) {
                    add(metadata)
                    continue
                }
                val document = try {
                    openDocument(item.readingItemId, markOpened = false)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // A missing local source must not prevent matches in other books.
                    continue
                }
                document.sections.firstNotNullOfOrNull { section ->
                    section.matchReadingText(document.item, needle, title)
                }?.let { add(it) }
            }
        }
    }

    private fun parseEpubSections(bytes:ByteArray):List<ReadingSection>{
        val f=File.createTempFile("infoset-reading-",".epub",context.cacheDir)
        return try{
            f.writeBytes(bytes)
            val chapters=EpubParser.parseChapters(f)
            require(chapters.isNotEmpty()){"No readable EPUB chapters"}
            chapters.mapIndexed{i,c->ReadingSection("epub:"+c.id,c.title,c.text,i)}
        }finally{f.delete()}
    }
    private fun parsePdfSections(bytes:ByteArray):List<ReadingSection>{
        val f=File.createTempFile("infoset-reading-",".pdf",context.cacheDir)
        return try{f.writeBytes(bytes);PdfParser.parsePages(f).mapIndexed{i,p->ReadingSection("pdf:page:"+(i+1),"第 "+(i+1)+" 页",p,i)}}finally{f.delete()}
    }
}

internal fun String.isReadingAuthor() = startsWith("infoset:author:") && endsWith(":reading")

private data class ReadingImportMetadata(val title:String?,val author:String?,val seriesId:String?,val seriesTitle:String?,val seriesOrder:Int?)
private fun decodeUtf8(bytes:ByteArray):String=Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPLACE).onUnmappableCharacter(CodingErrorAction.REPLACE).decode(ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF")
private fun textMetadata(bytes:ByteArray,path:String):ReadingImportMetadata{
    val text=decodeUtf8(bytes);val fm=frontmatterMap(text);val body=readingMarkdownBody(text);val h=body.lineSequence().map(String::trim).firstOrNull{it.startsWith("# ")}?.removePrefix("# ")?.trim()
    return ReadingImportMetadata(fm["title"]?:h?:path.substringAfterLast('/').substringBeforeLast('.'),fm["author"],fm["seriesId"]?:fm["series_id"],fm["series"]?:fm["seriesTitle"],(fm["seriesOrder"]?:fm["chapterOrder"]?:fm["order"])?.toIntOrNull())
}
private fun frontmatterMap(text:String):Map<String,String>{
    val it=text.removePrefix("\uFEFF").lineSequence().iterator();if(!it.hasNext()||it.next().trim()!="---")return emptyMap();val out=linkedMapOf<String,String>();var count=0
    while(it.hasNext()&&count++<128){val line=it.next();if(line.trim()=="---")return out;val k=line.substringBefore(':',"").trim();val v=line.substringAfter(':',"").trim().removeSurrounding("\"").removeSurrounding("'").trim();if(k.isNotEmpty()&&v.isNotEmpty())out[k]=v}
    return emptyMap()
}
private fun textSections(text: String): List<ReadingSection> =
    text.split(Regex("\\n{3,}"))
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .mapIndexed { index, paragraph -> ReadingSection("text:$index", null, paragraph, index) }
        .ifEmpty { listOf(ReadingSection("text:0", null, text, 0)) }

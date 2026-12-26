package me.rerere.rikkahub.data.repository

import androidx.room.withTransaction
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.*

internal fun nextChapterPosition(members: List<ReadingSeriesMemberEntity>): Int {
    val last = members.maxOfOrNull { it.orderIndex } ?: -1
    check(last < Int.MAX_VALUE) { "章节序号已满，请先重排目录" }
    return last + 1
}

/**
 * reading_series is already local, including for imported books. Keep its stable ID and
 * project each membership onto reading_item in the same transaction for shelf/search.
 * Editing the directory never grants permission to edit or trash the underlying source.
 */
internal class ReadingSeriesStore(private val db: AppDatabase) {
    private val dao = db.readingDao()
    private val sources = db.sourceMigrationDao()

    private suspend fun source(row: ReadingItemEntity) =
        checkNotNull(sources.getObject(row.sourceObjectId)) { "缺少章节来源，请核对迁入记录" }

    suspend fun requireAuthor(actor: String, row: ReadingItemEntity) {
        require(source(row).sourceBindingId == "infoset:author:$actor:reading") { "只能编辑或移除自己创作的章节" }
    }

    suspend fun writableChapters(actor: String, series: String): List<ReadingItemEntity> {
        val book = requireNotNull(dao.getSeries(series)) { "找不到这本书，请核对 series_id" }
        val rows = dao.seriesItems(series)
        val members = dao.seriesMembers(series)
        check(rows.size == members.size && members.map { it.orderIndex }.distinct().size == rows.size &&
            rows.zip(members).all { (row, member) ->
                row.readingItemId == member.readingItemId && row.seriesOrder == member.orderIndex
            }) { "章节目录与书架归属不一致，请先核对来源" }
        require(actor.isNotBlank() && (book.ownerActorId == actor ||
            book.ownerActorId == INFOSET_USER_ACTOR_ID && rows.any { !source(it).sourceBindingId.isReadingAuthor() })) {
            "不能修改其他作者的连载"
        }
        return rows
    }

    suspend fun verifyMember(row: ReadingItemEntity) {
        val sid = checkNotNull(row.seriesId)
        check(dao.getSeries(sid) != null && dao.getItem(row.readingItemId) == row &&
            dao.membershipsForChapter(row.readingItemId).singleOrNull() ==
                ReadingSeriesMemberEntity(sid, row.readingItemId, checkNotNull(row.seriesOrder))) {
            "章节归属读回不一致，已撤回"
        }
    }

    suspend fun assign(id: String, series: String, position: Int) {
        dao.upsertSeriesMember(ReadingSeriesMemberEntity(series, id, position))
        check(dao.assignChapter(id, series, position) == 1) { "章节已不存在，已撤回" }
    }

    suspend fun insertSeries(actor: String, title: String, id: String, now: Long) {
        require(actor.isNotBlank() && id.isNotBlank() && title.isNotBlank()) { "请提供书名和有效的系列标识" }
        check(dao.getSeries(id) == null && dao.countSeriesItems(id) == 0 && dao.seriesMembers(id).isEmpty()) {
            "该系列标识已存在或有未处理的章节"
        }
        dao.upsertSeries(ReadingSeriesEntity(id, title.trim(), actor, createdAt = now, updatedAt = now))
    }

    suspend fun create(actor: String, title: String, id: String, now: Long, ids: List<String>) = db.withTransaction {
        require(title.isNotBlank() && ids.distinct().size == ids.size) { "书名不能为空，章节不能重复" }
        val prior = dao.getSeries(id)
        if (prior == null) {
            require(ids.isNotEmpty()) { "创建系列请提供 item_id 或 item_ids，续写已有书请用 write_chapter" }
            require(!id.startsWith("novel:") && !id.startsWith("aire-memory:") && !id.startsWith("life:")) {
                "请勿占用来源或创作系列的保留标识"
            }
            insertSeries(actor, title, id, now)
        } else {
            require(actor == prior.ownerActorId) { "只能更名自己的系列" }
            dao.upsertSeries(prior.copy(title = title.trim(), updatedAt = now))
        }
        for (item in ids) attach(actor, id, item, null, now)
        val rows = writableChapters(actor, id)
        require(rows.isNotEmpty()) { "没有实际章节，未创建空系列" }
        rows.forEach { verifyMember(it) }
        checkNotNull(dao.getSeries(id)).also { check(it.title == title.trim()) { "系列名称读回不一致" } }
    }

    private suspend fun verifiedBody(row: ReadingItemEntity): String {
        val obj = source(row)
        val version = checkNotNull(sources.getVersion(row.sourceObjectId, row.documentVersion)) { "找不到章节原文" }
        check(obj.documentVersion == row.documentVersion && obj.targetKind == "reading" &&
            version.sourceBindingId == obj.sourceBindingId && version.byteCount == version.bytes.size.toLong() &&
            version.contentSha256 == obj.contentSha256 && sourceSha256(version.bytes) == obj.contentSha256) {
            "章节版本、可见性或正文校验不一致，未改挂"
        }
        return decodeReadingText(version.bytes)
    }

    suspend fun attach(actor: String, series: String, id: String, position: Int?, now: Long): ReadingItemEntity =
        db.withTransaction {
            val row = requireNotNull(dao.getItem(id)) { "找不到指定章节" }
            val chapters = writableChapters(actor, series)
            val old = row.seriesId
            if (old == "novel:" + row.sourceObjectId && continuationKey(id) == CONTINUATION_ITEM_KEY) {
                require(continuationKey("$id/$series") == CONTINUATION_BOOK_KEY && position == 10) { "请通过原书目录合并待核验的续章" }
            }
            if (old == series) {
                verifyMember(row)
                require(position == null || position == row.seriesOrder) { "已在本书中，请用 reorder_chapters 调整顺序" }
                return@withTransaction row
            }
            val body = if (source(row).sourceBindingId.isReadingAuthor()) {
                requireAuthor(actor, row)
                verifiedBody(row)
            } else null
            if (old != null) {
                require(writableChapters(actor, old).singleOrNull() == row) { "不能拆分已有多章连载，请使用原书的 series_id" }
                verifyMember(row)
            } else check(dao.membershipsForChapter(id).isEmpty()) { "章节仍有其他归属，请先核对目录" }
            val index = position ?: nextChapterPosition(dao.seriesMembers(series))
            require(index >= 0 && chapters.none { it.seriesOrder == index }) { "章节序号无效或已占用，请追加后重排" }
            assign(id, series, index)
            if (old != null) {
                check(dao.removeImportMember(old, id) == 1 && dao.countSeriesItems(old) == 0 &&
                    dao.removeEmptyImportSeries(old) == 1) { "旧书仍有引用，已撤回改挂" }
            }
            dao.upsertSeries(checkNotNull(dao.getSeries(series)).copy(updatedAt = now))
            val moved = row.copy(seriesId = series, seriesOrder = index)
            verifyMember(moved)
            if (body != null) check(verifiedBody(moved) == body) { "正文读回不一致，已撤回" }
            moved
        }

    // This legacy add_to_series left the original membership in place and wrote a second
    // one. Never infer ownership from a title or remove an overlay with unrelated data.
    suspend fun repairKnownContinuation(requestedSeries: String? = null): Boolean = db.withTransaction {
        val id = dao.authoredRoots().singleOrNull { continuationKey(it) == CONTINUATION_ITEM_KEY }
            ?: return@withTransaction false
        if (requestedSeries != null && continuationKey("$id/$requestedSeries") != CONTINUATION_BOOK_KEY) {
            return@withTransaction false
        }
        val series = dao.importSeriesSnapshot()
        val target = series.singleOrNull { continuationKey("$id/${it.seriesId}") == CONTINUATION_BOOK_KEY }
            ?: return@withTransaction false
        val overlay = series.singleOrNull { continuationKey("$id/${it.seriesId}") == CONTINUATION_OVERLAY_KEY }
        val row = checkNotNull(dao.getItem(id))
        val digest = source(row).contentSha256
        val units = verifiedBody(row).length
        check(continuationKey("$id/$units/$digest") == CONTINUATION_BODY_KEY) {
            "待合并正文长度或摘要发生变化，已保留原书"
        }
        repairKnownContinuation(ContinuationRepair(id, target.seriesId, overlay?.seriesId, units, digest))
    }

    suspend fun repairKnownContinuation(plan: ContinuationRepair): Boolean = db.withTransaction {
        val row = dao.getItem(plan.item) ?: return@withTransaction false
        if (row.seriesId != plan.root) return@withTransaction false
        val binding = source(row).sourceBindingId
        check(binding.isReadingAuthor() && row.sourceObjectId == plan.root.removePrefix("novel:")) {
            "待合并章节的创作来源发生变化"
        }
        val actor = binding.removePrefix("infoset:author:").removeSuffix(":reading")
        val original = verifiedBody(row)
        check(original.length == plan.units && source(row).contentSha256 == plan.sha256) {
            "待合并正文的长度或摘要发生变化，已保留原书"
        }
        val members = dao.seriesMembers(plan.target)
        check(members.map { it.orderIndex } == (1..9).toList()) { "原书目录已变化，未自动合并" }
        val ids = members.map { it.readingItemId }.toSet()
        val overlay = plan.overlay
        if (overlay != null) {
            val owner = dao.getSeries(overlay)?.ownerActorId
            check(owner == null || owner == actor || owner == INFOSET_USER_ACTOR_ID) {
                "临时系列属于其他作者，未清理"
            }
            check(dao.seriesItems(overlay).all { it.readingItemId in ids } &&
                dao.seriesMembers(overlay).all { it.readingItemId in ids }) { "临时系列仍有关联章节，未清理" }
        }
        check(dao.seriesItems(plan.target).all { it.readingItemId in ids }) { "原书仍有其他章节，未自动合并" }
        val allowedSeries = setOfNotNull(plan.target, overlay)
        val trash = dao.groupMembers(removedReadingGroupId(INFOSET_USER_ACTOR_ID))
        check(trash.none { it.readingItemId == plan.item || it.readingItemId in ids }) { "请先恢复已移除的章节" }
        val prior = members.map { member ->
            val item = checkNotNull(dao.getItem(member.readingItemId))
            check(item.seriesId != null && item.seriesId in allowedSeries && !source(item).sourceBindingId.isReadingAuthor() &&
                (item.seriesId != plan.target || item.seriesOrder == member.orderIndex) &&
                dao.membershipsForChapter(item.readingItemId).all { it.seriesId in allowedSeries }) {
                "原书存在其他归属，未自动合并"
            }
            item.copy(seriesId = plan.target, seriesOrder = member.orderIndex)
        }
        for (member in members) {
            assign(member.readingItemId, plan.target, member.orderIndex)
            if (overlay != null) dao.removeImportMember(overlay, member.readingItemId)
        }
        val moved = attach(actor, plan.target, row.readingItemId, 10, System.currentTimeMillis())
        if (overlay != null) {
            check(dao.countSeriesItems(overlay) == 0 && dao.seriesMembers(overlay).isEmpty())
            dao.removeEmptyImportSeries(overlay)
            check(dao.getSeries(overlay) == null)
        }
        check(dao.getSeries(plan.root) == null &&
            writableChapters(actor, plan.target) == prior + moved && verifiedBody(moved) == original) {
            "合并结果读回不一致，已撤回"
        }
        true
    }
}

internal data class ContinuationRepair(
    val item: String, val target: String, val overlay: String?, val units: Int, val sha256: String,
) {
    val root get() = "novel:" + item.removePrefix("reading:")
}

// Resolve the exact legacy records locally. Do not publish raw library IDs or a manuscript digest.
private const val CONTINUATION_BOOK_KEY = "545449d7e59d8d1815850c6596566feb3500518c10d732dbf3b52adb1ca8b0b0"
private const val CONTINUATION_ITEM_KEY = "442dc9603e584990af2070ac005d2d2166615e8f87b89e054dea7184d73d7e93"
private const val CONTINUATION_OVERLAY_KEY = "df91e2b9a4766eaabb4b3a08bbf7840af007a782a35c3e9a7029c59659efe54f"
private const val CONTINUATION_BODY_KEY = "35911fbd90766633e604c78a493af6073d9509afa60e6433646354bfd7e63ea8"
private fun continuationKey(value: String) = sourceSha256(value.toByteArray())

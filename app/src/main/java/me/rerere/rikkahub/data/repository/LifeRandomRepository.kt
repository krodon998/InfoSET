package me.rerere.rikkahub.data.repository

import androidx.room.withTransaction
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlin.random.Random
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.DynamicPostEntity
import me.rerere.rikkahub.data.db.entity.DynamicPostStatuses
import me.rerere.rikkahub.data.db.entity.LifeRandomDrawEntity
import me.rerere.rikkahub.data.db.entity.LifeRandomPoolEntity
import me.rerere.rikkahub.data.db.entity.LifeRandomPoolIds
import me.rerere.rikkahub.data.db.entity.LifeRandomPoolKinds
import me.rerere.rikkahub.data.db.entity.LifeRandomPoolMemberEntity
import me.rerere.rikkahub.data.db.entity.MailboxLetterEntity
import me.rerere.rikkahub.data.db.entity.SourceObjectStates

object LifeMigrationTargets {
    const val MAILBOX = "mailbox"
    const val NOW = "moment"
    const val NOTE = "note"
    const val LOTTERY = "lottery"
    const val REWARD = "reward"
    const val ADULT = "adult_random"
    const val READING = "reading"
    const val DOCUMENT = "document"

    val random = setOf(NOTE, LOTTERY, REWARD, ADULT)
    val selectable = listOf(MAILBOX, NOW, NOTE, LOTTERY, REWARD, ADULT, READING, DOCUMENT)
}

fun lifeTargetLabel(target: String): String = when (target) {
    LifeMigrationTargets.MAILBOX -> "信箱"
    LifeMigrationTargets.NOW -> "此刻"
    LifeMigrationTargets.NOTE -> "纸条池"
    LifeMigrationTargets.LOTTERY -> "抽奖池"
    LifeMigrationTargets.REWARD -> "小奖励"
    LifeMigrationTargets.ADULT -> "成人随机池"
    LifeMigrationTargets.READING -> "书架"
    else -> "未分类"
}

private fun explicitLifeTarget(kind: String?): String? {
    val value = kind?.trim()?.lowercase().orEmpty()
    if (value.isBlank() || value in setOf("document", "markdown", "text")) return null
    return when {
        value in setOf("monthly_life_letter", "mailbox", "future_letter", "future-letter", "letter", "sealed_letter") ||
            value.contains("未来信") || value.contains("待拆信") -> LifeMigrationTargets.MAILBOX
        value in setOf("moment", "now", "dynamic_post", "dynamic-post", "timeline_post") ||
            value.contains("此刻") || value.contains("动态") -> LifeMigrationTargets.NOW
        value in setOf("note", "paper_note", "paper-note", "slip") ||
            value.contains("纸条") -> LifeMigrationTargets.NOTE
        value in setOf("lottery", "lottery_jar", "lottery-jar", "random") ||
            value.contains("抽奖") -> LifeMigrationTargets.LOTTERY
        value in setOf("reward", "small_reward", "small-reward") ||
            value.contains("奖励") -> LifeMigrationTargets.REWARD
        value in setOf("adult_random", "adult-random", "desire_fragment", "desire-fragment") ||
            value.contains("欲望") -> LifeMigrationTargets.ADULT
        value in setOf("reading", "reading_document", "reading-document", "novel", "work", "fiction") ||
            value.contains("小说") || value.contains("作品") -> LifeMigrationTargets.READING
        else -> null
    }
}

fun suggestLifeTarget(explicitKind: String?, path: String): String {
    explicitLifeTarget(explicitKind)?.let { return it }
    val p = path.lowercase()
    return when {
        archiveBook(path) || (lifeVolume(path) != null && !lifeIndex(path)) -> LifeMigrationTargets.READING
        "欲望碎片" in p -> LifeMigrationTargets.ADULT
        "抽奖罐" in p || "抽奖" in p -> LifeMigrationTargets.LOTTERY
        "小奖励" in p -> LifeMigrationTargets.REWARD
        "小纸条" in p || "纸条" in p -> LifeMigrationTargets.NOTE
        "此刻动态" in p -> LifeMigrationTargets.NOW
        "待拆信" in p || "延时信-" in p || "未来信" in p || "信箱" in p -> LifeMigrationTargets.MAILBOX
        "小说" in p || "作品" in p -> LifeMigrationTargets.READING
        else -> LifeMigrationTargets.DOCUMENT
    }
}

fun isLivingMigrationCandidate(target: String, path: String): Boolean {
    val fileName = path.substringAfterLast('/').lowercase()
    if (fileName == "readme.md" || fileName.startsWith("manifest.")) return false
    val sourceKind = sourceKindForPath(path)
    return when (target) {
        LifeMigrationTargets.READING -> sourceKind in setOf("markdown", "text", "epub", "pdf")
        LifeMigrationTargets.MAILBOX,
        LifeMigrationTargets.NOW,
        LifeMigrationTargets.NOTE,
        LifeMigrationTargets.LOTTERY,
        LifeMigrationTargets.REWARD,
        LifeMigrationTargets.ADULT -> sourceKind in setOf("markdown", "text")
        else -> false
    }
}

internal fun filterRandomCandidates(
    members: Collection<RandomPoolCandidate>,
    selectedPoolIds: Set<String>,
    excludedPoolIds: Set<String>,
): List<String> {
    val active = selectedPoolIds - excludedPoolIds
    return members.asSequence()
        .filter { it.poolId in active }
        .map { it.sourceObjectId }
        .distinct()
        .sorted()
        .toList()
}

data class LifeRandomDrawResult(
    val draw: LifeRandomDrawEntity,
    val title: String,
    val text: String,
    val sourcePath: String,
    val sourceAvailable: Boolean,
    val poolIds: List<String>,
)

data class LifeRouteResult(
    val objectId: String,
    val target: String,
    val targetRef: String?,
    val documentVersion: Int,
)

data class LifeMigrationSyncResult(
    val scanned: Int,
    val routed: Int,
    val failed: Int,
)

internal data class LifeMailboxSource(
    val title: String,
    val body: String,
    val writtenAt: Long,
    val unlockAt: Long,
)

internal fun decodeLifeSnapshot(bytes: ByteArray): String = bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF")

private fun stripFrontmatter(text: String): String {
    val clean = text.removePrefix("\uFEFF")
    val lines = clean.lines()
    if (lines.firstOrNull()?.trim() != "---") return clean
    val end = lines.drop(1).indexOfFirst { it.trim() == "---" }
    return if (end < 0) clean else lines.drop(end + 2).joinToString("\n")
}

private val lifeAuthorRegex = Regex("""^>\s*(?:作者|寄件人|From)[：:]\s*(.+?)\s*$""", RegexOption.IGNORE_CASE)

internal class MissingLetterDate : IllegalArgumentException("信件缺少开启日期，请指定后继续")

internal fun parseLifeMailboxSource(
    bytes: ByteArray,
    fallbackTitle: String,
    fallbackAt: Long,
    zone: ZoneId = ZoneId.of("Asia/Shanghai"),
    chosenDate: Long? = null,
): LifeMailboxSource {
    val text = stripFrontmatter(decodeLifeSnapshot(bytes))
    val lines = text.lines()
    val first = lines.indexOfFirst { it.isNotBlank() }
    require(first >= 0)
    val heading = lines[first].trim()
    val title = heading.takeIf { it.startsWith("# ") }?.removePrefix("# ")?.trim()
        ?.takeIf(String::isNotBlank) ?: fallbackTitle.substringAfterLast('/').substringBeforeLast('.')
    val timing = classifyLife(fallbackTitle, decodeLifeSnapshot(bytes), "mailbox", zone)
    require(!timing.invalidUnlock) { "开启时间格式错误，未迁入信箱" }
    val unlock = if (letterManifest(fallbackTitle) != null)
        maxOf(requireNotNull(chosenDate) { "生活信须核对同目录清单" }, timing.unlock ?: 0L)
    else timing.unlock ?: chosenDate ?: throw MissingLetterDate()
    var index = if (heading.startsWith("# ")) first + 1 else first
    while (index < lines.size && lines[index].isBlank()) index++
    var headerEnd = index
    while (headerEnd < lines.size && lines[headerEnd].trimStart().startsWith(">")) {
        headerEnd++
    }
    while (headerEnd < lines.size && lines[headerEnd].isBlank()) headerEnd++
    val body = lines.drop(headerEnd).joinToString("\n").trim().ifBlank { text.trim() }
    return LifeMailboxSource(title, body, timing.written ?: fallbackAt, unlock)
}

private fun lifeSurfaceBody(bytes: ByteArray): String {
    val text = stripFrontmatter(decodeLifeSnapshot(bytes))
    val lines = text.lines()
    var index = lines.indexOfFirst { it.isNotBlank() }.coerceAtLeast(0)
    if (lines.getOrNull(index)?.trim()?.startsWith("# ") == true) index++
    while (index < lines.size && lines[index].isBlank()) index++
    while (index < lines.size && lines[index].trimStart().startsWith(">")) index++
    while (index < lines.size && lines[index].isBlank()) index++
    return lines.drop(index).joinToString("\n").trim().ifBlank { text.trim() }
}

private fun lifeTitle(bytes: ByteArray, fallback: String): String {
    val text = stripFrontmatter(decodeLifeSnapshot(bytes))
    return text.lineSequence().map(String::trim)
        .firstOrNull { it.startsWith("# ") }
        ?.removePrefix("# ")?.trim()?.takeIf(String::isNotBlank)
        ?: fallback
}

class LifeRandomRepository(
    private val db: AppDatabase,
    private val migration: SourceMigrationRepository?,
    private val reading: ReadingRepository?,
    private val mailbox: MailboxRepository,
) {
    internal constructor(db: AppDatabase) : this(
        db = db,
        migration = null,
        reading = null,
        mailbox = MailboxRepository(db.mailboxLetterDao()),
    )
    private val dao = db.lifeRandomDao()
    private val sourceDao = db.sourceMigrationDao()
    private val dynamicDao = db.dynamicPostDao()

    fun observePools(): Flow<List<LifeRandomPoolEntity>> = dao.observePools()
    fun observeHistory(limit: Int = 10): Flow<List<LifeRandomDrawEntity>> = dao.observeHistory(limit.coerceIn(0, 10))

    internal fun observeSavedDraws(page: Int) = dao.observeSavedDraws(page.coerceAtLeast(0) * 10)

    internal suspend fun trimHistory() = dao.trimHistory()

    suspend fun ensureBuiltinPools(now: Long = System.currentTimeMillis()) {
        listOf(
            LifeRandomPoolEntity(LifeRandomPoolIds.LOTTERY, "抽奖罐罐", LifeRandomPoolKinds.LOTTERY, false, now, now),
            LifeRandomPoolEntity(LifeRandomPoolIds.NOTES, "小纸条", LifeRandomPoolKinds.NOTES, false, now, now),
            LifeRandomPoolEntity(LifeRandomPoolIds.REWARDS, "小奖励", LifeRandomPoolKinds.REWARDS, false, now, now),
            LifeRandomPoolEntity(LifeRandomPoolIds.ADULT, "欲望碎片", LifeRandomPoolKinds.ADULT, true, now, now),
        ).forEach { desired ->
            val prior = dao.getPool(desired.poolId)
            dao.upsertPool(desired.copy(createdAt = prior?.createdAt ?: desired.createdAt))
        }
    }

    private fun delayedLetter(path: String, bytes: ByteArray, description: LifeDescription): MailboxLetterEntity {
        val letter = requireNotNull(me.rerere.rikkahub.data.gifts.DelayedBoxArchiveParser.parseBoundEntry(path, bytes)) {
            "一年延时盒缺少原始开启日期"
        }
        return letter.copy(unlockAt = boxUnlock(path, description, letter.unlockAt),
            writtenAt = description.written ?: letter.writtenAt)
    }

    private fun checkedLifeTarget(path: String, bytes: ByteArray, kind: String?, manual: String?, chosenDate: Long? = null): String {
        val inferred = suggestLifeTarget(kind, path)
        if (sourceKindForPath(path) !in setOf("markdown", "text")) {
            require(inferred != LifeMigrationTargets.READING || manual == null || manual == inferred)
            return manual ?: inferred
        }
        val description = classifyLife(path, decodeLifeSnapshot(bytes), kind)
        require(!lifeIndex(path)) { "目录索引不作为正文迁入" }
        if (description.target == DELAYED) {
            require(manual == null || manual == LifeMigrationTargets.MAILBOX) { "信件只能迁入信箱" }
            delayedLetter(path, bytes, description)
            return LifeMigrationTargets.MAILBOX
        }
        val target = manual ?: description.target.takeUnless { it == UNCLASSIFIED }
            ?: if (archiveBook(path)) LifeMigrationTargets.DOCUMENT else inferred
        require((description.target != LifeMigrationTargets.MAILBOX && letterManifest(path) == null) || target == LifeMigrationTargets.MAILBOX) { "信件只能迁入信箱" }
        require(description.target != LifeMigrationTargets.READING || target == LifeMigrationTargets.READING) {
            "作品只能迁入书架"
        }
        require(!description.invalidUnlock && (description.unlock == null || target == LifeMigrationTargets.MAILBOX)) {
            "请核对锁定时间和信箱归属"
        }
        if (target == LifeMigrationTargets.MAILBOX) parseLifeMailboxSource(bytes, path, 0L, chosenDate = chosenDate)
        return target
    }

    suspend fun importAndRoute(
        bindingId: String,
        path: String,
        revisionOrBranch: String?,
        expectedBlobSha: String?,
        manualTarget: String? = null,
        chosenDate: Long? = null,
    ): LifeRouteResult {
        require(manualTarget == null || manualTarget in LifeMigrationTargets.selectable)
        val sourceMigration = requireNotNull(migration) { "Source migration service is unavailable" }
        val inspection = sourceMigration.inspectSourceRef(bindingId, path, revisionOrBranch, expectedBlobSha)
        val effectiveDate = letterManifest(inspection.path)?.let {
            val metadata = sourceMigration.inspectSourceRef(bindingId, it, inspection.revision)
            require(metadata.revision == inspection.revision) { "清单版本已变化，请重新预检" }
            requireNotNull(monthlyUnlock(inspection.path, metadata.bytes)) { "请核对同版本生活信清单的开启时间" }
        } ?: chosenDate
        val suggested = checkedLifeTarget(inspection.path, inspection.bytes, inspection.frontmatter?.kind, manualTarget, effectiveDate)
        val imported = sourceMigration.importInspected(
            inspection = inspection,
            objectId = null,
            expectedContentSha256 = inspection.contentSha256,
            targetKind = suggested,
        )
        return routeImported(imported.objectId, suggested, effectiveDate)
    }

    suspend fun importLocalAndRoute(
        sourceLocator: String,
        sourceBindingId: String,
        relativePath: String,
        bytes: ByteArray,
        manualTarget: String? = null,
        chosenDate: Long? = null,
    ): LifeRouteResult {
        require(manualTarget == null || manualTarget in LifeMigrationTargets.selectable)
        val target = checkedLifeTarget(relativePath, bytes, parseSourceFrontmatter(bytes)?.kind, manualTarget, chosenDate)
        val sourceMigration = requireNotNull(migration) { "Source migration service is unavailable" }
        val imported = sourceMigration.importLocalDocument(
            sourceLocator = sourceLocator,
            sourceBindingId = sourceBindingId,
            relativePath = relativePath,
            bytes = bytes,
            targetKind = target,
        )
        return routeImported(imported.objectId, target, chosenDate)
    }

    suspend fun setDrawEnabled(objectId: String, enabled: Boolean) = db.withTransaction {
        val members = dao.membersForSource(objectId)
        check(members.isNotEmpty())
        members.forEach { dao.upsertMember(it.copy(enabled = enabled)) }
    }

    suspend fun drawStates() = dao.allMembers().groupBy { it.sourceObjectId }
        .mapValues { (_, rows) -> rows.any { it.enabled } }

    suspend fun assignSnapshot(id: String, target: String) = db.withTransaction {
        val source = requireNotNull(sourceDao.getObject(id))
        require(source.state != SourceObjectStates.CONFLICT && source.documentVersion > 0 &&
            (source.targetKind !in LifeMigrationTargets.selectable || source.targetKind == LifeMigrationTargets.DOCUMENT || source.targetRef == null))
        require(target in LifeMigrationTargets.selectable && target != LifeMigrationTargets.DOCUMENT)
        val version = requireNotNull(sourceDao.getVersion(id, source.documentVersion))
        val kind = parseSourceFrontmatter(version.bytes)?.kind
        checkedLifeTarget(source.currentPath, version.bytes, kind, target)
        routeImported(id, target)
    }

    suspend fun deleteSnapshot(id: String) = db.withTransaction {
        val source = requireNotNull(sourceDao.getObject(id))
        require(source.state != SourceObjectStates.CONFLICT && source.documentVersion > 0)
        val linked = db.readingDao().getItemBySource(id)
        if (linked != null && (source.targetKind == "reading" || source.targetKind == "document")) {
            requireNotNull(reading).setShelfRemoved(INFOSET_USER_ACTOR_ID, listOf(linked.readingItemId), true)
            return@withTransaction
        }
        require(source.documentVersion == 1) { "存在冲突或多个版本，请先核对来源历史" }
        val blocked = "已有阅读、笔记、抽取或互动记录，保留原件"
        val books = db.readingDao()
        books.getItemBySource(id)?.let { book ->
            book.seriesId?.let { series ->
                books.removeImportMember(series, book.readingItemId)
                books.removeEmptyImportSeries(series)
            }
            check(books.removeUnusedImport(book.readingItemId) == 1) { blocked }
        }
        dao.membersForSource(id).forEach { check(dao.removeUndrawnImport(it.poolId, id) == 1) { blocked } }
        if (source.targetKind == LifeMigrationTargets.NOW)
            check(dynamicDao.removeUnreferencedImport("source-moment:" + id) == 1) { blocked }
        if (source.targetKind == LifeMigrationTargets.MAILBOX) {
            val row = mailbox.getLetter("source-mailbox:" + id)
            check(row != null && row.source == "import") { "共用信件请从信箱管理" }
            check(db.mailboxLetterDao().removeUnchangedImport(row.id, row.title, row.summary, row.salutation,
                row.body, row.signature, row.unlockAt, row.writtenAt, row.source, row.sourceRef) == 1) { blocked }
        }
        requireNotNull(migration).rollbackLatest(id)
        check((sourceDao.getObject(id)?.documentVersion ?: 0) == 0)
    }

    suspend fun routeImported(objectId: String, manualTarget: String? = null, chosenDate: Long? = null): LifeRouteResult {
        ensureBuiltinPools()
        val source = requireNotNull(sourceDao.getObject(objectId)) { "Source object not found" }
        require(source.documentVersion > 0) { "Source object has not been imported" }
        val target = if (manualTarget == LifeMigrationTargets.DOCUMENT &&
            source.targetKind in LifeMigrationTargets.selectable && source.targetKind != LifeMigrationTargets.DOCUMENT)
            source.targetKind else manualTarget ?: suggestLifeTarget(source.targetKind, source.currentPath)
        if (target == LifeMigrationTargets.MAILBOX) return db.withTransaction {
            check(sourceDao.getObject(objectId) == source)
            val ref = materializeMailbox(objectId, chosenDate)
            check(sourceDao.setTarget(objectId, target, ref, System.currentTimeMillis()) == 1)
            check(sourceDao.getObject(objectId)?.targetRef == ref)
            LifeRouteResult(objectId, target, ref, source.documentVersion)
        }
        val targetRef = when (target) {
            LifeMigrationTargets.READING -> {
                val readingRepository = requireNotNull(reading) { "Reading service is unavailable" }
                val item = readingRepository.materializeSourceObject(objectId)
                readingRepository.setShelfRemoved(INFOSET_USER_ACTOR_ID, listOf(item.readingItemId), false)
                readingItemRef(item.readingItemId).stableKey
            }
            LifeMigrationTargets.NOW -> materializeMoment(source.objectId)
            LifeMigrationTargets.NOTE,
            LifeMigrationTargets.LOTTERY,
            LifeMigrationTargets.REWARD,
            LifeMigrationTargets.ADULT -> materializeRandomMember(source.objectId, target)
            else -> null
        }
        check(sourceDao.setTarget(objectId, target, targetRef, System.currentTimeMillis()) == 1)
        return LifeRouteResult(objectId, target, targetRef, source.documentVersion)
    }

    suspend fun syncLivingSources(
        bindingId: String,
        revisionOrBranch: String? = null,
    ): LifeMigrationSyncResult {
        val sourceMigration = requireNotNull(migration) { "Source migration service is unavailable" }
        var after = ""
        var scanned = 0
        var routed = 0
        var failed = 0
        do {
            val page = sourceMigration.listSourceTree(
                bindingId = bindingId,
                revisionOrBranch = revisionOrBranch,
                after = after,
                limit = 500,
            )
            for (entry in page.entries) {
                val target = suggestLifeTarget(entry.targetKind, entry.path)
                if (!isLivingMigrationCandidate(target, entry.path)) continue
                scanned++
                runCatching {
                    importAndRoute(
                        bindingId = bindingId,
                        path = entry.path,
                        revisionOrBranch = page.revision,
                        expectedBlobSha = entry.blobSha,
                    )
                }.onSuccess { routed++ }.onFailure { failed++ }
            }
            after = page.next.orEmpty()
        } while (after.isNotEmpty())
        return LifeMigrationSyncResult(scanned, routed, failed)
    }

    internal suspend fun addPrize(actor: String, request: String, target: String, title: String, body: String): String =
        db.withTransaction {
            require(target in setOf(LifeMigrationTargets.LOTTERY, LifeMigrationTargets.REWARD, LifeMigrationTargets.NOTE))
            require(title.isNotBlank() && title.length <= 150 && '\n' !in title && body.isNotBlank())
            val input = authoredSource(actor, request, target, "# " + title.trim() + "\n\n" + body)
            val prior = sourceDao.getObject(input.objectId)
            if (prior == null) {
                SourceMigrationStore(db).importSnapshot(input)
                routeImported(input.objectId, target)
            } else require(prior.sourceBindingId == input.sourceBindingId && prior.contentSha256 == input.blobSha &&
                prior.targetKind == target) { "请为不同奖品使用新的 request_id" }
            check(dao.membersForSource(input.objectId).any { it.enabled }) { "该奖品已停用" }
            check(sourceDao.getVersion(input.objectId, 1)?.bytes?.contentEquals(input.bytes) == true)
            input.objectId
        }

    private suspend fun materializeRandomMember(objectId: String, target: String): String {
        val poolId = when (target) {
            LifeMigrationTargets.NOTE -> LifeRandomPoolIds.NOTES
            LifeMigrationTargets.REWARD -> LifeRandomPoolIds.REWARDS
            LifeMigrationTargets.ADULT -> LifeRandomPoolIds.ADULT
            else -> LifeRandomPoolIds.LOTTERY
        }
        val prior = dao.membersForSource(objectId).firstOrNull { it.poolId == poolId }
        dao.upsertMember(
            LifeRandomPoolMemberEntity(
                poolId = poolId,
                sourceObjectId = objectId,
                enabled = true,
                addedAt = prior?.addedAt ?: System.currentTimeMillis(),
            )
        )
        return "infoset.random/pool_member/" + poolId + ":" + objectId
    }

    private suspend fun materializeMailbox(objectId: String, chosenDate: Long?): String {
        val source = requireNotNull(sourceDao.getObject(objectId))
        val version = requireNotNull(sourceDao.getVersion(objectId, source.documentVersion))
        val description = classifyLife(source.currentPath, decodeLifeSnapshot(version.bytes), parseSourceFrontmatter(version.bytes)?.kind)
        if (description.target == DELAYED) {
            val letter = delayedLetter(source.currentPath, version.bytes, description)
            val ref = letterRef(letter.id).stableKey
            // A first import points at the source registry. A later edition appends its own
            // sealed letter, preserving the old letter and any existing openedAt.
            require(source.targetKind == LifeMigrationTargets.MAILBOX || source.targetRef == sourceObjectRef(objectId).stableKey)
            db.mailboxLetterDao().insertIfAbsent(letter)
            val saved = requireNotNull(mailbox.getLetter(letter.id))
            check(saved.source == "delayed_box" && saved.body == letter.body && saved.unlockAt >= letter.unlockAt) {
                "一年延时盒已有版本的锁定时间不一致"
            }
            return ref
        }
        val parsed = parseLifeMailboxSource(version.bytes, source.currentPath, version.createdAt, chosenDate = chosenDate)
        val id = "source-mailbox:" + objectId
        val prior = mailbox.getLetter(id)
        if (prior == null) {
            db.historicalFor(source, version.bytes)?.let { return letterRef(it).stableKey }
        }
        require(prior == null || parsed.unlockAt >= prior.unlockAt) { "新版本会提前解锁，请核对原信" }
        val sourceRef = buildJsonObject {
            put("sourceObjectId", objectId)
            put("sourceRef", sourceObjectRef(objectId).stableKey)
            put("sourcePath", source.currentPath)
            put("documentVersion", source.documentVersion)
            put("contentHash", source.contentSha256)
        }.toString()
        val row = MailboxLetterEntity(
            id = id,
            title = parsed.title,
            summary = prior?.summary,
            salutation = prior?.salutation,
            body = parsed.body,
            signature = prior?.signature,
            unlockAt = parsed.unlockAt,
            writtenAt = parsed.writtenAt,
            openedAt = prior?.openedAt,
            source = "import",
            sourceRef = sourceRef,
        )
        if (prior == null) mailbox.insert(row) else mailbox.update(row)
        return ObjectRef(InfoSetObjectTypes.MAILBOX_APP, InfoSetObjectTypes.MAILBOX_LETTER, id).stableKey
    }

    private suspend fun materializeMoment(objectId: String): String {
        val source = requireNotNull(sourceDao.getObject(objectId))
        val version = requireNotNull(sourceDao.getVersion(objectId, source.documentVersion))
        val id = "source-moment:" + objectId
        val prior = dynamicDao.getPost(id)
        val text = decodeLifeSnapshot(version.bytes)
        val author = text.lineSequence()
            .map(String::trim)
            .mapNotNull { lifeAuthorRegex.matchEntire(it)?.groupValues?.getOrNull(1) }
            .firstOrNull()?.take(40) ?: "Aire"
        val body = lifeSurfaceBody(version.bytes)
        val publishedAt = Regex("""\d{4}-\d{2}-\d{2}""")
            .find(source.currentPath)?.value
            ?.let { runCatching { LocalDate.parse(it).atStartOfDay(ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli() }.getOrNull() }
            ?: version.createdAt
        val now = System.currentTimeMillis()
        val row = DynamicPostEntity(
            id = id,
            authorId = "assistant:aire",
            authorLabel = author,
            body = body,
            status = DynamicPostStatuses.PUBLISHED,
            publishedAt = publishedAt,
            sourceKind = "SOURCE_MIGRATION",
            sourceRef = sourceObjectRef(objectId).stableKey,
            originalText = text,
            originalCreatedAt = publishedAt,
            createdAt = prior?.createdAt ?: now,
            updatedAt = now,
        )
        if (prior == null) dynamicDao.insertPost(row) else check(dynamicDao.updatePost(row) == 1)
        return ObjectRef(InfoSetObjectTypes.NOW_APP, InfoSetObjectTypes.NOW_POST, id).stableKey
    }

    suspend fun chooseSkyPool(
        selected: Set<String>, previous: String?, random: Random = Random.Default
    ): String {
        require(selected.isNotEmpty())
        val pools = selected.toList()
        val active = dao.drawablePools(pools, previous).ifEmpty {
            if (previous == null) emptyList() else dao.drawablePools(pools, null)
        }
        require(active.isNotEmpty()) { "所选天象还没有内容" }
        return active.random(random)
    }

    suspend fun draw(
        selectedPoolIds: Set<String>,
        excludedPoolIds: Set<String> = emptySet(),
        previousSourceObjectId: String? = null,
        now: Long = System.currentTimeMillis(),
        random: Random = Random.Default,
        observationMicros: Long? = null,
    ): LifeRandomDrawResult = db.withTransaction {
        ensureBuiltinPools(now)
        val selected = (selectedPoolIds - excludedPoolIds).toList()
        require(selected.isNotEmpty()) { "Choose at least one pool" }
        var previous = previousSourceObjectId
        var count = dao.drawableCount(selected, previous)
        if (count == 0L && previous != null) {
            previous = null
            count = dao.drawableCount(selected, null)
        }
        require(count > 0) { "Selected pools are empty" }
        val id = requireNotNull(dao.drawableAt(selected, previous, random.nextLong(count)))
        val source = requireNotNull(sourceDao.getObject(id))
        val version = requireNotNull(sourceDao.getVersion(id, source.documentVersion))
        val pools = dao.membersForSource(id).filter { it.enabled && it.poolId in selected }
            .map { it.poolId }.distinct().sorted()
        val cardIndex = if (pools.any { it == LifeRandomPoolIds.NOTES || it == LifeRandomPoolIds.LOTTERY }) {
            random.nextInt(poolCards(decodeLifeSnapshot(version.bytes)).size)
        } else null
        val draw = LifeRandomDrawEntity(
            drawId = skyReceipt(UUID.randomUUID().toString(), observationMicros, cardIndex),
            sourceObjectId = source.objectId,
            documentVersion = source.documentVersion,
            poolIdsJson = JsonArray(pools.map(::JsonPrimitive)).toString(),
            favorite = false,
            drawnAt = now,
        )
        dao.insertDraw(draw)
        dao.trimHistory()
        drawResult(draw, source.currentPath, source.state != SourceObjectStates.SOURCE_UNAVAILABLE, version.bytes, pools)
    }

    suspend fun readDraw(drawId: String): LifeRandomDrawResult {
        val draw = requireNotNull(dao.getDraw(drawId)) { "Draw not found" }
        val source = requireNotNull(sourceDao.getObject(draw.sourceObjectId)) { "Source object not found" }
        val version = requireNotNull(sourceDao.getVersion(draw.sourceObjectId, draw.documentVersion)) {
            "Draw snapshot is unavailable"
        }
        val pools = runCatching {
            Json.parseToJsonElement(draw.poolIdsJson).jsonArray.map { it.jsonPrimitive.content }
        }.getOrDefault(emptyList())
        return drawResult(
            draw,
            source.currentPath,
            source.state != SourceObjectStates.SOURCE_UNAVAILABLE,
            version.bytes,
            pools,
        )
    }

    suspend fun setFavorite(drawId: String, favorite: Boolean): LifeRandomDrawEntity = db.withTransaction {
        check(dao.setFavorite(drawId, favorite) == 1)
        val updated = requireNotNull(dao.getDraw(drawId))
        if (!favorite) dao.trimHistory()
        updated
    }

    private fun drawResult(
        draw: LifeRandomDrawEntity,
        path: String,
        sourceAvailable: Boolean,
        bytes: ByteArray,
        pools: List<String>,
    ): LifeRandomDrawResult {
        val original = decodeLifeSnapshot(bytes)
        val index = draw.drawId.substringAfter(":card:", "").toIntOrNull()
        val text = if (index == null) original else poolCards(original)[index]
        return LifeRandomDrawResult(
            draw = draw,
            title = lifeTitle(bytes, path.substringAfterLast('/').substringBeforeLast('.')),
            text = text,
            sourcePath = path,
            sourceAvailable = sourceAvailable,
            poolIds = pools,
        )
    }
}

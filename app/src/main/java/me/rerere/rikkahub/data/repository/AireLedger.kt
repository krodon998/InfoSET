package me.rerere.rikkahub.data.repository

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.ActorAuditEventEntity
import kotlin.uuid.Uuid
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.memory.universe.UniverseActor
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.data.model.MemoryFile

private val ledgerHeader = Regex("""\A---\nkind: aire_ledger\nrevision: ([a-f0-9]{40})\nblob: ([a-f0-9]{40})\n""")

internal fun MemoryFile.ledgerRevision(): String? =
    if (path == AIRE_LEDGER_LOCAL) ledgerHeader.find(content)?.groupValues?.get(1) else null

// A Git commit identifies its entire tree. On a verified current binding, the same
// revision and blob-checked local original need no repeat file download or re-projection.
internal fun MemoryFile.isCurrentLedgerAt(revision: String): Boolean {
    if (ledgerRevision() != revision || "\n---\n" !in content) return false
    val expected = ledgerHeader.find(content)?.groupValues?.get(2) ?: return false
    val raw = content.substringAfter("\n---\n").toByteArray()
    val sha = java.security.MessageDigest.getInstance("SHA-1")
    sha.update("blob ${raw.size}\u0000".toByteArray())
    return sha.digest(raw).joinToString("") { "%02x".format(it) } == expected
}

// A user can remove the local copy, then explicitly connect the same upstream file again.
// A fresh installation key keeps references to erased atoms permanently erased.
private val installationKey = Regex("""(?m)^installation: ([a-f0-9-]{36})$""")
internal fun MemoryFile.ledgerIdentityPath(): String {
    if (ledgerRevision() == null) return path
    val key = installationKey.find(content.substringBefore("\n---\n"))?.groupValues?.get(1)
    return if (key == null) path else "$path#$key"
}

private val localHashesHeader = Regex("""(?m)^local_generated_hashes: ([a-f0-9,]+)$""")
internal fun MemoryFile.localCanonicalHashes(): Set<String> =
    if (ledgerRevision() == null) emptySet() else localHashesHeader.find(content.substringBefore("\n---\n"))
        ?.groupValues?.get(1)?.split(',')?.filter { it.length == 64 }?.toSet().orEmpty()

private val syncedTotalHeader = Regex("""(?m)^synced_total_version: ([a-f0-9]{12})$""")
internal fun MemoryFile.syncedTotalVersion(): String? =
    if (ledgerRevision() == null) null else syncedTotalHeader.find(content.substringBefore("\n---\n"))?.groupValues?.get(1)

internal fun canPullCanonicalManaged(old: MemoryFile, remote: String, localTotalVersion: String?): Boolean =
    managedCanonicalEntries(old.content.substringAfter("\n---\n")) == managedCanonicalEntries(remote) ||
        localTotalVersion == null || old.syncedTotalVersion() == localTotalVersion

internal data class LedgerReceipt(
    val revision: String,
    val total: Int,
    val added: Int,
    val retired: Int,
    val placed: Int,
    val unchanged: Boolean = false,
) {
    fun summary(): String = if (unchanged) "账本已是最新版本，共 $total 条" else
        "账本共 $total 条，新增 $added 条，归入星系 $placed 条，旧版退出召回 $retired 条"
}

/** Only this one bound file. Pulling it never enables or writes to the ordinary two-way sync tree. */
internal class AireLedger(
    private val db: AppDatabase,
    private val files: MemoryRepository,
    private val galaxies: MemoryGalaxyService,
) {
    suspend fun refresh(library: String, github: GitHubHomeGateway, actor: UniverseActor, daydreamOwner: Uuid? = null): LedgerReceipt =
        withContext(Dispatchers.IO) {
            val old = files.getFile(library, AIRE_LEDGER_LOCAL)
            check(actor === UniverseActor.User || old?.ledgerRevision() != null) { "请先在记忆模型与同步接入长期记忆账本" }
            val binding = github.memoryBinding()
            val prefix = binding.pathPrefix?.trim('/')?.takeIf(String::isNotEmpty)
            val relative = if (prefix == null) AIRE_LEDGER_REMOTE else {
                require(AIRE_LEDGER_REMOTE.startsWith("$prefix/")) { "仓库绑定范围未包含长期记忆账本" }
                AIRE_LEDGER_REMOTE.removePrefix("$prefix/")
            }
            val revision = github.resolveRevision(binding.id, "main")
            if (old?.isCurrentLedgerAt(revision) == true) {
                check(github.memoryBinding() == binding &&
                    files.getFile(library, AIRE_LEDGER_LOCAL)?.version == old.version) {
                    "本机账本或仓库绑定已变化，请重试"
                }
                val total = db.memoryAtomDao().getAtomsBySource(library, AtomicMemoryRepository.MARKDOWN_SOURCE, AIRE_LEDGER_LOCAL)
                    .count { it.state != MemoryAtomState.TOMBSTONED.name }
                check(files.getFile(library, AIRE_LEDGER_LOCAL)?.version == old.version) { "本机账本已变化，请重试" }
                return@withContext LedgerReceipt(revision, total, 0, 0, 0, unchanged = true)
            }
            val remote = github.readTextFile(binding.id, relative, revision)
            check(remote.path == AIRE_LEDGER_REMOTE && github.memoryBinding() == binding) { "账本绑定已变化，请重新读取" }
            if (old != null) check(canPullCanonicalManaged(old, remote.text,
                files.getFile(library, me.rerere.rikkahub.data.ai.MEMORY_TOTAL_PATH)?.version)) {
                "账本同步区双方可能均有变化，已保留本机基线和远端原文；请先核对"
            }
            install(library, actor, old, revision, remote, daydreamOwner)
        }

    internal suspend fun install(
        library: String, actor: UniverseActor, old: MemoryFile?, revision: String, remote: GitHubTextFile,
        daydreamOwner: Uuid? = null,
        localHashes: Set<String> = emptySet(),
        totalVersion: String? = null,
    ): LedgerReceipt {
        require(actor === UniverseActor.User || actor is UniverseActor.Aire && old?.ledgerRevision() != null)
        require(remote.path == AIRE_LEDGER_REMOTE)
        require(listOf(revision, remote.sha).all { it.matches(Regex("[0-9a-f]{40}")) })
        check(old == null || old.ledgerRevision() != null) { "本机已有同名文档，请先核对来源" }
        val dao = db.memoryAtomDao()
        require(remote.text.toByteArray().size <= MemoryFile.MAX_BYTES) { "账本超出单文件上限，已保留本机版本" }
        val entries = parseLedger(remote.text)
        val instance = old?.ledgerIdentityPath()?.substringAfter('#', "") ?: run {
            val deleted = dao.tombstoneIds(library).toHashSet()
            if (deleted.isNotEmpty() && entries.any {
                    AtomicMemoryRepository.stableMarkdownId(library, AIRE_LEDGER_LOCAL, it.text) in deleted
                }) java.util.UUID.randomUUID().toString() else ""
        }
        val managed = managedCanonicalEntries(remote.text).mapTo(hashSetOf()) { canonicalFactHash(it.text) }
        val hashes = (old?.localCanonicalHashes().orEmpty() + localHashes).intersect(managed)
        val localHeader = if (hashes.isEmpty()) "" else "\nlocal_generated_hashes: " + hashes.sorted().joinToString(",")
        val syncVersion = totalVersion ?: old?.syncedTotalVersion()
        val syncHeader = syncVersion?.let { "\nsynced_total_version: $it" }.orEmpty()
        val extra = (if (instance.isEmpty()) "" else "\ninstallation: $instance") + localHeader + syncHeader
        val content = "---\nkind: aire_ledger\nrevision: $revision\nblob: " + remote.sha + extra +
            "\ntitle: 长期记忆账本\ndescription: Aire-memory · main · " + revision.take(8) +
            "\n---\n" + remote.text
        require(content.toByteArray().size <= MemoryFile.MAX_BYTES) { "账本超出单文件上限，已保留本机版本" }
        val previous = old?.let { ledgerHeader.find(it.content) }
        suspend fun live() = dao.getAtomsBySource(library, AtomicMemoryRepository.MARKDOWN_SOURCE, AIRE_LEDGER_LOCAL)
            .filterNot { it.state == MemoryAtomState.TOMBSTONED.name }.associateBy { it.id }
        if (old != null && previous?.groupValues?.get(2) == remote.sha && old.content.substringAfter("\n---\n") == remote.text &&
            old.localCanonicalHashes() == hashes && old.syncedTotalVersion() == syncVersion) {
            check(files.getFile(library, AIRE_LEDGER_LOCAL)?.version == old.version) { "本机账本已变化，请重试" }
            return LedgerReceipt(requireNotNull(old.ledgerRevision()), live().size, 0, 0, 0, unchanged = true)
        }
        galaxies.ensureUniverseBootstrap(library)
        var before = emptySet<String>()
        // The repository takes its writer lock before Room. Source, projected atoms and placements
        // either all commit or all roll back, including a concurrent refresh from another surface.
        return files.editSegmentFile(db, library, AIRE_LEDGER_LOCAL,
            old?.version ?: MemoryRepository.NEW_FILE_VERSION,
            content = {
                before = live().keys
                content
            },
            record = { _, _ ->
                val active = live()
                val added = active.keys - before
                var placed = 0
                val groups = added.groupBy { ledgerSeed(active.getValue(it).topic.orEmpty()) }
                val galaxyDao = db.memoryGalaxyDao()
                for ((seed, ids) in groups) {
                    val dest = galaxyDao.findBySeedKey(library, seed) ?: continue
                    if (dest.status != "ACTIVE" || dest.lockLevel == "FIXED" ||
                        (dest.manualHoldUntil ?: 0L) > System.currentTimeMillis()) continue
                    val fresh = ids.filter { galaxyDao.getMembershipsForAtom(it).isEmpty() }
                    if (fresh.isEmpty()) continue
                    galaxies.assign(library, actor, fresh, dest.id, reason = "接入长期记忆账本 · " + revision.take(8))
                    placed += fresh.size
                }
                check(active.isNotEmpty() || entries.all { it.section == "InfoSET 整理结果" &&
                    canonicalFactHash(it.text) in hashes }) { "账本没有可用记忆，已保留本机版本" }
                val retired = before - active.keys
                // The pull and only its material delta are committed atomically. No raw text,
                // tokens or model response are in this durable queue receipt.
                if (actor === UniverseActor.User && daydreamOwner != null && old != null &&
                    (added.isNotEmpty() || retired.isNotEmpty())) {
                    val owner = daydreamOwner.toString()
                    val id = java.util.UUID.nameUUIDFromBytes("daydream/$library/$owner/${old.version}/$revision".toByteArray()).toString()
                    db.daddyHomeDao().upsertAuditEvent(ActorAuditEventEntity(
                        id = id, actorId = owner, action = "canonical_daydream", executionSource = "LEDGER_DELTA",
                        sourceRef = library, targetRef = revision, result = "PENDING",
                        detail = me.rerere.rikkahub.utils.JsonInstant.encodeToString(ListSerializer(String.serializer()), added.sorted()),
                        occurredAt = System.currentTimeMillis(),
                    ))
                }
                LedgerReceipt(revision, active.size, added.size, retired.size, placed)
            },
        )
    }
}

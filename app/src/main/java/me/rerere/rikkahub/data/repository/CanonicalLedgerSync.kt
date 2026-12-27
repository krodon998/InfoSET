package me.rerere.rikkahub.data.repository

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import me.rerere.rikkahub.data.ai.MEMORY_DECISION_PATH
import me.rerere.rikkahub.data.ai.MEMORY_TOTAL_PATH
import me.rerere.rikkahub.data.ai.RecallIntent
import me.rerere.rikkahub.data.ai.ledgerFact
import me.rerere.rikkahub.data.ai.ledgerCoverage
import me.rerere.rikkahub.data.ai.LedgerCoverageGalaxy
import me.rerere.rikkahub.data.ai.hasCanonicalCoverage
import me.rerere.rikkahub.data.ai.galaxyLedgerPath
import me.rerere.rikkahub.data.ai.parseLedger as parseSelection
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.getAssistantById
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.memory.universe.UniverseActor
import me.rerere.rikkahub.data.model.MemoryFile
import me.rerere.rikkahub.service.gitBlobId
import kotlin.uuid.Uuid

internal const val CANONICAL_START = "<!-- InfoSET:canonical:v1 -->"
internal const val CANONICAL_END = "<!-- /InfoSET:canonical:v1 -->"

private data class ManagedSection(val prefix: String, val body: String?, val suffix: String) {
    val human get() = prefix + suffix
    fun render(section: String?): String {
        if (section == null) return human
        val gap = if (body != null || prefix.endsWith("\n\n")) "" else if (prefix.endsWith("\n")) "\n" else "\n\n"
        return prefix + gap + section + suffix
    }
}

private fun splitManaged(content: String): ManagedSection {
    val start = content.indexOf(CANONICAL_START)
    val end = content.indexOf(CANONICAL_END)
    if (start == -1 && end == -1) return ManagedSection(content, null, "")
    require(start >= 0 && end > start && content.indexOf(CANONICAL_START, start + 1) == -1 &&
        content.indexOf(CANONICAL_END, end + 1) == -1) { "账本同步区标记冲突，需人工核对" }
    val last = end + CANONICAL_END.length
    return ManagedSection(content.substring(0, start), content.substring(start, last), content.substring(last))
}

/** Generated rows are portable canonical facts from another end, but never an independent
 * source for the same installation which produced them from revocable chat evidence. */
internal fun managedCanonicalEntries(text: String): List<LedgerEntry> =
    splitManaged(text).body?.let { parseLedger(it) }.orEmpty()

internal fun canonicalFactHash(text: String): String =
    me.rerere.rikkahub.data.ai.memoryStamp(parseLedger("## 整理结果\n- $text").single().text)

/** Three-way merge of the ONE canonical markdown. Human regions are never rewritten;
 * concurrent edits to the generated region are conflicts, not timestamp wins. */
internal fun mergeCanonicalLedger(base: String, remote: String, facts: List<String>): String {
    val old = splitManaged(base)
    val actual = splitManaged(remote)
    require(facts.all { it.isNotBlank() && '\n' !in it && '\r' !in it &&
        CANONICAL_START !in it && CANONICAL_END !in it })
    val humanFacts = runCatching { parseLedger(actual.human).map { it.text }.toSet() }.getOrDefault(emptySet())
    val clean = facts.distinct().filterNot { it in humanFacts }
    val generated = clean.takeIf { it.isNotEmpty() }?.let {
        CANONICAL_START + "\n## InfoSET 整理结果\n" + it.joinToString("\n") { fact -> "- $fact" } + "\n" + CANONICAL_END
    }
    if (actual.body != old.body && generated != actual.body) {
        if (generated == old.body) return remote // remote-only edited generated data, retain it
        error("账本同步区双方已修改，本机整理与远端原文均保留，请核对")
    }
    val next = actual.render(generated)
    require(next.toByteArray().size <= MemoryFile.MAX_BYTES) { "账本超过文件上限，保留原版本" }
    parseLedger(next) // ensure complete, structured, no forbidden fields before external write
    return next
}

internal class CanonicalLedgerSync(
    private val db: AppDatabase,
    private val records: MemoryRepository,
    private val atoms: AtomicMemoryRepository,
    private val galaxies: MemoryGalaxyRepository,
    private val chats: ConversationRepository,
    private val store: SettingsStore,
    private val gateway: GitHubHomeGateway,
    private val home: DaddyHomeRepository,
    private val ledger: AireLedger,
) {
    companion object { private val lane = Mutex() }

    private fun relativePath(prefix: String?): String {
        val root = prefix?.trim('/')?.takeIf { it.isNotBlank() } ?: return AIRE_LEDGER_REMOTE
        require(AIRE_LEDGER_REMOTE.startsWith("$root/")) { "仓库绑定范围未包含长期记忆账本" }
        return AIRE_LEDGER_REMOTE.removePrefix("$root/")
    }

    /** Cheap pre-dream check: only resolve the branch, never scan the repository. */
    suspend fun checkRevision(library: String): String? {
        if (store.awaitLoaded().memorySync[library]?.canonicalWriteEnabled != true) return null
        val local = records.getFile(library, AIRE_LEDGER_LOCAL) ?: return null
        val binding = gateway.memoryBinding()
        relativePath(binding.pathPrefix)
        val revision = gateway.resolveRevision(binding.id, "main")
        return if (local.isCurrentLedgerAt(revision)) "账本已核对" else "远端版本有变化，等本轮完成后合并"
    }

    private data class Export(val versions: Map<String, String>, val facts: List<String>, val localFacts: Set<String>)

    private suspend fun export(library: String): Export {
        val assistants = store.awaitLoaded().assistants.filter { it.memoryId == library }
        check(assistants.any { it.enableMemory })
        val archived = assistants.flatMap { a ->
            chats.observeBranchMetadata(a.id).first().mapNotNull { it.join?.archiveId?.toString() }
        }.toSet()
        val guard = RecallIntent("", archived)
        val excluded = atoms.recallScopes(library).keys + atoms.excludedSources(library, guard)
        val edges = atoms.ledgerSourceEdges(library)
        val liveAtoms = atoms.getAtoms(library)
        val liveFacts = liveAtoms.asSequence().filter { it.id !in excluded && !guard.personal(it) &&
            (it.sourceKind != AtomicMemoryRepository.MARKDOWN_SOURCE || it.sourceRef == AIRE_LEDGER_LOCAL) }
            .mapNotNull { atom -> atom.ledgerFact(edges[atom.id].orEmpty())?.let { atom.id to it } }.toMap()
        val decision = requireNotNull(records.getFile(library, MEMORY_DECISION_PATH)) { "请先完成记忆决策" }
        val decisionPage = requireNotNull(parseSelection(decision.content))
        check(decisionPage.refs.all { ref -> liveFacts.values.any { it.ref == ref } }) { "决策证据已经变动，请先更新" }
        val total = requireNotNull(records.getFile(library, MEMORY_TOTAL_PATH)) { "请先完成长期总账本决策" }
        val totalPage = requireNotNull(parseSelection(total.content))
        check(totalPage.refs.all { ref -> liveFacts.values.any { it.ref == ref } } &&
            decisionPage.refs.all { it in totalPage.refs }) { "总账本或注入证据已变动，请先更新" }
        val versions = linkedMapOf(MEMORY_DECISION_PATH to decision.version, MEMORY_TOTAL_PATH to total.version)
        val selected = totalPage.refs.toSet()
        val galaxyRefs = linkedSetOf<String>()
        val coverageRows = mutableListOf<LedgerCoverageGalaxy>()
        // Only selected, currently live galaxy facts, not the small conversational injection and not raw chat.
        for (row in db.memoryGalaxyDao().getGalaxies(library).filter { it.status == "ACTIVE" && !guard.sensitive(it.name) }.sortedBy { it.id }) {
            val ids = db.memoryGalaxyDao().getMembershipsForGalaxy(row.id).map { it.atomId }
            val facts = ids.mapNotNull(liveFacts::get).associateBy { it.ref }
            val path = galaxyLedgerPath(row.id)
            val file = records.getFile(library, path)
            if (file == null && facts.isEmpty()) {
                coverageRows += LedgerCoverageGalaxy(row.id, row.name, emptyList(), emptyList())
                continue
            }
            checkNotNull(file) { "仍有星系账本未完成" }
            val page = requireNotNull(parseSelection(file.content))
            check(page.refs.all { it in facts }) { "星系证据已变动，请先整理" }
            versions[path] = file.version
            galaxyRefs += page.refs
            coverageRows += LedgerCoverageGalaxy(row.id, row.name, facts.values.toList(), page.refs)
        }
        val canonicalFacts = liveAtoms.filter { it.sourceKind == AtomicMemoryRepository.MARKDOWN_SOURCE &&
            it.sourceRef == AIRE_LEDGER_LOCAL }.mapNotNull { liveFacts[it.id] }
        val canonicalRefs = canonicalFacts.mapTo(hashSetOf()) { it.ref }
        check(hasCanonicalCoverage(totalPage, decisionPage, ledgerCoverage(coverageRows, canonicalFacts))) {
            "总账本尚未核验最新的完整星系与来源变化，请先更新决策"
        }
        check(selected.all { it in galaxyRefs || it in canonicalRefs }) { "总账本含已不属于现行星系的证据，请重新决策" }
        val previous = records.getFile(library, AIRE_LEDGER_LOCAL)
        val remoteManaged = previous?.content?.substringAfter("\n---\n")?.let(::managedCanonicalEntries)
            .orEmpty().mapTo(hashSetOf()) { it.text }
        val own = previous?.localCanonicalHashes().orEmpty()
        val result = mutableListOf<String>()
        val localFacts = linkedSetOf<String>()
        for (atom in liveAtoms.sortedWith(compareBy({ it.occurredAt ?: it.createdAt }, { it.id }))) {
            val fact = liveFacts[atom.id] ?: continue
            if (fact.ref !in selected) continue
            if (atom.sourceKind == AtomicMemoryRepository.MARKDOWN_SOURCE && atom.sourceRef == AIRE_LEDGER_LOCAL) {
                if (atom.topic == "InfoSET 整理结果" && fact.text in remoteManaged &&
                    canonicalFactHash(fact.text) !in own) result += fact.text
                continue
            }
            if (atom.sourceKind != AtomicMemoryRepository.CHAT_SOURCE) continue
            val sources = edges[atom.id].orEmpty()
            if (sources.isEmpty() || sources.any { it.first != AtomicMemoryRepository.CHAT_SOURCE }) continue
            // Each supporting turn must still exist and belong to an eligible owner.
            val valid = sources.all { (_, ref) ->
                val id = runCatching { Uuid.parse(ref.substringBefore('#')) }.getOrNull() ?: return@all false
                if (id.toString() in archived) return@all false
                val chat = chats.getConversationById(id) ?: return@all false
                val owner = store.settingsFlow.value.getAssistantById(chat.assistantId) ?: return@all false
                owner.memoryId == library && owner.enableMemory && AtomQueue.sourceText(chat, ref) != null
            }
            if (valid) {
                result += fact.text
                localFacts += canonicalFactHash(fact.text)
            }
        }
        return Export(versions, result.distinct(), localFacts)
    }

    /** Explicit opt-in and the existing GitHub scoped grants are both required.
     * Revision, binding, sources and local decision are checked again right before PUT.
     * The GitHub contents SHA provides the final compare-and-set against a concurrent edit. */
    suspend fun synchronize(library: String): String = lane.withLock {
        val policy = requireNotNull(store.awaitLoaded().memorySync[library]) { "尚未开启总账本同步" }
        check(policy.canonicalWriteEnabled) { "尚未开启总账本同步" }
        val binding = gateway.memoryBinding()
        home.requireCapability(DaddyCapability.MEMORY_READ)
        home.requireCapability(DaddyCapability.MEMORY_WRITE)
        val path = relativePath(binding.pathPrefix)
        val local = requireNotNull(records.getFile(library, AIRE_LEDGER_LOCAL)) { "请先接入长期记忆账本" }
        check(local.ledgerRevision() != null && local.isCurrentLedgerAt(requireNotNull(local.ledgerRevision()))) { "本机账本未核验" }
        val revision = gateway.resolveRevision(binding.id, "main")
        val remote = gateway.readTextFile(binding.id, path, revision)
        check(remote.path == AIRE_LEDGER_REMOTE && gitBlobId(remote.text) == remote.sha)
        val plan = export(library)
        val next = mergeCanonicalLedger(local.content.substringAfter("\n---\n"), remote.text, plan.facts)
        check(store.awaitLoaded().memorySync[library] == policy && gateway.memoryBinding() == binding &&
            records.getFile(library, AIRE_LEDGER_LOCAL)?.version == local.version &&
            export(library) == plan) { "账本或证据已经变动，请重新核对" }
        if (next == remote.text) {
            ledger.install(library, UniverseActor.Aire("canonical-sync"), local, revision, remote, localHashes = plan.localFacts, totalVersion = plan.versions[MEMORY_TOTAL_PATH])
            return@withLock "总账本已一致"
        }
        home.requireCapability(DaddyCapability.GITHUB_DIRECT_MAIN, "${binding.owner}/${binding.repository}")
        val commit = gateway.writeTextFile(binding.id, path, next, "更新长期记忆总账本", "main", remote.sha)
        check(commit.matches(Regex("[0-9a-f]{40}"))) { "远端写入回执未确认，请重新刷新" }
        val written = gateway.readTextFile(binding.id, path, commit)
        check(written.path == AIRE_LEDGER_REMOTE && written.text == next && gitBlobId(next) == written.sha)
        check(store.awaitLoaded().memorySync[library] == policy && gateway.memoryBinding() == binding)
        ledger.install(library, UniverseActor.Aire("canonical-sync"), local, commit, written, localHashes = plan.localFacts, totalVersion = plan.versions[MEMORY_TOTAL_PATH])
        "总账本同步完成"
    }
}

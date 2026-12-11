package me.rerere.rikkahub.data.memory.universe

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import me.rerere.rikkahub.data.memory.universe.sync.GalaxySyncConflictPayload

internal enum class ProposalInboxKind {
    ANALYZER,
    AIRE_REQUEST,
    UNDO_REQUEST,
}

internal data class ProposalInboxItem(
    val id: String,
    val kind: String,
    val category: ProposalInboxKind,
    val reason: String?,
    val basisLines: List<String>,
    val score: Double,
    val runsObserved: Int,
    val firstSeenAt: Long,
    val lastSeenAt: Long,
    val expiresAt: Long?,
    val targetNames: List<String>,
    val atomCount: Int,
)

internal data class SyncConflictItem(
    val proposalId: String,
    val galaxyName: String,
    val diffLines: List<String>,
    val localName: String,
    val remoteName: String,
    val localDescription: String?,
    val remoteDescription: String?,
    val localStatus: String,
    val remoteStatus: String,
    val localLock: String,
    val remoteLock: String,
    val localMembershipCount: Int,
    val remoteMembershipCount: Int,
    val localAliases: List<String>,
    val remoteAliases: List<String>,
    val technicalInfo: Map<String, String>,
)

internal sealed interface UndoPreviewUiModel {
    val changeId: String
    val galaxyNames: List<String>
    val affectedAtomCount: Int

    data class Direct(
        override val changeId: String,
        override val galaxyNames: List<String>,
        override val affectedAtomCount: Int,
    ) : UndoPreviewUiModel

    data class CascadeRequired(
        override val changeId: String,
        override val galaxyNames: List<String>,
        override val affectedAtomCount: Int,
        val laterChanges: List<InspectorChangeItem>,
    ) : UndoPreviewUiModel

    data class Unavailable(
        override val changeId: String,
        override val galaxyNames: List<String>,
        override val affectedAtomCount: Int,
        val reason: String,
    ) : UndoPreviewUiModel
}

internal class GovernanceReadModel(
    private val service: MemoryGalaxyService,
) {
    private val json =
        Json {
            ignoreUnknownKeys = true
            isLenient = true
        }
    private val inspector = ChangeInspectorReadModel(service)

    suspend fun proposals(library: String): List<ProposalInboxItem> =
        service.pendingProposals(library)
            .asSequence()
            .filter { it.kind != "SYNC_CONFLICT" }
            .map { proposal ->
                val operation =
                    runCatching {
                        json.decodeFromString<PendingGalaxyOperation>(proposal.payloadJson)
                    }.getOrNull()
                val basis = parseObject(proposal.basisJson)
                val requestedBy =
                    (basis?.get("requestedBy") as? JsonPrimitive)
                        ?.contentOrNull
                        ?.lowercase()
                val category =
                    when {
                        proposal.kind == "UNDO" -> ProposalInboxKind.UNDO_REQUEST
                        requestedBy == "aire" -> ProposalInboxKind.AIRE_REQUEST
                        else -> ProposalInboxKind.ANALYZER
                    }
                val ids =
                    (
                        operation?.sourceIds.orEmpty() +
                            listOfNotNull(operation?.targetId)
                    ).distinct()
                ProposalInboxItem(
                    id = proposal.id,
                    kind = proposal.kind,
                    category = category,
                    reason = operation?.reason,
                    basisLines = readableBasis(basis),
                    score = proposal.score,
                    runsObserved = proposal.runsObserved,
                    firstSeenAt = proposal.firstSeenAt,
                    lastSeenAt = proposal.lastSeenAt,
                    expiresAt = proposal.expiresAt,
                    targetNames = ids.flatMap { targetNames(library, it) }.distinct(),
                    atomCount = operation?.atomIds?.distinct()?.size ?: 0,
                )
            }
            .toList()

    suspend fun syncConflicts(library: String): List<SyncConflictItem> =
        service.pendingProposals(library)
            .asSequence()
            .filter { it.kind == "SYNC_CONFLICT" }
            .mapNotNull { proposal ->
                val payload =
                    runCatching {
                        json.decodeFromString<GalaxySyncConflictPayload>(proposal.payloadJson)
                    }.getOrNull() ?: return@mapNotNull null
                val basis = parseObject(proposal.basisJson)
                val local = payload.local
                val remote = payload.remote
                val localMembers = local.memberships.map { it.atomId }.toSet()
                val remoteMembers = remote.memberships.map { it.atomId }.toSet()
                val localAliases = local.aliases.map { it.alias }.distinct()
                val remoteAliases = remote.aliases.map { it.alias }.distinct()

                SyncConflictItem(
                    proposalId = proposal.id,
                    galaxyName = local.galaxy.name,
                    diffLines =
                        buildList {
                            if (local.galaxy.name != remote.galaxy.name) {
                                add("名称：本机「${local.galaxy.name}」→ 远端「${remote.galaxy.name}」")
                            }
                            if (local.galaxy.description != remote.galaxy.description) {
                                add("说明内容不同")
                            }
                            if (local.galaxy.status != remote.galaxy.status) {
                                add("状态：${statusLabel(local.galaxy.status)} → ${statusLabel(remote.galaxy.status)}")
                            }
                            if (local.galaxy.lockLevel != remote.galaxy.lockLevel) {
                                add("锁定：${lockLabel(local.galaxy.lockLevel)} → ${lockLabel(remote.galaxy.lockLevel)}")
                            }
                            if (localMembers != remoteMembers) {
                                val onlyLocal = (localMembers - remoteMembers).size
                                val onlyRemote = (remoteMembers - localMembers).size
                                add(
                                    "归属：本机 ${localMembers.size} 颗，远端 ${remoteMembers.size} 颗" +
                                        "（仅本机 ${onlyLocal}，仅远端 ${onlyRemote}）"
                                )
                            }
                            if (localAliases != remoteAliases) {
                                add("旧名记录不同")
                            }
                            if (isEmpty()) add("结构内容一致，来源版本不同")
                        },
                    localName = local.galaxy.name,
                    remoteName = remote.galaxy.name,
                    localDescription = local.galaxy.description,
                    remoteDescription = remote.galaxy.description,
                    localStatus = local.galaxy.status,
                    remoteStatus = remote.galaxy.status,
                    localLock = local.galaxy.lockLevel,
                    remoteLock = remote.galaxy.lockLevel,
                    localMembershipCount = localMembers.size,
                    remoteMembershipCount = remoteMembers.size,
                    localAliases = localAliases,
                    remoteAliases = remoteAliases,
                    technicalInfo =
                        buildMap {
                            primitive(basis, "binding")?.let { put("binding", it) }
                            primitive(basis, "branch")?.let { put("branch", it) }
                            primitive(basis, "path")?.let { put("path", it) }
                            primitive(basis, "localHash")?.let { put("localHash", it) }
                            primitive(basis, "remoteHash")?.let { put("remoteHash", it) }
                        },
                )
            }
            .toList()

    suspend fun undoPreview(
        library: String,
        changeId: String,
    ): UndoPreviewUiModel =
        when (
            val preview =
                service.previewUndo(
                    library = library,
                    actor = UniverseActor.User,
                    changeId = changeId,
                )
        ) {
            is UndoPreviewResult.Direct ->
                UndoPreviewUiModel.Direct(
                    changeId = preview.changeId,
                    galaxyNames = preview.impact.galaxyNames,
                    affectedAtomCount = preview.impact.affectedAtomCount,
                )

            is UndoPreviewResult.CascadeRequired ->
                UndoPreviewUiModel.CascadeRequired(
                    changeId = preview.changeId,
                    galaxyNames = preview.impact.galaxyNames,
                    affectedAtomCount = preview.impact.affectedAtomCount,
                    laterChanges =
                        preview.laterChangeIds.mapNotNull { laterId ->
                            service.change(library, laterId)?.let(inspector::toItem)
                        },
                )

            is UndoPreviewResult.Unavailable ->
                UndoPreviewUiModel.Unavailable(
                    changeId = preview.changeId,
                    galaxyNames = preview.impact.galaxyNames,
                    affectedAtomCount = preview.impact.affectedAtomCount,
                    reason = preview.reason,
                )
        }

    private suspend fun targetNames(
        library: String,
        reference: String,
    ): List<String> =
        runCatching {
            when (val resolved = service.resolve(library, reference)) {
                is GalaxyResolution.Resolved -> listOf(resolved.galaxy.name)
                is GalaxyResolution.Split -> resolved.children.map { it.name }
            }
        }.getOrDefault(emptyList())

    private fun readableBasis(root: JsonObject?): List<String> {
        if (root == null) return emptyList()
        val lines = mutableListOf<String>()
        collectReadable(root, lines)
        return lines.distinct().take(8)
    }

    private fun collectReadable(
        element: JsonElement,
        output: MutableList<String>,
        key: String? = null,
    ) {
        when (element) {
            is JsonObject ->
                element.forEach { (childKey, value) ->
                    if (childKey.lowercase() !in HIDDEN_BASIS_KEYS) {
                        collectReadable(value, output, childKey)
                    }
                }

            is JsonArray ->
                if (element.isNotEmpty() && key != null && element.all { it is JsonPrimitive }) {
                    output += "${basisLabel(key)}：${element.size} 项"
                }

            is JsonPrimitive -> {
                val text = element.contentOrNull ?: return
                if (key == null || text.isBlank()) return
                when {
                    element.doubleOrNull != null ->
                        output += "${basisLabel(key)}：${formatNumber(element.doubleOrNull!!)}"
                    element.intOrNull != null ->
                        output += "${basisLabel(key)}：${element.intOrNull}"
                    text.length <= 80 ->
                        output += "${basisLabel(key)}：$text"
                }
            }
        }
    }

    private fun basisLabel(key: String): String =
        when (key.lowercase()) {
            "cohesion" -> "聚合度"
            "overlap" -> "重叠度"
            "score" -> "评分"
            "runsobserved", "runs_observed" -> "连续观察"
            "reason" -> "依据"
            "analysis_basis" -> "分析依据"
            "requestedby" -> "发起方"
            else -> key.replace('_', ' ')
        }

    private fun formatNumber(value: Double): String =
        if (value in 0.0..1.0) {
            "${(value * 100.0).toInt()}%"
        } else {
            "%.2f".format(value)
        }

    private fun parseObject(raw: String?): JsonObject? =
        raw?.takeIf(String::isNotBlank)?.let {
            runCatching { json.parseToJsonElement(it) as? JsonObject }.getOrNull()
        }

    private fun primitive(root: JsonObject?, key: String): String? =
        (root?.get(key) as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)

    private fun statusLabel(value: String): String =
        when (value) {
            "ACTIVE" -> "使用中"
            "REVIEW" -> "待整理"
            "ARCHIVED" -> "已归档"
            "MERGED" -> "已并入"
            "SPLIT" -> "已拆分"
            else -> value
        }

    private fun lockLabel(value: String): String =
        when (value) {
            "FIXED" -> "固定结构"
            "CONFIRM" -> "需要确认"
            else -> "开放整理"
        }

    private companion object {
        val HIDDEN_BASIS_KEYS =
            setOf(
                "proposal_id",
                "galaxy_id",
                "source_id",
                "target_id",
                "actorid",
                "actor_id",
                "binding",
                "branch",
                "path",
                "localhash",
                "remotehash",
                "revisions",
            )
    }
}

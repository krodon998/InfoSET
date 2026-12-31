package me.rerere.rikkahub.data.model

import kotlinx.serialization.Serializable
import kotlin.uuid.Uuid

@Serializable
data class ConversationForkOrigin(val parentId: Uuid, val parentNode: Uuid, val childNode: Uuid, val partId: Uuid? = null, val waitForReply: Boolean = false)

data class BranchEndpoint(val conversationId: Uuid, val nodeId: Uuid)
data class BranchSwitch(val currentTitle: String, val nextTitle: String, val next: BranchEndpoint, val partId: Uuid? = null)
@Serializable
data class BranchJoin(
    val mainId: Uuid,
    val archiveId: Uuid,
    val afterNode: Uuid?,
    val actorId: String,
    val createdAt: Long,
    val summary: String,
    val topicNodeId: Uuid? = null,
    val topicMessageId: Uuid? = null,
    val label: String = "",
)

data class BranchMetadata(val id: Uuid, val title: String, val origin: ConversationForkOrigin?, val join: BranchJoin? = null)

/** Only persisted fork links join routes. Each fork point cycles through its own connected endpoints. */
internal fun branchSwitches(current: Uuid, rows: List<BranchMetadata>): Map<Uuid, BranchSwitch> {
    val metadata = rows.associateBy { it.id }
    val adjacent = mutableMapOf<BranchEndpoint, MutableSet<BranchEndpoint>>()
    for ((id, _, origin) in rows) {
        if (origin == null || origin.parentId !in metadata || origin.parentId == id) continue
        val parent = BranchEndpoint(origin.parentId, origin.parentNode)
        val child = BranchEndpoint(id, origin.childNode)
        adjacent.getOrPut(parent) { mutableSetOf() }.add(child)
        adjacent.getOrPut(child) { mutableSetOf() }.add(parent)
    }
    if (metadata[current]?.join != null) return emptyMap()
    return adjacent.keys.filter { it.conversationId == current }.mapNotNull { start ->
        val family = mutableSetOf(start)
        val pending = ArrayDeque(listOf(start))
        while (pending.isNotEmpty()) {
            for (other in adjacent[pending.removeFirst()].orEmpty()) {
                if (family.add(other)) pending.addLast(other)
            }
        }
        val ordered = family.filter { metadata[it.conversationId]?.join == null }.sortedBy { it.conversationId.toString() }
        if (ordered.size < 2) return@mapNotNull null
        val next = ordered[(ordered.indexOf(start) + 1) % ordered.size]
        val source = metadata.getValue(current)
        val destination = metadata.getValue(next.conversationId)
        val cut = destination.origin?.takeIf { it.parentId == current && it.parentNode == start.nodeId }
            ?: source.origin?.takeIf { it.childNode == start.nodeId }
        start.nodeId to BranchSwitch(source.title, destination.title, next, cut?.partId)
    }.toMap()
}

/** Includes older joins when traversing ancestry, but only live relatives may be chosen. */
internal fun joinCandidates(current: Uuid, rows: List<BranchMetadata>): List<BranchMetadata> {
    val byId = rows.associateBy { it.id }
    if (current !in byId || byId[current]?.join != null) return emptyList()
    val links = mutableMapOf<Uuid, MutableList<Uuid>>()
    rows.forEach { row ->
        row.origin?.parentId?.takeIf { it in byId }?.let { parent ->
            links.getOrPut(parent) { mutableListOf() }.add(row.id)
            links.getOrPut(row.id) { mutableListOf() }.add(parent)
        }
    }
    val family = mutableSetOf(current)
    val queue = ArrayDeque(listOf(current))
    while (queue.isNotEmpty()) {
        links[queue.removeFirst()].orEmpty().forEach { if (family.add(it)) queue.addLast(it) }
    }
    return rows.filter { it.id != current && it.id in family && it.join == null }
}

/** Only resolve for narration entry. Explicit archive links stay read-only. */
internal fun writableBranch(start: Uuid, owned: List<BranchMetadata>): Uuid? {
    val index = owned.associateBy { it.id }
    val visited = mutableSetOf<Uuid>()
    var current = start
    while (visited.add(current)) {
        val row = index[current] ?: return null
        val join = row.join ?: return current
        if (join.archiveId != current) return null
        current = join.mainId
    }
    return null
}

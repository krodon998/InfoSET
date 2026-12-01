package me.rerere.rikkahub.data.model

import kotlinx.serialization.Serializable
import kotlin.uuid.Uuid

@Serializable
data class ConversationForkOrigin(val parentId: Uuid, val parentNode: Uuid, val childNode: Uuid, val partId: Uuid? = null)

data class BranchEndpoint(val conversationId: Uuid, val nodeId: Uuid)
data class BranchSwitch(val currentTitle: String, val nextTitle: String, val next: BranchEndpoint, val partId: Uuid? = null)
data class BranchMetadata(val id: Uuid, val title: String, val origin: ConversationForkOrigin?)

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
    return adjacent.keys.filter { it.conversationId == current }.associate { start ->
        val family = mutableSetOf(start)
        val pending = ArrayDeque(listOf(start))
        while (pending.isNotEmpty()) {
            for (other in adjacent[pending.removeFirst()].orEmpty()) {
                if (family.add(other)) pending.addLast(other)
            }
        }
        val ordered = family.sortedBy { it.conversationId.toString() }
        val next = ordered[(ordered.indexOf(start) + 1) % ordered.size]
        val source = metadata.getValue(current)
        val destination = metadata.getValue(next.conversationId)
        val cut = destination.origin?.takeIf { it.parentId == current && it.parentNode == start.nodeId }
            ?: source.origin?.takeIf { it.childNode == start.nodeId }
        start.nodeId to BranchSwitch(source.title, destination.title, next, cut?.partId)
    }
}

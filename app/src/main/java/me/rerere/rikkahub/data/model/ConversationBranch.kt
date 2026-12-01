package me.rerere.rikkahub.data.model

import kotlinx.serialization.Serializable
import kotlin.uuid.Uuid

@Serializable
data class ConversationForkOrigin(val parentId: Uuid, val parentNode: Uuid, val childNode: Uuid)

data class BranchEndpoint(val conversationId: Uuid, val nodeId: Uuid)
data class BranchSwitch(val currentTitle: String, val nextTitle: String, val next: BranchEndpoint)
data class BranchMetadata(val id: Uuid, val title: String, val origin: ConversationForkOrigin?)

/** Only persisted fork links join routes. Each fork point cycles through its own connected endpoints. */
internal fun branchSwitches(current: Uuid, rows: List<BranchMetadata>): Map<Uuid, BranchSwitch> {
    val titles = rows.associate { it.id to it.title }
    val adjacent = mutableMapOf<BranchEndpoint, MutableSet<BranchEndpoint>>()
    for ((id, _, origin) in rows) {
        if (origin == null || origin.parentId !in titles || origin.parentId == id) continue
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
        start.nodeId to BranchSwitch(titles.getValue(current), titles.getValue(next.conversationId), next)
    }
}

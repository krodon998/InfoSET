package me.rerere.rikkahub.data.ai

import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState

/** Frozen rank/selection is not authority to disclose stale text or metadata. */
internal fun unchangedDisclosureRows(
    frozen: List<MemoryAtom>, current: List<MemoryAtom>, library: String, blocked: Set<String>, guard: RecallIntent,
): List<MemoryAtom> {
    val live = current.associateBy { it.id }
    return frozen.filter { row ->
        val now = live[row.id]
        now == row && row.memoryId == library && row.state != MemoryAtomState.TOMBSTONED &&
            row.id !in blocked && !guard.maintenanceRestricted(row)
    }
}

/** Keep native, independent records native. Any row with a CHAT primary or
 * supplementary link must be proved against the current selected visible CHAT
 * originals. Mixed or missing evidence is never an excuse to export a cached quote. */
internal class DriftOriginals {
    private val first = mutableMapOf<String, String>()
    suspend fun filter(rows: List<MemoryAtom>, edges: Map<String, Set<Pair<String, String>>>,
        resolve: suspend (List<MemoryAtom>, Map<String, Set<Pair<String, String>>>) -> Map<String, String>,
    ): List<MemoryAtom> {
        val complete = rows.associate { atom ->
            atom.id to (edges[atom.id].orEmpty() + listOfNotNull(atom.sourceRef?.let { ref ->
                atom.sourceKind?.let { kind -> kind to ref }
            }))
        }
        val chat = rows.filter { atom -> complete.getValue(atom.id).any { it.first == "CHAT" } || atom.sourceKind == "CHAT" }
        val ids = chat.mapTo(hashSetOf()) { it.id }
        val proofs = if (chat.isEmpty()) emptyMap() else resolve(chat, complete)
        return rows.filter { atom ->
            if (atom.id !in ids) atom.id !in first
            else proofs[atom.id]?.let { proof -> (first.putIfAbsent(atom.id, proof) ?: proof) == proof } == true
        }
    }
}

// Only local Room-backed placement/reaffirmation receipts, or an explicit
// final leave-drifting decision, count. A blank/no-tool reply isn't N reviews.
internal fun driftDispositions(ids: Set<String>, assigned: Set<String>, finalText: String): Set<String> {
    val received = assigned.intersect(ids)
    val kept = runCatching {
        val raw = finalText.trim().removePrefix("```json").removeSuffix("```").trim()
        val obj = kotlinx.serialization.json.Json.parseToJsonElement(raw) as? kotlinx.serialization.json.JsonObject
        (obj?.get("kept") as? kotlinx.serialization.json.JsonArray)?.mapNotNull { value ->
            val row = value as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
            val reason = (row["reason"] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content
            val id = (row["id"] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content
            id?.takeIf { it in ids && it !in received && reason in setOf("no_match", "insufficient_evidence", "manual_choice") }
        }.orEmpty()
    }.getOrDefault(emptyList())
    return received + kept
}

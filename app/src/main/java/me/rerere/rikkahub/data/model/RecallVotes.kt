package me.rerere.rikkahub.data.model

import kotlinx.serialization.json.*

/** A trace can contain an old whole-round vote or a per-item map, never the underlying text. */
internal fun String?.recallVotes(ids: List<String>): Map<String, String> {
    if (this == "HELPFUL" || this == "NOT_HELPFUL") return ids.associateWith { this }
    if (this == null || !startsWith("{")) return emptyMap()
    val saved = runCatching { Json.parseToJsonElement(this).jsonObject }.getOrNull() ?: return emptyMap()
    return ids.mapNotNull { id -> (saved[id] as? JsonPrimitive)?.contentOrNull?.let { id to it } }.toMap()
}

internal fun Map<String, String>.encodeVotes() = buildJsonObject {
    for ((id, vote) in this@encodeVotes) put(id, vote)
}.toString()

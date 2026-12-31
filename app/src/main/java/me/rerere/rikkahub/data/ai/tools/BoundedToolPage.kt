package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.*

/** Explicit continuation for model-facing directory/metadata lists. No silent hidden tail. */
internal fun boundedToolPage(
    key: String, rows: List<JsonObject>, offset: Int?, limit: Int?,
    metadata: JsonObjectBuilder.() -> Unit = {},
): JsonObject {
    val start = offset ?: 0
    require(start >= 0) { "offset must be non-negative" }
    val count = (limit ?: 12).coerceIn(1, 20)
    val page = rows.drop(start).take(count)
    val next = start.toLong() + page.size
    return buildJsonObject {
        metadata()
        put(key, JsonArray(page))
        put("total", rows.size); put("count", page.size)
        put("has_more", next < rows.size)
        if (next < rows.size) put("next_offset", next.toInt())
    }
}

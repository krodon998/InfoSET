package me.rerere.rikkahub.data.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.tools.MemoryToolNames
import me.rerere.rikkahub.data.ai.tools.memoryWritePath
import me.rerere.rikkahub.data.model.MemoryFile

/** Only review writes can explicitly finish a batch. The underlying guarded tools are unchanged. */
internal fun Tool.forReviewLedger(): Tool {
    if (name !in MemoryToolNames.WRITES || name == MemoryToolNames.DELETE) return this
    val schema = parameters() as? InputSchema.Obj ?: return this
    val properties = JsonObject(schema.properties + ("finish_batch" to buildJsonObject {
        put("type", "boolean")
        put("description", "本批全部事实已处理时，仅在最后一次写入设为 true。")
    }))
    return copy(parameters = { schema.copy(properties = properties) })
}

/** Mixed reads, failed writes and version conflicts all require another model turn. */
internal fun List<UIMessagePart.Tool>.reviewWritesComplete(): Boolean {
    val last = lastOrNull() ?: return false
    val input = runCatching { Json.parseToJsonElement(last.input) as? JsonObject }.getOrNull()
    if (input?.get("finish_batch") != JsonPrimitive(true)) return false
    return all { it.toolName != MemoryToolNames.DELETE && it.memoryWritePath() != null }
}

/** Files are already filtered by library, scope and privacy. Never give a version for a partial body. */
internal fun reviewFileContext(files: List<MemoryFile>, topics: List<String>, budget: Int = 8000): String {
    val terms = topics.filter { it.length in 2..64 }.distinct().take(64)
    val ranked = files.filterNot { isMemoryProjection(it.path) }.map { file ->
        val index = file.path + " " + file.description
        val score = terms.count { index.contains(it, ignoreCase = true) } +
            if (file.path == MemoryFile.PROFILE_PATH || file.path == MemoryFile.PREFERENCES_PATH) 1 else 0
        file to score
    }.sortedByDescending { it.second }
    return buildString {
        for ((file, score) in ranked) {
            if (score == 0 || file.content.length > budget - length) continue
            val row = buildJsonObject {
                put("path", file.path)
                put("version", file.version)
                put("content", file.content)
            }.toString()
            if (row.length + 1 <= budget - length) appendLine(row)
        }
    }
}

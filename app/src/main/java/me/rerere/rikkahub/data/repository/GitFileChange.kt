package me.rerere.rikkahub.data.repository

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable
internal data class GitFileChange(val action: String, val path: String, val destination: String? = null, val text: String? = null)

internal fun planGitFileChanges(entries: List<JsonObject>, changes: List<GitFileChange>, prefix: String): JsonArray {
    require(changes.isNotEmpty())
    val tree = entries.associateBy { it.getValue("path").jsonPrimitive.content }
    val edited = mutableSetOf<String>()
    return buildJsonArray {
        fun row(path: String, mode: String, key: String, value: JsonElement) {
            require(path.isNotBlank() && path.split('/').all { it.isNotBlank() && it !in setOf(".", "..", ".git") })
            require(edited.add(path)) { "同一路径有多个变更" }
            val file = tree[path]
            require(file == null || file.getValue("mode").jsonPrimitive.content in setOf("100644", "100755")) { "目标不是普通文件" }
            var parent = path.substringBeforeLast('/', "")
            while (parent.isNotEmpty()) {
                val existing = tree[parent]
                require(existing == null || existing.getValue("type").jsonPrimitive.content == "tree")
                parent = parent.substringBeforeLast('/', "")
            }
            add(buildJsonObject {
                put("path", listOf(prefix.trim('/'), path).filter(String::isNotEmpty).joinToString("/"))
                put("mode", mode); put("type", "blob"); put(key, value)
            })
        }
        for (change in changes) {
            val old = tree[change.path]
            val mode = old?.getValue("mode")?.jsonPrimitive?.content ?: "100644"
            when (change.action) {
                "put" -> row(change.path, mode, "content", JsonPrimitive(requireNotNull(change.text)))
                "delete" -> {
                    requireNotNull(old)
                    row(change.path, mode, "sha", JsonNull)
                }
                "move" -> {
                    val destination = requireNotNull(change.destination)
                    require(destination !in tree) { "目标文件已存在" }
                    val sha = requireNotNull(old).getValue("sha")
                    row(change.path, mode, "sha", JsonNull)
                    row(destination, mode, "sha", sha)
                }
                else -> error("Unknown Git file action")
            }
        }
        require(edited.none { path ->
            var parent = path.substringBeforeLast('/', "")
            while (parent.isNotEmpty()) {
                if (parent in edited) return@none true
                parent = parent.substringBeforeLast('/', "")
            }
            false
        }) { "文件路径与目录路径冲突" }
    }
}

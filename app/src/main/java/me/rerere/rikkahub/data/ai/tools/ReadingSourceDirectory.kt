package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.*
import me.rerere.rikkahub.data.repository.*

internal fun ReadingSourceFolder.json(count: Int) = buildJsonObject {
    put("kind", "source_folder")
    put("source_folder_id", id)
    put("source_binding_id", bindingId)
    put("source_repository", repository)
    put("source_path", path)
    put("name", name.nowPreview(120))
    put("count", count)
    put("read_only", true)
}

internal fun JsonObjectBuilder.readingOrigin(location: ReadingSourceLocation?) {
    location ?: return
    put("source_folder_id", location.parentFolder().id)
    put("source_binding_id", location.bindingId)
    put("source_repository", location.repository)
    put("source_path", location.path)
    put("source_parent_path", location.parentFolder().path)
}

internal fun readingSourcePage(
    locations: Map<String, ReadingSourceLocation>,
    folderId: String?,
    query: String?,
    itemRows: Map<String, JsonObject>,
    offset: Int?,
    limit: Int?,
): JsonObject {
    val folders = readingSourceFolders(locations.values)
    val parent = folderId?.let { id -> requireNotNull(folders.keys.firstOrNull { it.id == id }) {
        "此来源目录不存在或不在当前可见书架内"
    } }
    require(query.isNullOrBlank() || parent == null) { "来源路径搜索与展开目录请分别执行" }
    val matching = folders.entries.filter { (folder, _) ->
        if (!query.isNullOrBlank()) folder.name.contains(query, true) || folder.path.equals(query.trim('/'), true)
        else folder.parent() == parent
    }.sortedWith(compareBy({ it.key.repository }, { it.key.path }, { it.key.bindingId }))
    val entries = buildList {
        matching.forEach { (folder, count) -> add(folder.json(count)) }
        if (parent != null) locations.entries.filter { it.value.parentFolder() == parent }
            .sortedBy { it.value.path }.forEach { (id, _) -> itemRows[id]?.let { add(JsonObject(it + ("kind" to JsonPrimitive("item")))) } }
    }
    return boundedToolPage("entries", entries, offset, limit) {
        put("scope", "source")
        put("hint", "这是已迁入可见书籍的只读来源路径，不是个人分组。用 source_folder_id 展开，item_id 读原文。不要为原有来源目录调用 create_group；修改个人分组才用 group_id。")
        parent?.let { put("folder", it.json(folders.getValue(it))); it.parent()?.let { previous -> put("parent_source_folder_id", previous.id) } }
    }
}

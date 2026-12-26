package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.*
import me.rerere.rikkahub.data.repository.ReadingOriginalPage
import me.rerere.rikkahub.data.repository.SharedRemovedPage

internal val readingActions = listOf(
    "new_book", "write_chapter", "edit_chapter", "reorder_chapters",
    "remove_chapter", "remove_book", "restore_chapter", "restore_book",
    "list_items", "list_removed", "list_shared_removed", "list_groups", "sync_imported_sources",
    "import_known_aire_memory", "list_sections", "read_section", "read_original", "search", "shared_progress", "shared_annotations", "set_favorite",
    "create_group", "rename_group", "delete_group", "add_to_group", "remove_from_group", "remove_from_shelf", "restore_to_shelf",
    "set_progress", "delete_annotation", "add_annotation", "reply", "create_series", "add_to_series",
)

/** Never interpret an empty selection as "all". Only the tool binding supplies the acting identity. */
internal fun JsonObject.readingSelection(): List<String> {
    require(!containsKey("actor_id") && !containsKey("owner_actor_id"))
    require(containsKey("item_id") xor containsKey("item_ids")) { "Use either item_id or item_ids" }
    val raw = if (containsKey("item_id")) listOf(getValue("item_id"))
    else requireNotNull(get("item_ids") as? JsonArray) { "item_ids must be an array" }
    require(raw.isNotEmpty()) { "Select at least one reading item" }
    return raw.map {
        require(it is JsonPrimitive && it.isString && it.content.isNotBlank()) { "Invalid reading item id" }
        it.content
    }.distinct()
}

internal fun SharedRemovedPage.toReadingReceipt(): JsonObject = buildJsonObject {
    put("scope", "shared")
    put("items", buildJsonArray {
        for (row in items) add(buildJsonObject {
            put("item_id", row.itemId)
            put("title", row.title)
            row.author?.let { put("author", it) }
            row.seriesId?.takeIf { it.isNotBlank() }?.let {
                put("series_id", it)
                put("series_title", row.seriesTitle)
                put("order_index", row.orderIndex)
            }
            put("document_version", row.documentVersion)
            put("favorite", row.favorite)
            put("shared_trash", true)
            put("authored_by_me", row.authoredByMe)
        })
    })
    put("has_more", nextOffset != null)
    nextOffset?.let { put("next_offset", it) }
}

/** A JSON null/number is never a replacement manuscript. An omitted body allows title-only edits. */
internal fun JsonObject.chapterBody(): String? {
    val value = this["body"] ?: return null
    require(value is JsonPrimitive && value.isString) { "body 必须是完整的正文字符串" }
    return value.content
}

internal fun ReadingOriginalPage.toReadingReceipt(): JsonObject = buildJsonObject {
    put("item_id", itemId)
    put("document_version", version)
    put("offset", offset)
    put("text", text)
    put("total_utf16_length", totalLength)
    put("byte_count", byteCount)
    put("content_sha256", contentSha256)
    put("has_more", nextOffset != null)
    nextOffset?.let { put("next_offset", it) }
}

internal fun readingFailure(error: Exception): JsonObject = buildJsonObject {
    val invalid = error is IllegalArgumentException
    val conflict = error is IllegalStateException
    val reason = error.message?.takeIf { invalid || conflict }
    put("ok", false)
    put("error_code", when {
        reason?.startsWith("Daddy capability") == true -> "CAPABILITY_REQUIRED"
        reason?.contains("request_id 已被使用") == true -> "REQUEST_ID_CONFLICT"
        reason?.contains("只能") == true || reason?.contains("其他作者") == true -> "NOT_AUTHOR"
        reason?.startsWith("找不到") == true -> "NOT_FOUND"
        invalid -> "INVALID_ARGUMENT"
        conflict -> "READING_CONFLICT"
        else -> "READING_FAILED"
    })
    put("reason", if (reason?.startsWith("Daddy capability") == true) "当前没有共读工具执行权限" else reason?.takeUnless { it == "Failed requirement." || it == "Check failed." }
        ?: if (invalid) "参数无效，请核对动作和章节标识" else "共读操作未能确认，请读回书架后重试")
}

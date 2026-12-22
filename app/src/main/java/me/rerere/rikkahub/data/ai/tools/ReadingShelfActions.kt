package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.*
import me.rerere.rikkahub.data.repository.SharedRemovedPage

internal val readingActions = listOf(
    "new_book", "write_chapter", "edit_chapter", "reorder_chapters",
    "remove_chapter", "remove_book", "restore_chapter", "restore_book",
    "list_items", "list_removed", "list_shared_removed", "list_groups", "sync_imported_sources",
    "import_known_aire_memory", "list_sections", "read_section", "search", "set_favorite",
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

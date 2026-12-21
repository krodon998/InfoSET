package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal val readingActions = listOf(
    "new_book", "write_chapter", "edit_chapter", "reorder_chapters",
    "remove_chapter", "remove_book", "restore_chapter", "restore_book",
    "list_items", "list_removed", "list_groups", "sync_imported_sources",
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

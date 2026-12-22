package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import me.rerere.ai.core.InputSchema

internal const val WAKE_ACTION = "AIRE_WAKE_ACTION"
internal const val WAKE_ID = "infoset_wake_id"
internal const val WAKE_ALLOWED = "infoset_wake_kinds"
internal const val WAKE_TARGET = "infoset_wake_target"
internal const val WAKE_ACTOR = "infoset_wake_actor"
internal const val WAKE_STEP_LIMIT = 12
internal const val WAKE_TOOL_LIMIT = 10

private val readBook = setOf(
    "list_items", "list_groups", "list_sections", "read_section", "read_original", "search",
    "set_progress", "set_favorite", "add_annotation", "reply", "delete_annotation",
)
private val createBook = setOf(
    "new_book", "write_chapter", "edit_chapter", "create_series", "reorder_chapters", "add_to_series",
    "remove_book", "remove_chapter", "restore_book", "restore_chapter",
)
private val arrangeShelf = setOf(
    "list_items", "list_groups", "list_removed", "list_shared_removed", "set_favorite",
    "create_group", "rename_group", "delete_group", "add_to_group", "remove_from_group",
    "remove_from_shelf", "restore_to_shelf",
)
private val organize = setOf(
    "memory_dream_sweep", "memory_atom_read", "memory_atom_find", "memory_atom_receipt", "memory_atom_merge",
    "memory_galaxy_assign", "memory_vector_recall", "memory_read", "memory_list", "memory_ledger",
    "memory_atom_revision", "memory_atom_split", "memory_str_replace", "memory_append", "memory_write",
    "memory_dream_tidy", "memory_atom_batch", "memory_atom_provenance", "memory_atom_consolidate",
    "memory_graph_edge", "memory_graph_projection", "memory_universe_history", "memory_universe_proposals",
    "infoset_favorites", "infoset_habitat_room", "infoset_habitat_maintenance",
    "conversation_search", "conversation_read", "recent_chats",
)
private val playService = Regex("game|garden|island|leto|play|toy|chess|sudoku|puzzle|arcade|2048|游戏|花园|潮汐岛", RegexOption.IGNORE_CASE)
internal fun isWakeGame(service: String) = playService.containsMatchIn(service)

/** This is an intersection with the live tool registry. Directory lookup grants no capabilities. */
internal fun wakeAllows(kinds: Set<String>, name: String, action: String? = null, discovery: Boolean = false): Boolean {
    fun permits(kind: String) = kind in kinds
    return when {
        name == "infoset_event_inbox" -> kinds.any { it in setOf("CREATE", "PLAY", "ORGANIZE", "MAINTAIN") } &&
            (discovery || action in setOf("list", "read", "ack", "acted"))
        name == "infoset_reading" ->
            (permits("CREATE") && (discovery || action in createBook || action in readBook ||
                action in setOf("list_removed", "list_shared_removed"))) ||
            (permits("PLAY") && (discovery || action in readBook)) ||
            (permits("ORGANIZE") && (discovery || action in arrangeShelf))
        name == "activity_journal" -> kinds.isNotEmpty() && (discovery || action in setOf("list", "policy"))
        name == "infoset_operation_audit" -> permits("ORGANIZE") || permits("MAINTAIN")
        name in setOf("mailbox_query", "mailbox_open_letter") -> permits("CREATE") || permits("ORGANIZE")
        name == "memory_galaxy_transfer" -> permits("ORGANIZE") &&
            (discovery || action in setOf("merge", "split", "rollback"))
        name == "memory_galaxy_manage" -> permits("ORGANIZE") &&
            (discovery || action in setOf("list", "resolve", "create", "update", "delete", "restore"))
        name == "memory_atom_write" -> permits("ORGANIZE") &&
            (discovery || action in setOf("create", "update", "delete"))
        name in organize -> permits("ORGANIZE")
        name in setOf("infoset_diary", "infoset_vault_append", "infoset_shared_state", "mailbox_write_letter",
            "mailbox_draft", "infoset_now_manage", "infoset_now_post", "infoset_now_interact") -> permits("CREATE")
        name == "infoset_add_prize" -> permits("PLAY")
        name == "github_repository_bindings" -> permits("MAINTAIN") && (discovery || action in setOf("list", "inspect"))
        name in setOf("infoset_tasks", "infoset_vault_intent", "infoset_agenda", "github_project_files") ->
            permits("MAINTAIN")
        name.startsWith("mcp__") -> {
            val service = name.removePrefix("mcp__").substringBefore("__")
            service.isNotBlank() && name.removePrefix("mcp__").substringAfter("__", "").isNotBlank() &&
                (if (isWakeGame(service)) permits("PLAY") else permits("MAINTAIN"))
        }
        else -> false
    }
}

/** Do not tell the model to choose actions that this wake would reject. The execution check remains live. */
internal fun wakeSchema(kinds: Set<String>, name: String, schema: InputSchema?): InputSchema? {
    val obj = schema as? InputSchema.Obj ?: return schema
    val action = obj.properties["action"] as? JsonObject ?: return schema
    val choices = action["enum"] as? JsonArray ?: return schema
    val allowed = choices.filter { wakeAllows(kinds, name, (it as? JsonPrimitive)?.contentOrNull) }
    if (allowed.size == choices.size) return schema
    return obj.copy(properties = JsonObject(obj.properties + ("action" to
        JsonObject(action + ("enum" to JsonArray(allowed))))))
}

internal fun wakeTarget(agenda: String): String = when {
    agenda.startsWith("用 infoset_event_inbox") -> "infoset_event_inbox"
    agenda.startsWith("用 infoset_diary") -> "infoset_diary"
    agenda.startsWith("看信箱") -> "mailbox_query"
    agenda.startsWith("写一封信") -> "mailbox_write_letter"
    agenda.startsWith("查看伴侣") -> "infoset_shared_state"
    agenda.startsWith("打开此刻") -> "infoset_now_manage"
    agenda.startsWith("用 infoset_tasks") -> "infoset_tasks"
    agenda.startsWith("用 infoset_habitat") -> "infoset_habitat_room"
    agenda.startsWith("用 memory_atom_find") -> "memory_atom_find"
    agenda.startsWith("用 memory_ledger") -> "memory_ledger"
    agenda.startsWith("查看私密待办") -> "infoset_vault_intent"
    agenda.startsWith("用 memory_galaxy_transfer") -> "memory_galaxy_transfer"
    agenda.startsWith("用 memory_atom_write") -> "memory_atom_write"
    agenda.startsWith("核对星系") -> "memory_galaxy_manage"
    agenda.startsWith("整理栖所") -> "infoset_favorites"
    agenda.startsWith("查 memory") -> "memory_dream_sweep"
    agenda.startsWith("用 infoset_reading") -> "infoset_reading"
    agenda.startsWith("用 infoset_add_prize") -> "infoset_add_prize"
    agenda.startsWith("用 infoset_agenda") -> "infoset_agenda"
    agenda.startsWith("查看 GitHub") -> "github_project_files"
    else -> ""
}

/** Activity history only receives these labels, never a private receipt or diary text. */
internal data class WakeOutcome(val summary: String, val failed: Boolean = false)

internal fun wakeOutcome(tool: String, action: String?, text: String): WakeOutcome {
    val body = text.trim()
    val failed = WakeOutcome("返回失败", failed = true)
    val received = WakeOutcome("收到工具返回")
    if (body.isEmpty() || body == "私密操作暂不可用" || body.startsWith("日记操作未完成，请检查")) return failed
    // Shared diary reads return arbitrary user text, including JSON examples.
    if (tool == "infoset_diary" && action == "read") return received
    val receipt = body.takeIf { it.length <= 32768 && it.startsWith("{") }
        ?.let { runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
        ?: return if (tool == "memory_galaxy_transfer" || tool == "infoset_vault_intent" || tool == "infoset_vault_append" ||
            tool == "infoset_event_inbox" && action in setOf("ack", "acted")) failed else received
    fun JsonObject.field(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull
    if (receipt.field("success") == "false" || receipt.field("ok") == "false" || receipt.field("isError") == "true" ||
        receipt.field("status")?.lowercase() in setOf("failed", "error", "denied", "rejected", "cancel_requested",
            "cancelled", "canceled", "partial", "conflict", "unavailable", "stale", "not_found", "permission_required") ||
        receipt["error"]?.let { it !is JsonNull && it != JsonPrimitive(false) } == true) return failed
    if (tool == "infoset_event_inbox") {
        if (receipt.field("unavailable_reason") != null) return failed
        when (action) {
            "acted" -> return if (receipt.field("status") == "ACTED") WakeOutcome("事件已处理") else failed
            "ack" -> return if (receipt.field("status") in setOf("ACKNOWLEDGED", "ACTED")) WakeOutcome("事件已确认") else failed
            "list" -> return if (receipt["items"] is JsonArray) WakeOutcome("已查收件箱") else failed
        }
    }
    if (tool.startsWith("memory_") && receipt.field("status") in setOf(
            "stale", "needs_user", "review_requires_user", "locked_by_user", "actor_not_allowed", "not_found",
        )) return failed
    if (tool == "memory_galaxy_transfer") {
        val expected = when (action) {
            "merge" -> "merged"
            "split" -> "split"
            "rollback" -> "rolled_back"
            else -> return failed
        }
        if (receipt.field("status") != expected || receipt.field("receipt").isNullOrBlank()) return failed
        return WakeOutcome("已核对星系变更回执")
    }
    if (tool == "mailbox_open_letter" && receipt.field("status") in setOf("sealed", "unavailable")) return failed
    if (tool == "infoset_vault_intent") {
        if ("code" in receipt) return failed
        if (action == "batch") {
            val items = receipt["items"] as? JsonArray ?: return failed
            val errors = items.count { it !is JsonObject || "code" in it }
            if (errors == items.size) return failed
            if (errors > 0) return WakeOutcome("部分未完成", failed = true)
        }
    }
    if (tool == "memory_dream_sweep") {
        val affected = receipt.field("affected")?.toIntOrNull() ?: return failed
        return WakeOutcome("涉及 $affected 条记忆")
    }
    if (tool.startsWith("infoset_now_")) {
        if (receipt.field("status") == "changed") return WakeOutcome("回执对应内容已变更", failed = true)
        if (receipt.field("rollback_matches") == "false") return failed
        if (receipt.field("replayed") == "true") return WakeOutcome("已核对原回执")
        if (receipt.field("receipt") != null) return WakeOutcome("已收到此刻操作回执")
    }
    return received
}

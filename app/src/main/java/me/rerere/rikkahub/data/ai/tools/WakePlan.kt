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
internal const val WAKE_WINDOW = "infoset_wake_window"
internal const val WAKE_ROTATION = "infoset_wake_rotation"
internal const val WAKE_INBOX = "infoset_wake_inbox"
internal const val WAKE_DIARY = "infoset_wake_diary"
internal const val WAKE_ROOMS = "infoset_wake_rooms"
internal const val WAKE_TASKS = "infoset_wake_tasks"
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
    "memory_recall", "memory_regenerate_segment",
    "memory_dream_sweep", "memory_atom_read", "memory_atom_find", "memory_atom_receipt", "memory_atom_merge",
    "memory_galaxy_assign", "memory_vector_recall", "memory_read", "memory_list", "memory_ledger",
    "memory_atom_revision", "memory_atom_split", "memory_str_replace", "memory_append", "memory_write",
    "memory_dream_tidy", "memory_atom_batch", "memory_atom_provenance", "memory_atom_consolidate",
    "memory_graph_edge", "memory_graph_projection", "memory_universe_history", "memory_universe_proposals",
    "infoset_favorites", "infoset_habitat_room", "infoset_habitat_maintenance",
    "conversation_search", "conversation_read", "recent_chats",
)
// Do not expose segment visibility, bulk rewrites or import through the source-based repair path.
private val wakeActions = mapOf(
    "memory_review" to setOf("status", "ledger", "decide"),
    "memory_segment" to setOf("search", "read", "receipt", "revision", "undo"),
    "memory_atom_commit" to setOf("commit", "undo"),
    "infoset_agenda" to setOf("list", "create", "edit", "complete", "reopen", "color",
        "set_notice", "clear_notice", "delete"),
)
private val playService = Regex("game|garden|island|leto|(?<!dis)(?<!re)play|toy|chess|sudoku|puzzle|arcade|2048|游戏|花园|潮汐岛", RegexOption.IGNORE_CASE)
// Configured names are alphanumeric (MCP registry validates names), so names such as
// Galatea and Cedar do not necessarily carry a generic game word. Match only the known
// game aliases here; external tools still go through the bound server and grant checks.
private val knownGameServices = setOf("galatea", "galateagarden", "cedar", "cedartoy",
    "fogtide", "fogtideisland", "fogtidearchipelago", "tidalisland")
internal fun isWakeGame(service: String) =
    service.lowercase() in knownGameServices || playService.containsMatchIn(service)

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
        name in wakeActions -> permits(if (name == "infoset_agenda") "MAINTAIN" else "ORGANIZE") &&
            (discovery || action in wakeActions.getValue(name))
        name in organize -> permits("ORGANIZE")
        name in setOf("infoset_diary", "infoset_vault_append", "infoset_shared_state", "mailbox_write_letter",
            "mailbox_draft", "infoset_now_manage", "infoset_now_post", "infoset_now_interact") -> permits("CREATE")
        name == "infoset_add_prize" -> permits("PLAY")
        name == "github_repository_bindings" -> permits("MAINTAIN") && (discovery || action in setOf("list", "inspect"))
        name in setOf("infoset_tasks", "infoset_vault_intent", "github_project_files") ->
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
    val choices = action["enum"] as? JsonArray
        ?: wakeActions[name]?.let { JsonArray(it.map(::JsonPrimitive)) }
        ?: return schema
    val allowed = choices.filter { wakeAllows(kinds, name, (it as? JsonPrimitive)?.contentOrNull) }
    if (allowed.size == choices.size && "enum" in action) return schema
    return obj.copy(properties = JsonObject(obj.properties + ("action" to
        JsonObject(action + ("enum" to JsonArray(allowed))))))
}

/** These titles are also the only action hints visible in the next wake's activity_journal list. */
internal fun wakeActionTitle(tool: String, action: String?): String = when (tool) {
    "memory_review" -> when (action) {
        "ledger" -> "更新星系账本"
        "decide" -> "统合记忆决策"
        else -> "查看记忆整理进度"
    }
    "infoset_reading" -> when (action) {
        "read_section", "read_original" -> "阅读章节"
        "new_book", "write_chapter", "edit_chapter" -> "创作章节"
        "add_annotation", "reply" -> "共读批注"
        "set_progress" -> "阅读进度"
        else -> "书架"
    }
    "infoset_shared_state" -> "此刻状态"
    "infoset_now_manage" -> "此刻动态"
    "infoset_now_post" -> "撰写动态"
    "infoset_now_interact" -> "动态互动"
    "infoset_event_inbox" -> "事件收件箱"
    "infoset_diary" -> when (action) {
        "append", "edit" -> "写日记"
        "read", "list" -> "翻阅日记"
        else -> "日记管理"
    }
    "infoset_add_prize" -> "丰富奖池"
    "mailbox_write_letter", "mailbox_draft" -> "写信"
    "mailbox_query", "mailbox_open_letter" -> "收信"
    "infoset_favorites" -> "收藏室"
    "infoset_habitat_maintenance", "infoset_habitat_room" -> "布置栖所"
    "infoset_agenda" -> if (action == "list") "查看日历" else "处理日程"
    "infoset_tasks" -> if (action in setOf("list", "read")) "查看待办" else "处理待办"
    "github_project_files" -> if (action in setOf("apply", "rollback")) "更新 GitHub 文件" else "GitHub 项目"
    "github_repository_bindings" -> "查看项目绑定"
    "memory_regenerate_segment" -> "重写记忆片段"
    "memory_segment" -> "记忆片段"
    "memory_recall", "memory_atom_provenance" -> "回查原话"
    "activity_journal" -> "查看活动记录"
    else -> when {
        tool.startsWith("infoset_vault_") -> "私密操作"
        tool.startsWith("memory_galaxy_") -> "整理星系"
        tool.startsWith("memory_") -> "整理记忆"
        tool.startsWith("mcp__") ->
            if (isWakeGame(tool.removePrefix("mcp__").substringBefore("__"))) "玩游戏" else "外部服务"
        else -> "轻拍行动"
    }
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
    val taskWrite = tool == "infoset_tasks" && action in setOf("create", "edit", "complete", "reopen", "archive", "restore", "delete")
    val projectWrite = tool == "github_project_files" && action in setOf("apply", "rollback")
    val requiresReceipt = taskWrite || projectWrite || tool in setOf("mailbox_write_letter", "mailbox_open_letter", "infoset_add_prize",
        "memory_atom_commit", "memory_regenerate_segment", "memory_dream_sweep", "memory_review") ||
        tool == "infoset_reading" && action in setOf("new_book", "write_chapter", "edit_chapter")
    val receipt = body.takeIf { it.length <= (if (requiresReceipt) 262144 else 32768) && it.startsWith("{") }
        ?.let { runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
        ?: return if (requiresReceipt || tool == "memory_galaxy_transfer" || tool == "infoset_vault_intent" || tool == "infoset_vault_append" ||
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
    fun present(key: String) = !receipt.field(key).isNullOrBlank()
    if (taskWrite) return if (present("taskId") && present("status")) WakeOutcome("已收到待办回执") else failed
    if (projectWrite) {
        if (!present("commit") || receipt.field("commit") != receipt.field("revision")) return failed
        return if (present("receipt")) WakeOutcome("已收到提交回执") else WakeOutcome("文件没有变化")
    }
    if (tool == "mailbox_open_letter") return if (receipt.field("status") == "opened" && present("id"))
        WakeOutcome("已拆信") else failed
    if (tool == "mailbox_write_letter") return if (receipt.field("status") == "scheduled" && present("id"))
        WakeOutcome("已寄信") else failed
    if (tool == "infoset_add_prize") return if (present("source_object_id") &&
        receipt.field("pool") in setOf("lottery", "reward", "note")) WakeOutcome("已加入奖池或纸条") else failed
    if (tool == "infoset_reading" && requiresReceipt) return if (present("item_id") && present("series_id") &&
        receipt.field("document_version")?.toLongOrNull() != null) WakeOutcome("已保存章节") else failed
    if (tool == "memory_atom_commit") return if (present("receipt")) WakeOutcome("已收到批次回执") else failed
    if (tool == "memory_regenerate_segment") return if (present("operationId") && present("version") &&
        receipt.field("hasFile") == "true") WakeOutcome("已重写记忆片段") else failed
    if (tool == "memory_segment" && action == "receipt" && receipt.field("found") != "true") return failed
    if (tool == "infoset_vault_intent") {
        if ("code" in receipt) return failed
        if (action == "batch") {
            val items = receipt["items"] as? JsonArray ?: return failed
            val errors = items.count { it !is JsonObject || "code" in it }
            if (errors == items.size) return failed
            if (errors > 0) return WakeOutcome("部分未完成", failed = true)
        }
    }
    if (tool == "memory_review") {
        if (receipt.field("action") != action) return failed
        val status = receipt.field("status")
        if (action == "status") return when (status) {
            "running" -> WakeOutcome("记忆整理中")
            "idle" -> WakeOutcome("记忆库空闲")
            else -> failed
        }
        if (status != "completed") return failed
        return when (action) {
            "ledger" -> if (receipt.field("ledgers") == "1") WakeOutcome("星系账本已核对") else failed
            "decide" -> receipt.field("selected")?.toIntOrNull()?.takeIf { it >= 0 }
                ?.let { WakeOutcome("常驻记忆选入 $it 条") } ?: failed
            else -> failed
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

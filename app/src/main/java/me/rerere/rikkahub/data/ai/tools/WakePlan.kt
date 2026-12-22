package me.rerere.rikkahub.data.ai.tools

internal const val WAKE_ACTION = "AIRE_WAKE_ACTION"
internal const val WAKE_ID = "infoset_wake_id"
internal const val WAKE_ALLOWED = "infoset_wake_kinds"
internal const val WAKE_TARGET = "infoset_wake_target"
internal const val WAKE_ACTOR = "infoset_wake_actor"

private val readBook = setOf(
    "list_items", "list_groups", "list_sections", "read_section", "read_original", "search",
    "set_progress", "set_favorite", "add_annotation", "reply",
)
private val createBook = setOf(
    "new_book", "write_chapter", "edit_chapter", "create_series", "reorder_chapters", "add_to_series",
)
private val organize = setOf(
    "memory_dream_sweep", "memory_atom_read", "memory_atom_find", "memory_atom_receipt", "memory_atom_merge",
    "memory_galaxy_assign", "memory_vector_recall", "memory_read", "memory_list", "memory_ledger",
    "memory_atom_revision", "memory_atom_split", "memory_str_replace", "memory_append", "memory_write",
    "infoset_favorites",
)
private val playService = Regex("game|garden|island|leto|play|toy|游戏|花园|潮汐岛", RegexOption.IGNORE_CASE)

/** This is an intersection with the live tool registry. Directory lookup grants no capabilities. */
internal fun wakeAllows(kinds: Set<String>, name: String, action: String? = null, discovery: Boolean = false): Boolean {
    fun permits(kind: String) = kind in kinds
    return when {
        name == "infoset_event_inbox" -> kinds.any { it in setOf("CREATE", "PLAY", "ORGANIZE", "MAINTAIN") } &&
            (discovery || action in setOf("list", "read", "ack", "acted"))
        name == "infoset_reading" -> when {
            discovery || action in readBook -> permits("CREATE") || permits("PLAY")
            else -> permits("CREATE") && action in createBook
        }
        name in setOf("mailbox_query", "mailbox_open_letter") -> permits("CREATE") || permits("ORGANIZE")
        name == "memory_galaxy_manage" -> permits("ORGANIZE") &&
            (discovery || action in setOf("list", "resolve", "create", "update", "restore"))
        name == "memory_atom_write" -> permits("ORGANIZE") &&
            (discovery || action in setOf("create", "update", "delete"))
        name in organize || name.startsWith("infoset_habitat_") -> permits("ORGANIZE")
        name in setOf("infoset_diary", "infoset_vault_append", "infoset_shared_state", "mailbox_write_letter",
            "mailbox_draft") || name.startsWith("infoset_now_") -> permits("CREATE")
        name == "infoset_add_prize" -> permits("PLAY")
        name in setOf("infoset_tasks", "infoset_vault_intent", "infoset_agenda", "github_project_files", "github_repository_bindings") ->
            permits("MAINTAIN")
        name.startsWith("mcp__") -> {
            val service = name.removePrefix("mcp__").substringBefore("__")
            if (playService.containsMatchIn(service)) permits("PLAY") else permits("MAINTAIN")
        }
        else -> false
    }
}

internal fun wakeTarget(agenda: String): String = when {
    agenda.startsWith("用 infoset_diary") -> "infoset_diary"
    agenda.startsWith("看信箱") -> "mailbox_query"
    agenda.startsWith("写一封信") -> "mailbox_write_letter"
    agenda.startsWith("查看伴侣") -> "infoset_shared_state"
    agenda.startsWith("打开此刻") -> "infoset_now_post"
    agenda.startsWith("查看私密待办") -> "infoset_vault_intent"
    agenda.startsWith("核对星系") -> "memory_galaxy_manage"
    agenda.startsWith("整理栖所") -> "infoset_favorites"
    agenda.startsWith("查 memory") -> "memory_dream_sweep"
    agenda.startsWith("用 infoset_reading") -> "infoset_reading"
    agenda.startsWith("用 infoset_add_prize") -> "infoset_add_prize"
    agenda.startsWith("用 infoset_agenda") -> "infoset_tasks"
    agenda.startsWith("查看 GitHub") -> "github_project_files"
    else -> ""
}

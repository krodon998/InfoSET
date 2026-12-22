package me.rerere.rikkahub.data.ai.tools

internal const val WAKE_ACTION = "AIRE_WAKE_ACTION"
internal const val WAKE_ID = "infoset_wake_id"
internal const val WAKE_ALLOWED = "infoset_wake_kinds"
internal const val WAKE_TARGET = "infoset_wake_target"
internal const val WAKE_ACTOR = "infoset_wake_actor"

private val readBook = setOf("list_items", "list_groups", "list_sections", "read_section", "search")
private val createBook = setOf("new_book", "write_chapter", "edit_chapter", "create_series")
private val organize = setOf(
    "memory_dream_sweep", "memory_atom_read", "memory_atom_find", "memory_atom_receipt", "memory_atom_merge",
    "memory_galaxy_assign", "memory_vector_recall", "memory_read", "infoset_favorites", "mailbox_query",
)
private val playService = Regex("game|garden|island|leto|play|toy|游戏|花园|潮汐岛", RegexOption.IGNORE_CASE)

/** This is an intersection with the live tool registry. Directory lookup grants no capabilities. */
internal fun wakeAllows(kinds: Set<String>, name: String, action: String? = null, discovery: Boolean = false): Boolean {
    fun permits(kind: String) = kind in kinds
    return when {
        name == "infoset_reading" -> when {
            discovery || action in readBook -> permits("CREATE") || permits("PLAY")
            else -> permits("CREATE") && action in createBook
        }
        name in organize || name.startsWith("infoset_habitat_") -> permits("ORGANIZE")
        name in setOf("infoset_diary", "infoset_vault_append", "infoset_shared_state", "mailbox_write_letter",
            "mailbox_draft") || name.startsWith("infoset_now_") -> permits("CREATE")
        name == "infoset_add_prize" -> permits("PLAY")
        name in setOf("infoset_tasks", "infoset_agenda", "github_project_files", "github_repository_bindings") ->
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
    agenda.startsWith("整理栖所") -> "infoset_favorites"
    agenda.startsWith("查 memory") -> "memory_dream_sweep"
    agenda.startsWith("用 infoset_reading") -> "infoset_reading"
    agenda.startsWith("用 infoset_add_prize") -> "infoset_add_prize"
    agenda.startsWith("用 infoset_agenda") -> "infoset_tasks"
    agenda.startsWith("查看 GitHub") -> "github_project_files"
    else -> ""
}

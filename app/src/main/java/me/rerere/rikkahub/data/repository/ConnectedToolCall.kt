package me.rerere.rikkahub.data.repository

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Only a running call made by the paired assistant. No persisted global grants or inherited UI privileges. */
internal class ConnectedToolCall(
    private val name: String,
    private val handoffWork: Boolean = false,
    private val active: () -> Boolean,
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<ConnectedToolCall>

    private val privateReader get() = name in setOf("infoset_diary", "infoset_vault_read",
        "infoset_vault_intent", "infoset_vault_search", "infoset_vault_recall",
        "infoset_vault_sources", "infoset_vault_organize", "infoset_vault_append")

    fun includes(capability: String, repository: String?): Boolean {
        if (!active()) return false
        return when (capability) {
            "TOOL_EXECUTE", "ACTIVITY_JOURNAL_WRITE" -> true
            "GITHUB_REPOSITORY_READ" -> !repository.isNullOrBlank() &&
                name in setOf("github_project_files", "memory_ledger", "infoset_life_import", "historical_import_github")
            "GITHUB_REPOSITORY_WRITE" -> !repository.isNullOrBlank() &&
                name in setOf("github_project_files", "memory_ledger")
            "PRIVATE_VAULT_READ" -> privateReader
            "PRIVATE_VAULT_APPEND" -> name == "infoset_vault_append" ||
                (name == "infoset_vault_intent" && handoffWork)
            "PRIVATE_VAULT_ORGANIZE" -> name in setOf("infoset_vault_organize", "infoset_vault_intent", "infoset_vault_sources")
            "TASK_USER_MANAGE" -> name in setOf("infoset_tasks", "infoset_agenda", "infoset_event_inbox")
            "FAVORITES_WRITE" -> name == "infoset_favorites"
            "MEMORY_READ", "MEMORY_PROPOSE", "MEMORY_WRITE" -> name.startsWith("memory_")
            "ARCHIVE_READ" -> name.startsWith("conversation_") || name.startsWith("infoset_archive") ||
                name.startsWith("archive_") || name.startsWith("memory_")
            else -> false
        }
    }
}

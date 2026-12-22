package me.rerere.rikkahub.data.repository

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Only a running call made by the paired assistant. No persisted global grants or inherited UI privileges. */
internal class ConnectedToolCall(
    private val name: String,
    private val active: () -> Boolean,
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<ConnectedToolCall>

    fun includes(capability: String, repository: String?): Boolean {
        if (!active()) return false
        return when (capability) {
            "TOOL_EXECUTE", "ACTIVITY_JOURNAL_WRITE" -> true
            "GITHUB_REPOSITORY_READ" -> !repository.isNullOrBlank() && name == "github_project_files"
            "TASK_USER_MANAGE" -> name in setOf("infoset_tasks", "infoset_agenda", "infoset_event_inbox")
            "FAVORITES_WRITE" -> name == "infoset_favorites"
            "MEMORY_READ", "MEMORY_PROPOSE", "MEMORY_WRITE" -> name.startsWith("memory_")
            "ARCHIVE_READ" -> name.startsWith("conversation_") || name.startsWith("infoset_archive") ||
                name.startsWith("archive_") || name.startsWith("memory_")
            else -> false
        }
    }
}

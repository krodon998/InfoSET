package me.rerere.rikkahub.data.repository

import kotlinx.serialization.Serializable

@Serializable
internal data class MigrationChoice(val path: String, val blob: String, val target: String?)

@Serializable
internal data class SelectedMigration(
    val operationId: String,
    val bindingId: String,
    val repository: String,
    val prefix: String?,
    val revision: String,
    val items: List<MigrationChoice>,
) {
    init {
        require(items.isNotEmpty() && items.distinctBy { it.path }.size == items.size)
    }

    fun validate(binding: SourceBinding, entries: List<SourceTreeEntry>) {
        require(binding.id == bindingId && binding.label == repository && binding.pathPrefix == prefix)
        val current = entries.associateBy { it.path }
        check(items.all { current[it.path]?.blobSha == it.blob }) { "来源文件已变化，取消剩余任务后重新勾选" }
    }
}

@Serializable
internal data class MigrationCursor(val operationId: String, val completed: Int = 0) {
    fun advance(plan: SelectedMigration, index: Int): MigrationCursor {
        require(plan.operationId == operationId && index == completed && index in plan.items.indices)
        return copy(completed = completed + 1)
    }
}

internal data class SourceFolder(
    val folders: List<String>,
    val files: List<SourceTreeEntry>,
    val descendants: Map<String, List<SourceTreeEntry>>,
)

internal fun sourceFolder(entries: List<SourceTreeEntry>, directory: String): SourceFolder {
    val prefix = if (directory.isEmpty()) "" else "$directory/"
    val folders = sortedMapOf<String, MutableList<SourceTreeEntry>>()
    val files = mutableListOf<SourceTreeEntry>()
    for (entry in entries) {
        if (!entry.path.startsWith(prefix)) continue
        val relative = entry.path.removePrefix(prefix)
        if ('/' in relative) {
            folders.getOrPut(prefix + relative.substringBefore('/')) { mutableListOf() }.add(entry)
        } else files += entry
    }
    return SourceFolder(folders.keys.toList(), files.sortedBy { it.path }, folders)
}

internal fun selectPaths(current: Set<String>, paths: Collection<String>): Set<String> {
    val keys = paths.toSet()
    return if (current.containsAll(keys)) current - keys else current + keys
}

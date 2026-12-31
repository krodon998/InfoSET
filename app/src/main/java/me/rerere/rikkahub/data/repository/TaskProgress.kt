package me.rerere.rikkahub.data.repository

import java.util.ArrayDeque
import me.rerere.rikkahub.data.db.entity.TaskEntity

internal enum class TaskExecutionState { PENDING, IN_PROGRESS, DONE }

internal data class TaskProgress(
    val state: TaskExecutionState,
    val done: Int,
    val total: Int,
    val hasChildren: Boolean,
)

/** Count each active leaf once, before applying the current tab, search or page filter.
 * The task itself owns its completion flag, even if it was manually reopened. */
internal fun taskProgressById(rows: List<TaskEntity>): Map<String, TaskProgress> {
    val active = rows.filter { it.archivedAt == null && it.deletedAt == null }.associateBy { it.id }
    val remaining = mutableMapOf<String, Int>()
    val totals = mutableMapOf<String, Int>()
    val checked = mutableMapOf<String, Int>()
    val ready = ArrayDeque<TaskEntity>()
    fun parent(row: TaskEntity) = row.parentTaskId?.let { active[it] }?.takeIf { it.ownerId == row.ownerId }

    for (row in active.values) {
        val parentId = parent(row)?.id ?: continue
        remaining[parentId] = remaining.getOrDefault(parentId, 0) + 1
    }
    for (row in active.values) if (row.id !in remaining) ready.addLast(row)

    val result = mutableMapOf<String, TaskProgress>()
    while (ready.isNotEmpty()) {
        val row = ready.removeFirst()
        val total = totals[row.id] ?: 1
        val done = checked[row.id] ?: if (row.completedAt == null) 0 else 1
        val state = when {
            row.completedAt != null -> TaskExecutionState.DONE
            done > 0 -> TaskExecutionState.IN_PROGRESS
            else -> TaskExecutionState.PENDING
        }
        result[row.id] = TaskProgress(state, done, total, row.id in totals)
        val group = parent(row) ?: continue
        totals[group.id] = totals.getOrDefault(group.id, 0) + total
        checked[group.id] = checked.getOrDefault(group.id, 0) + done
        val count = remaining.getValue(group.id) - 1
        remaining[group.id] = count
        if (count == 0) ready.addLast(group)
    }
    // Cyclic legacy rows have no reliable child count. Do not infer completion for them.
    return result
}

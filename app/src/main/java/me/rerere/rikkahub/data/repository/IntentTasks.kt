package me.rerere.rikkahub.data.repository

import java.util.UUID
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import me.rerere.ai.core.validIntentArguments
import me.rerere.rikkahub.data.db.entity.TaskEntity
import me.rerere.rikkahub.data.vault.IntentTaskTarget
import me.rerere.rikkahub.data.vault.LocalJournal

/** The INT owns the association. The public task remains the only execution state.
 * No private identity, source, title, body or marker is ever written into Room. */
internal class IntentTasks(
    private val actor: String,
    private val journal: LocalJournal,
    private val tasks: TaskRepository,
) {
    private companion object { val lock = Mutex() }

    private fun TaskEntity.target() = IntentTaskTarget(id, createdAt, dueAt.takeIf { (repeatDays ?: 0) > 0 })

    suspend fun execute(args: JsonObject, allowed: suspend () -> Boolean): JsonObject = lock.withLock {
        require(validIntentArguments(args))
        val ref = UUID.fromString(args.getValue("ref").jsonPrimitive.content)
        val action = args.getValue("action").jsonPrimitive.content
        suspend fun verify() {
            currentCoroutineContext().ensureActive()
            check(allowed())
        }
        verify()
        val before = journal.intentTask(actor, ref)
        if (action != "status") check(args.getValue("version").jsonPrimitive.long == before.version)

        val record = when (action) {
            "link" -> {
                val id = args.getValue("taskId").jsonPrimitive.content
                val task = checkNotNull(tasks.readOwned(actor, id))
                check(task.archivedAt == null && task.deletedAt == null)
                verify()
                journal.changeIntentTask(actor, ref, before, task.target())
            }
            "unlink" -> {
                verify()
                journal.changeIntentTask(actor, ref, before, null)
            }
            "complete", "reopen" -> {
                val target = checkNotNull(before.target)
                val task = checkNotNull(tasks.readOwned(actor, target.id))
                check(task.target() == target && task.deletedAt == null && task.archivedAt == null)
                verify()
                check(journal.intentTask(actor, ref) == before)
                tasks.setCompletedIfUnchanged(task, action == "complete")
                before
            }
            else -> before
        }

        val target = record.target
        val rows = if (target == null) emptyList() else tasks.snapshotAll(actor)
        val task = rows.firstOrNull { it.id == target?.id }
        val progress = task?.let { taskProgressById(rows)[it.id] }
        val state = when {
            target == null -> "UNLINKED"
            task == null || task.createdAt != target.createdAt -> "UNAVAILABLE"
            task.deletedAt != null -> "DELETED"
            task.archivedAt != null -> "ARCHIVED"
            task.target() != target -> "OCCURRENCE_CHANGED"
            else -> checkNotNull(progress).state.name
        }
        verify()
        check(journal.intentTask(actor, ref) == record)
        buildJsonObject {
            put("ref", args.getValue("ref"))
            put("version", record.version)
            put("state", state)
            if (target != null) put("taskId", target.id)
            if (progress != null && state == progress.state.name) {
                put("completedSteps", progress.done)
                put("totalSteps", progress.total)
            }
        }
    }
}

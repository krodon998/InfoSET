package me.rerere.rikkahub.data.repository

import android.content.Context
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import me.rerere.rikkahub.data.ai.RecallIntent
import me.rerere.rikkahub.data.ai.memoryStamp
import me.rerere.rikkahub.data.db.entity.TaskEntity
import me.rerere.rikkahub.data.sync.EncryptedSnapshotStore

internal fun TaskEntity.wakeRef() = WakeRef(id, createdAt, memoryStamp(title))

internal fun wakeRows(owner: String, tasks: List<TaskEntity>): List<TaskEntity> {
    val guard = RecallIntent("")
    val progress = taskProgressById(tasks)
    return tasks.filter {
        it.ownerId == owner && it.title.isNotBlank() && it.title.length <= 160 &&
            it.completedAt == null && it.deletedAt == null && it.archivedAt == null &&
            progress[it.id]?.state != TaskExecutionState.DONE && !guard.sensitive(it.title)
    }
}

internal class WakeNotes(private val context: Context, private val owner: String, private val tasks: TaskRepository) {
    private val file = EncryptedSnapshotStore(File(context.noBackupFilesDir, "wake-notes"), WakePins.serializer())
    private val key = UUID.nameUUIDFromBytes("notes/$owner".toByteArray())
    companion object {
        private val lock = Mutex()
        val version = MutableStateFlow(0L)
    }
    private fun read() = try { file.read(key) } catch (_: java.io.FileNotFoundException) { WakePins() }

    suspend fun selected(): List<TaskEntity> = withContext(Dispatchers.IO) {
        lock.withLock {
            val refs = read()
            if (refs.refs.isEmpty()) return@withLock emptyList()
            val rows = wakeRows(owner, tasks.snapshotAll(owner)).associateBy { it.wakeRef() }
            val live = refs.prune(rows.keys)
            // Persist the withdrawal so restoring a completed/archived/edited task
            // does not silently grant its previous disclosure consent again.
            if (live !== refs) {
                file.write(key, live)
                version.value += 1
            }
            live.refs.mapNotNull { rows[it] }
        }
    }

    suspend fun change(id: String, include: Boolean, expected: WakeRef? = null) = withContext(Dispatchers.IO) {
        lock.withLock {
            val rows = tasks.snapshotAll(owner)
            val item = requireNotNull(rows.firstOrNull { it.id == id && it.ownerId == owner })
            val ref = item.wakeRef()
            check(expected == null || ref == expected) { "待办已变更" }
            val next = read().toggle(ref, include, wakeRows(owner, rows).map { it.wakeRef() })
            file.write(key, next)
            version.value += 1
        }
    }

    suspend fun projection(conversation: String, segment: String): String {
        selected()
        val visible = withContext(Dispatchers.IO) {
            lock.withLock {
                val projectionStore = EncryptedSnapshotStore(
                    File(context.noBackupFilesDir, "wake-note-projections"), WakeProjection.serializer(),
                )
                val projectionKey = UUID.nameUUIDFromBytes("notes/$owner/$conversation".toByteArray())
                val old = try { projectionStore.read(projectionKey) }
                catch (_: java.io.FileNotFoundException) { WakeProjection() }
                val rows = wakeRows(owner, tasks.snapshotAll(owner)).associateBy { it.wakeRef() }
                val current = read().live(rows.keys)
                val latest = old.advance(segment, current)
                if (latest != old) projectionStore.write(projectionKey, latest)
                latest.refs.mapNotNull { rows[it] }
            }
        }
        if (visible.isEmpty()) return ""
        return visible.joinToString("\n", prefix = "给醒来的我 · 未完成的事，仅作背景，不自动执行或重复提醒。\n") {
            "· " + JsonPrimitive(it.title).toString().replace("<", "＜").replace(">", "＞")
        }
    }
}

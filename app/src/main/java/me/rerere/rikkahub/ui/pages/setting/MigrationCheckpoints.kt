package me.rerere.rikkahub.ui.pages.setting

import java.io.File
import java.io.FileNotFoundException
import java.util.UUID
import me.rerere.rikkahub.data.repository.*
import me.rerere.rikkahub.data.sync.EncryptedSnapshotStore

/** Persist only the user's selected paths, version pins, destinations and progress, never file bodies. */
internal class MigrationCheckpoints(root: File) {
    private val plans = EncryptedSnapshotStore(File(root, "migration-plans"), SelectedMigration.serializer())
    private val cursors = EncryptedSnapshotStore(File(root, "migration-cursors"), MigrationCursor.serializer())
    private fun key(id: String) = UUID.nameUUIDFromBytes("selected/$id".toByteArray())

    fun start(plan: SelectedMigration) {
        val id = key(plan.bindingId)
        val existing = read(plan.bindingId)
        check(existing == null) { "请先处理未完成的批次" }
        plans.write(id, plan)
        check(plans.read(id) == plan)
    }

    fun read(binding: String): Pair<SelectedMigration, MigrationCursor>? {
        val id = key(binding)
        val plan = try { plans.read(id) } catch (_: FileNotFoundException) { return null }
        check(plan.bindingId == binding)
        val cursor = try { cursors.read(id) } catch (_: FileNotFoundException) { null }
        val progress = cursor?.takeIf { it.operationId == plan.operationId } ?: MigrationCursor(plan.operationId)
        check(progress.completed in 0..plan.items.size)
        return plan to progress
    }

    fun advance(plan: SelectedMigration, cursor: MigrationCursor) {
        check(cursor.operationId == plan.operationId)
        cursors.write(key(plan.bindingId), cursor)
    }

    fun finish(binding: String) {
        plans.discard(key(binding))
        cursors.discard(key(binding))
    }
}

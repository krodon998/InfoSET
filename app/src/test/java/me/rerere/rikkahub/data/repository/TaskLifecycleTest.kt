package me.rerere.rikkahub.data.repository
import kotlinx.serialization.json.jsonObject

import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.db.dao.TaskDAO
import me.rerere.rikkahub.data.db.entity.TaskEntity
import me.rerere.rikkahub.data.db.entity.TaskTransition
import org.junit.Assert.*
import org.junit.Test

class TaskLifecycleTest {

    @Test fun createFromToolAcceptsMinimalAndScheduledInputAndReadsBackByOwner() = runBlocking {
        val db = Rows()
        val repo = TaskRepository(db)
        suspend fun create(input: String) = me.rerere.rikkahub.data.ai.tools.createTaskFromTool(
            "Aire", kotlinx.serialization.json.Json.parseToJsonElement(input).jsonObject, repo)
        val first = create("""{"action":"create","title":"  整理召回  "}""")
        assertTrue(first.id.isNotBlank())
        assertEquals("整理召回", first.title)
        assertEquals(first, repo.readOwned("Aire", first.id))
        assertNull(repo.readOwned("other", first.id))
        val detail = """{"action":"create","scope":"self","taskId":"recall-v2","title":"复核召回","details":"检查旁支","parentId":"","scheduledFor":"2026-12-25","dueLocal":"2026-12-25T18:30","zone":"Asia/Shanghai","repeatDays":7,"remindMinutes":30,"createdAt":1200}"""
        val second = create(detail)
        assertEquals(second, create(detail))
        assertEquals(2, repo.snapshotAll("Aire").size)
        assertEquals("检查旁支", second.details)
        assertEquals("2026-12-25", second.scheduledFor)
        assertEquals(1200L, second.createdAt)
        assertEquals(30, second.remindMinutes)
        assertEquals(7, second.repeatDays)
        assertEquals(java.time.Instant.parse("2026-12-25T10:30:00Z").toEpochMilli(), second.dueAt)
        assertTrue(runCatching { create("""{"title":" "}""") }.isFailure)
        assertTrue(runCatching { create("""{"title":"x","remindMinutes":30}""") }.isFailure)
        assertEquals(2, repo.snapshotAll("Aire").size)
    }
    private class Rows : TaskDAO() {
        val tasks = linkedMapOf<String, TaskEntity>()
        val history = mutableListOf<TaskTransition>()
        override fun referenceChoices(actor: String) = error("unused")
        override fun observeOwned(actor: String) = flowOf(tasks.values.filter { it.ownerId == actor && it.archivedAt == null && it.deletedAt == null })
        override fun observeManaged(actor: String) = flowOf(tasks.values.filter { it.ownerId == actor && it.deletedAt == null })
        override suspend fun allOwned(actor: String) = tasks.values.filter { it.ownerId == actor }.sortedBy { it.id }
        override suspend fun edit(actor: String, id: String, title: String, scheduled: String?, due: Long?, zone: String) = error("unused")
        override suspend fun owned(actor: String, id: String) = tasks[id]?.takeIf { it.ownerId == actor }
        override suspend fun insert(task: TaskEntity): Long {
            if (tasks.putIfAbsent(task.id, task) != null) return -1
            return tasks.size.toLong()
        }
        override suspend fun update(task: TaskEntity) { tasks[task.id] = task }
        override suspend fun append(event: TaskTransition) { history.add(event) }
        override suspend fun children(actor: String, parent: String) = tasks.values.filter {
            it.ownerId == actor && it.parentTaskId == parent && it.archivedAt == null && it.deletedAt == null
        }
    }

    @Test fun manualAndDerivedTransitionsPreserveSiblingsDatesAndHistory() = runBlocking {
        val db = Rows()
        suspend fun add(id: String, parent: String?) = db.createTask(TaskEntity(id, "a", id, 1,
            parentTaskId = parent, dueAt = 42, scheduledFor = "2026-12-01"))
        add("root", null)
        add("branch", "root")
        add("left", "branch")
        add("right", "branch")
        assertTrue(runCatching { add("root", "left") }.isFailure)
        assertTrue(runCatching { db.setCompleted("b", "root", true, 1) }.isFailure)
        db.setCompleted("a", "left", true, 2)
        db.setCompleted("a", "right", true, 3)
        assertEquals(3L, db.tasks.getValue("root").completedAt)
        assertEquals("child", db.history.last().source)
        db.setCompleted("a", "left", false, 4)
        assertNull(db.tasks.getValue("root").completedAt)
        assertNull(db.tasks.getValue("branch").completedAt)
        assertEquals(3L, db.tasks.getValue("right").completedAt)
        db.setCompleted("a", "root", true, 5)
        assertEquals("parent", db.history.last().source)
        val count = db.history.size
        db.setCompleted("a", "root", true, 6)
        assertEquals(count, db.history.size)
        assertEquals(42L, db.tasks.getValue("left").dueAt)
        assertEquals("2026-12-01", db.tasks.getValue("left").scheduledFor)
    }

    @Test fun batchLifecycleAndArchiveRestoreAreTransactionalSemantics() = runBlocking {
        val db = Rows()
        db.createTask(TaskEntity("root", "a", "Root", 1))
        db.createTask(TaskEntity("child", "a", "Child", 2, parentTaskId = "root"))
        db.setCompletedBatch("a", listOf("root"), true, 3)
        assertNotNull(db.tasks.getValue("root").completedAt)
        assertNotNull(db.tasks.getValue("child").completedAt)
        // Existing Task semantics only reopen the requested task; completed descendants stay completed.
        db.setCompletedBatch("a", listOf("root"), false, 4)
        assertNull(db.tasks.getValue("root").completedAt)
        assertNotNull(db.tasks.getValue("child").completedAt)
        db.setCompletedBatch("a", listOf("child"), false, 4)
        assertNull(db.tasks.getValue("child").completedAt)
        db.retireBatch("a", listOf("root", "child"), false, 5)
        assertNotNull(db.tasks.getValue("root").archivedAt)
        assertNotNull(db.tasks.getValue("child").archivedAt)
        val archived = db.allOwned("a")
        db.restoreArchivedBatch("a", listOf("child", "root"), 6)
        assertNull(db.tasks.getValue("root").archivedAt)
        assertNull(db.tasks.getValue("child").archivedAt)
        val restored = db.allOwned("a")
        db.restoreOwnerSnapshot("a", restored, archived, 7)
        assertNotNull(db.tasks.getValue("root").archivedAt)
        assertNotNull(db.tasks.getValue("child").archivedAt)
        assertEquals(listOf("rollback", "rollback"), db.history.takeLast(2).map { it.action })
        assertTrue(runCatching { db.restoreOwnerSnapshot("a", restored, archived, 8) }.isFailure)
    }

    @Test fun retiredAndForeignReferencesHaveNoTaskContent() = runBlocking {
        val db = Rows()
        val resolver = TaskObjectResolver(db)
        val ref = ObjectRef("infoset.todo", "task", "stable")
        for (delete in listOf(false, true)) {
            db.tasks.clear()
            db.createTask(TaskEntity("stable", "a", "Private synthetic title", 1))
            assertEquals("Private synthetic title", resolver.resolve(ref, "a")?.title)
            assertNull(resolver.resolve(ref, "b"))
            assertTrue(runCatching { db.retire("b", "stable", delete, 2) }.isFailure)
            db.retire("a", "stable", delete, 2)
            val hidden = requireNotNull(resolver.resolve(ref, "a"))
            assertEquals(if (delete) ObjectAvailability.DELETED else ObjectAvailability.RESTRICTED, hidden.availability)
            assertNull(hidden.summary)
            assertFalse(hidden.title.contains("synthetic"))
            assertTrue(runCatching { db.setCompleted("a", "stable", true, 3) }.isFailure)
        }
    }

    @Test fun repeatedTaskKeepsItsColorAndAdvancesOnlyRepeatingReminders() = runBlocking {
        val db = Rows()
        val due = 1_800_000_000_000L
        val original = TaskEntity("t", "yin", "task", 1, dueAt = due, repeatDays = 7,
            creationZone = "UTC", swatch = 3, noticeAt = due - 60000L, noticeDays = 7, alarmTone = true)
        db.createTask(original)
        db.setCompleted("yin", "t", true, due)
        val next = db.tasks.getValue("t")
        assertEquals(original.swatch, next.swatch)
        assertEquals(AgendaNotice(due + 604800000L - 60000L, 7, true), next.notice())
        assertNull(next.completedAt)
        db.createTask(original.copy(id = "once", noticeDays = 0))
        db.setCompleted("yin", "once", true, due)
        assertNull(db.tasks.getValue("once").notice())
    }
}

package me.rerere.rikkahub.data.repository
import kotlinx.serialization.json.*
import java.nio.file.Files
import java.util.UUID
import javax.crypto.KeyGenerator
import me.rerere.rikkahub.data.vault.LocalJournal
import me.rerere.rikkahub.data.vault.field
import me.rerere.rikkahub.data.vault.journalHash
import me.rerere.rikkahub.data.vault.verifiedJournal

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
    @Test fun privateIntentLinksOnlyToAnExistingOwnedTaskAndSharesNoText() = runBlocking {
        val root = Files.createTempDirectory("intent-task").toFile()
        try {
            val owner = UUID.randomUUID().toString()
            val key = KeyGenerator.getInstance("AES").generateKey()
            fun local() = LocalJournal(root.resolve(owner), key)
            val db = Rows()
            val tasks = TaskRepository(db)
            val secret = "synthetic-never-public"
            val id = local().append(UUID.randomUUID(), "INT", secret)
            val hof = local().append(UUID.randomUUID(), "HOF", "carry over")
            val jrn = local().append(UUID.randomUUID(), "JRN", "journal")
            fun args(action: String, version: Long? = null, target: String? = null, ref: UUID = id) =
                buildJsonObject {
                    put("ref", ref.toString())
                    put("action", action)
                    version?.let { put("version", it) }
                    target?.let { put("taskId", it) }
                }
            suspend fun run(input: JsonObject) = IntentTasks(owner, local(), tasks).execute(input) { true }.also {
                assertFalse(it.toString().contains(secret))
                assertFalse(it.toString().contains("public-name"))
            }
            assertEquals("UNLINKED", run(args("status")).field("state"))
            assertTrue(tasks.snapshotAll(owner).isEmpty())
            tasks.create(owner, "work", "public-name", details = "public detail")
            tasks.create(owner, "branch", "group", parentId = "work")
            tasks.create(owner, "one", "first", parentId = "branch")
            tasks.create(owner, "two", "second", parentId = "branch")
            tasks.create(owner, "three", "last", parentId = "work")
            tasks.create("yin", "other", "different owner")
            val before = tasks.snapshotAll(owner)
            for (bad in listOf(
                args("link", 1, "work", hof), args("link", 1, "work", jrn),
                args("link", 1, "other"), args("link", 1, "missing"), args("link", 2, "work"),
                JsonObject(args("link", 1, "work") + ("body" to JsonPrimitive(secret))),
            )) assertTrue(runCatching { run(bad) }.isFailure)
            assertTrue(runCatching { IntentTasks("yin", local(), tasks).execute(args("status")) { true } }.isFailure)
            var checks = 0
            assertTrue(runCatching {
                IntentTasks(owner, local(), tasks).execute(args("link", 1, "work")) { ++checks == 1 }
            }.isFailure)
            val linked = run(args("link", 1, "work"))
            assertEquals("2", linked.field("version"))
            assertEquals("PENDING", linked.field("state"))
            assertEquals(linked, run(args("link", 2, "work")))
            assertEquals(before, tasks.snapshotAll(owner))
            assertTrue(runCatching { run(args("link", 2, "three")) }.isFailure)
            tasks.complete(owner, "one")
            val partial = run(args("status"))
            assertEquals("IN_PROGRESS", partial.field("state"))
            assertEquals("1", partial.field("completedSteps"))
            assertEquals("3", partial.field("totalSteps"))
            assertTrue(runCatching { run(args("complete", 1)) }.isFailure)
            val done = run(args("complete", 2))
            assertEquals("DONE", done.field("state"))
            assertEquals("3", done.field("completedSteps"))
            val count = db.history.size
            assertEquals(done, run(args("complete", 2)))
            assertEquals(count, db.history.size)
            tasks.reopen(owner, "two")
            assertEquals("2", run(args("status")).field("completedSteps"))
            assertEquals("public detail", tasks.readOwned(owner, "work")?.details)
            assertEquals("public-name", tasks.readOwned(owner, "work")?.title)
            val open = tasks.snapshotAll(owner)
            val publicData = open.toString() + db.history
            assertFalse(secret in publicData || id.toString() in publicData || "AIRE-INT-" in publicData)
            assertEquals("UNLINKED", run(args("unlink", 2)).field("state"))
            assertEquals(open, tasks.snapshotAll(owner))
            assertTrue(runCatching { run(args("complete", 2)) }.isFailure)
            assertEquals(secret, local().inspect(id))
            assertEquals("carry over", local().inspect(hof))
            assertEquals("journal", local().load(jrn).field("body"))
            assertEquals(3, local().ids(10).size)
        } finally { root.deleteRecursively() }
    }

    @Test fun archivedDeletedOrReusedTaskCannotBeUpdatedThroughAnOldLink() = runBlocking {
        val root = Files.createTempDirectory("intent-stale").toFile()
        try {
            val local = LocalJournal(root, KeyGenerator.getInstance("AES").generateKey())
            val id = local.append(UUID.randomUUID(), "INT", "private")
            val db = Rows()
            val tasks = TaskRepository(db)
            val owner = root.name
            val bridge = IntentTasks(owner, local, tasks)
            suspend fun act(action: String, v: Long? = null) = bridge.execute(buildJsonObject {
                put("action", action)
                put("ref", id.toString())
                v?.let { put("version", it) }
                if (action == "link") put("taskId", "public")
            }) { true }.field("state")
            tasks.create(owner, "public", "public", createdAt = 100)
            assertEquals("PENDING", act("link", 1))
            assertEquals("DONE", act("complete", 2))
            assertEquals("PENDING", act("reopen", 2))
            tasks.retire(owner, "public", false)
            assertEquals("ARCHIVED", act("status"))
            assertTrue(runCatching { act("complete", 2) }.isFailure)
            tasks.restore(owner, "public")
            assertEquals("PENDING", act("status"))
            tasks.retire(owner, "public", true)
            assertEquals("DELETED", act("status"))
            db.tasks["public"] = TaskEntity("public", owner, "replacement", 101)
            assertEquals("UNAVAILABLE", act("status"))
            assertTrue(runCatching { act("complete", 2) }.isFailure)
            assertNull(tasks.readOwned(owner, "public")?.completedAt)
            assertEquals("UNLINKED", act("unlink", 2))
            db.tasks["public"] = db.tasks.getValue("public").copy(
                dueAt = 1_800_000_000_000L, creationZone = "UTC", repeatDays = 7,
            )
            assertEquals("PENDING", act("link", 3))
            assertEquals("OCCURRENCE_CHANGED", act("complete", 4))
            val due = db.tasks.getValue("public").dueAt
            assertTrue(runCatching { act("complete", 4) }.isFailure)
            assertEquals(due, db.tasks.getValue("public").dueAt)
        } finally { root.deleteRecursively() }
    }

    @Test fun migratedIntentNeverInheritsALocalLinkFromUntrustedFields() {
        val row = buildJsonObject {
            put("id", UUID.randomUUID().toString())
            put("source_tag", "AIRE-INT-old")
            put("title", "private")
            put("body", "keep")
            put("digest", journalHash("keep"))
            put("category", "INT")
            put("createdAt", 3L)
            put("intentTask", buildJsonObject { put("id", "user-task") })
        }
        val result = verifiedJournal(row, true)
        assertFalse("intentTask" in result)
        assertEquals("keep", result.field("body"))
        assertEquals("INT", result.field("kind"))
    }

    internal class Rows : TaskDAO() {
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
        override suspend fun retainedChildren(actor: String, id: String) = tasks.values.count {
            it.ownerId == actor && it.parentTaskId == id && it.deletedAt == null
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

    @Test fun recentlyRemovedParentCannotBePurgedWhileItsChildIsRecoverable() = runBlocking {
        val db = Rows()
        val root = TaskEntity("root", "a", "Root", 1,
            details = "root detail", dueAt = 42, scheduledFor = "2026-12-01")
        val child = TaskEntity("child", "a", "Child", 2,
            parentTaskId = root.id, details = "child detail")
        val other = TaskEntity("foreign", "b", "Other owner", 3)
        listOf(root, child, other).forEach { db.createTask(it) }

        db.retireBatch("a", listOf(root.id, child.id), false, 4)
        val archived = db.allOwned("a")
        val history = db.history.toList()
        assertTrue(runCatching { db.purgeRetired("a", root.id, 5) }.isFailure)
        assertTrue(runCatching { db.purgeRetired("b", child.id, 5) }.isFailure)
        assertEquals(archived, db.allOwned("a"))
        assertEquals(history, db.history)
        assertTrue(runCatching { db.restoreArchived("a", child.id, 5) }.isFailure)

        // Restoring the parent and then child recovers their exact original rows.
        db.restoreArchivedBatch("a", listOf(child.id, root.id), 6)
        assertEquals(root, db.tasks.getValue(root.id))
        assertEquals(child, db.tasks.getValue(child.id))

        db.retireBatch("a", listOf(root.id, child.id), false, 7)
        db.purgeRetired("a", child.id, 8)
        db.purgeRetired("a", root.id, 9)
        assertEquals(8L, db.tasks.getValue(child.id).deletedAt)
        assertEquals(9L, db.tasks.getValue(root.id).deletedAt)
        assertEquals("", db.tasks.getValue(root.id).title)
        assertNull(db.tasks.getValue(root.id).details)
        assertNull(db.tasks.getValue(root.id).dueAt)
        assertTrue(runCatching { db.restoreArchived("a", child.id, 10) }.isFailure)
        assertEquals(other, db.tasks.getValue(other.id))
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

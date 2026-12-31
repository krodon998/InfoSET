package me.rerere.rikkahub.data.repository

import java.nio.file.Files
import java.util.UUID
import javax.crypto.KeyGenerator
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import me.rerere.ai.core.validIntentArguments
import me.rerere.rikkahub.data.ai.tools.TaskCreateFailure
import me.rerere.rikkahub.data.ai.tools.createTaskFromTool
import me.rerere.rikkahub.data.vault.*
import org.junit.Assert.*
import org.junit.Test

class IntentTaskLifecycleTest {
    private class Fixture {
        val root = Files.createTempDirectory("intent-real-rows").toFile()
        val owner = root.name
        val key = KeyGenerator.getInstance("AES").generateKey()
        val journal get() = LocalJournal(root, key)
        val rows = TaskLifecycleTest.Rows()
        val tasks = TaskRepository(rows)
        val bridge get() = IntentTasks(owner, journal, tasks)
        fun add(text: String = "private-marker") = journal.append(UUID.randomUUID(), "INT", text)
        fun input(action: String, id: UUID? = null, version: Long? = null, more: JsonObjectBuilder.() -> Unit = {}) =
            buildJsonObject {
                put("action", action)
                id?.let { put("ref", it.toString()) }
                version?.let { put("version", it) }
                more()
            }
        suspend fun call(args: JsonObject) = bridge.execute(args) { true }.also {
            assertFalse(it.toString().contains("private-marker"))
        }
        suspend fun call(action: String, id: UUID? = null, v: Long? = null, more: JsonObjectBuilder.() -> Unit = {}) =
            call(input(action, id, v, more))
    }

    private fun runCase(block: suspend Fixture.() -> Unit) = runBlocking {
        val f = Fixture()
        try { f.block() } finally { f.root.deleteRecursively() }
    }

    @Test fun entireVaultIsPagedByImmutableIdAndFilteredBeforePaging() = runCase {
        val ids = List(43) { add("private-marker-$it") }
        journal.append(UUID.randomUUID(), "HOF", "private-marker-handoff")
        journal.append(UUID.randomUUID(), "JRN", "private-marker-diary")
        val first = call("list")
        assertEquals("43", first.field("total"))
        val all = mutableListOf<String>()
        var page = first
        val firstId = UUID.fromString(first.getValue("items").jsonArray[0].jsonObject.field("ref"))
        val update = input("update", firstId, 1) {
            put("intentState", "IN_PROGRESS")
            put("priority", "HIGH")
            put("trigger", "AT_TIME")
            put("triggerAt", 7000L)
            put("dueAt", 9000L)
            put("object_ref", "infoset.now/post/example-22")
        }
        val changed = call(update)
        assertEquals(changed, call(update))
        assertEquals("2", changed.field("version"))
        assertEquals(changed.field("receipt"), call("status", firstId).field("receipt"))
        while (true) {
            all += page.getValue("items").jsonArray.map { it.jsonObject.field("ref") }
            if (page.field("hasMore") == "false") break
            page = call("list") { put("after", page.field("next")) }
        }
        assertEquals(ids.map { it.toString() }.sorted(), all)
        val match = call("list") {
            put("priority", "HIGH")
            put("intentState", "IN_PROGRESS")
            put("trigger", "AT_TIME")
            put("dueBefore", 9000L)
            put("linked", false)
            put("archived", false)
            put("object_ref", "infoset.now/post/example-22")
        }
        assertEquals(changed, match.getValue("items").jsonArray.single())
        assertEquals("0", call("list") { put("dueBefore", 8999L) }.field("total"))
        assertTrue(tasks.snapshotAll(owner).isEmpty())
    }

    @Test fun allStatesAndArchiveAreIndependentOfAFormalTaskAndSurviveRestart() = runCase {
        val id = add()
        assertEquals("PENDING", call("status", id).field("intentState"))
        assertEquals("IN_PROGRESS", call("update", id, 1) { put("intentState", "IN_PROGRESS") }.field("intentState"))
        assertEquals("DONE", call("complete", id, 2).field("intentState"))
        assertEquals("PENDING", call("reopen", id, 3).field("intentState"))
        val dismissed = call("update", id, 4) { put("intentState", "DISMISSED") }
        assertEquals("DISMISSED", dismissed.field("intentState"))
        val archive = call("archive", id, 5)
        assertEquals("true", archive.field("archived"))
        assertEquals("1", call("list") { put("archived", true) }.field("total"))
        assertTrue(runCatching { call("reopen", id, 6) }.isFailure)
        val restored = call("restore", id, 6)
        assertEquals("false", restored.field("archived"))
        assertEquals("DISMISSED", restored.field("intentState"))
        val undo = input("undo", id, 7)
        val result = call(undo)
        assertEquals("true", result.field("archived"))
        assertEquals(result, call(undo))
        assertTrue(runCatching { call("undo", id, 8) }.isFailure)
        assertEquals("private-marker", journal.inspect(id))
        assertTrue(tasks.snapshotAll(owner).isEmpty())
    }

    @Test fun duplicateRequiresMatchingPrivateBodyAndExplicitSurvivor() = runCase {
        val keep = add()
        val twin = add()
        val other = add("private-marker-different")
        assertEquals("2", call("list") { put("duplicatesOnly", true) }.field("total"))
        assertTrue(runCatching { call("deduplicate", other, 1) { put("keepRef", keep.toString()) } }.isFailure)
        val action = input("deduplicate", twin, 1) { put("keepRef", keep.toString()) }
        val result = call(action)
        assertEquals(result, call(action))
        assertEquals("SUPERSEDED", result.field("intentState"))
        assertEquals(keep.toString(), result.field("duplicateOf"))
        assertEquals("1", call("status", keep).field("version"))
        val undone = call("undo", twin, 2)
        assertEquals("PENDING", undone.field("intentState"))
        assertFalse("duplicateOf" in undone)
        assertEquals(3, journal.ids(10).size)
    }

    @Test fun wakeSelectionRespectsTheExactTriggerAndExcludesInactiveWork() = runCase {
        val now = 9000L
        val next = add()
        val timed = add()
        val deadline = add()
        val other = add()
        call("update", next, 1) { put("trigger", "NEXT_WAKE") }
        call("update", timed, 1) { put("trigger", "AT_TIME"); put("triggerAt", now) }
        call("update", deadline, 1) { put("trigger", "ON_DEADLINE"); put("dueAt", now + 1) }
        call("update", other, 1) { put("trigger", "OBJECT_CHANGED"); put("object_ref", "infoset.now/post/p") }
        suspend fun eligible(at: Long) = call("list") { put("wakeAt", at) }.getValue("items").jsonArray
            .map { UUID.fromString(it.jsonObject.field("ref")) }.toSet()
        assertEquals(setOf(next), eligible(now - 1))
        assertEquals(setOf(next, timed), eligible(now))
        call("complete", timed, 2)
        call("archive", next, 2)
        assertEquals(setOf(deadline), eligible(now + 1))
        assertEquals("1", call("list") {
            put("trigger", "OBJECT_CHANGED")
            put("object_ref", "infoset.now/post/p")
        }.field("total"))
    }

    @Test fun interruptedReservationCanBeUndoneBeforeOrAfterCreatingTheTask() = runCase {
        val first = add()
        val draft = IntentPromotion(UUID.randomUUID().toString(), "新任务", 3000L, "UTC")
        journal.reserveIntent(owner, journal.intent(owner, first), draft)
        assertEquals("true", call("status", first).field("canUndo"))
        assertFalse("promotionPending" in call("undo", first, 1))
        assertTrue(tasks.snapshotAll(owner).isEmpty())
        val second = add()
        val args = input("promote", second, 1) { put("publicTitle", "整理") }
        assertTrue(runCatching { bridge.execute(args) { rows.tasks.isEmpty() } }.isFailure)
        val result = call("undo", second, 1)
        assertFalse("promotionPending" in result)
        assertNotNull(tasks.snapshotAll(owner).single().archivedAt)
        assertTrue(runCatching { call(args) }.isFailure)
        assertEquals("private-marker", journal.inspect(second))
    }

    @Test fun partialBatchCanBeRetriedWithoutTogglingOrTouchingStaleItems() = runCase {
        val a = add()
        val b = add()
        val c = add()
        call("complete", b, 1)
        val args = input("batch") {
            put("operation", "update")
            put("priority", "URGENT")
            put("trigger", "NEXT_WAKE")
            putJsonArray("items") {
                for (id in listOf(a, b, c)) addJsonObject { put("ref", id.toString()); put("version", 1L) }
            }
        }
        val result = call(args)
        assertEquals(result, call(args))
        val items = result.getValue("items").jsonArray.map { it.jsonObject }
        assertEquals("URGENT", items[0].field("priority"))
        assertEquals("STALE_VERSION", items[1].field("code"))
        assertEquals("DONE", call("status", b).field("intentState"))
        assertEquals("NORMAL", call("status", b).field("priority"))
        assertEquals("NEXT_WAKE", items[2].field("trigger"))
        assertEquals("2", call("status", c).field("version"))
    }

    @Test fun promotionResumesAfterRoomCommitAndUndoArchivesOnlyTheUntouchedTask() = runCase {
        val id = add()
        call("update", id, 1) {
            put("trigger", "OBJECT_CHANGED")
            put("object_ref", "infoset.reading/item/private-123")
            put("dueAt", 99999L)
        }
        val args = input("promote", id, 2) { put("publicTitle", "继续读书") }
        assertTrue(runCatching { bridge.execute(args) { rows.tasks.isEmpty() } }.isFailure)
        val committed = tasks.snapshotAll(owner).single()
        assertEquals("true", call("status", id).field("promotionPending"))
        assertTrue(runCatching { call("promote", id, 2) { put("publicTitle", "换标题") } }.isFailure)
        val resumed = call("promote", id, 2)
        assertEquals(committed.id, resumed.field("taskId"))
        assertEquals("3", resumed.field("version"))
        assertFalse("promotionPending" in resumed)
        assertEquals("继续读书", committed.title)
        assertNull(committed.dueAt)
        assertFalse("private" in committed.toString())
        assertFalse(id.toString() in committed.toString())
        assertEquals(1, tasks.snapshotAll(owner).size)
        assertEquals("1", call("list") { put("linked", true) }.field("total"))
        val undone = call("undo", id, 3)
        assertEquals("UNLINKED", undone.field("state"))
        assertNotNull(tasks.readOwned(owner, committed.id)?.archivedAt)
        assertEquals("private-marker", journal.inspect(id))
        assertEquals(1, tasks.snapshotAll(owner).size)
    }

    @Test fun promotionRetryDoesNotDuplicateAndEditedPublicWorkBlocksUndo() = runCase {
        val id = add()
        val args = input("promote", id, 1) { put("publicTitle", "准备礼物") }
        val replies = coroutineScope { List(4) { async(kotlinx.coroutines.Dispatchers.Default) { call(args) } }.awaitAll() }
        assertEquals(1, replies.distinct().size)
        val visible = tasks.snapshotAll(owner).single()
        tasks.edit(owner, visible.id, "已编辑", null, null, java.time.ZoneId.systemDefault())
        assertTrue(runCatching { call("undo", id, 2) }.exceptionOrNull() is IntentFailure)
        assertEquals("已编辑", tasks.readOwned(owner, visible.id)?.title)
        assertNull(tasks.readOwned(owner, visible.id)?.archivedAt)
        assertEquals(visible.id, call("status", id).field("taskId"))
        tasks.complete(owner, visible.id)
        assertEquals("DONE", call("status", id).field("intentState"))
        assertEquals("DONE", call("unlink", id, 2).field("intentState"))
        assertEquals("DONE", call("undo", id, 3).field("state"))
    }

    @Test fun invalidDependenciesAndUntrustedLegacyControlsNeverBecomeActions() = runCase {
        val id = add()
        for (value in listOf(
            input("update", id, 1) { put("trigger", "AT_TIME") },
            input("update", id, 1) { put("trigger", "OBJECT_CHANGED") },
            input("update", id, 1) { put("trigger", "ON_DEADLINE") },
            input("promote", id, 1),
        )) assertTrue(runCatching { call(value) }.exceptionOrNull() is IntentFailure)
        for (value in listOf(
            input("list") { put("actor", "other") },
            input("list") { put("limit", 21) },
            input("update", id, 1) { put("object_ref", "secret body") },
            input("update", id, 1) { put("priority", "1") },
            input("promote", id, 1) { put("body", "hidden") },
            input("promote", id, 1) { put("publicTitle", " ") },
            input("deduplicate", id, 1) { put("keepRef", id.toString()) },
        )) assertFalse(validIntentArguments(value))
        val raw = buildJsonObject {
            put("id", UUID.randomUUID().toString())
            put("source_tag", "AIRE-INT-migrated")
            put("createdAt", 777L)
            put("title", "legacy")
            put("category", "INT")
            put("body", "private-marker")
            put("digest", journalHash("private-marker"))
            for (key in localIntentKeys) put(key, "foreign")
        }
        journal.accept(verifiedJournal(raw, true))
        val old = UUID.fromString(raw.field("id"))
        assertEquals("PENDING", call("status", old).field("intentState"))
        assertEquals("DONE", call("complete", old, 1).field("intentState"))
        journal.accept(verifiedJournal(raw, true))
        assertEquals("DONE", call("status", old).field("intentState"))
        assertEquals("private-marker", journal.inspect(old))
    }

    @Test fun sameFormalRequestConfirmsTheSameRowAndRejectsSilentChanges() = runCase {
        suspend fun create(title: String, time: String, user: String = owner) = createTaskFromTool(user, buildJsonObject {
            put("requestId", "retry-01")
            put("title", title)
            put("dueLocal", time)
            put("zone", "Asia/Shanghai")
        }, tasks)
        val first = create("读书", "2026-12-28T19:00")
        assertEquals(first, create("读书", "2026-12-28T19:00"))
        assertNotEquals(first.id, create("读书", "2026-12-28T19:00", "other").id)
        val conflict = runCatching { create("读书", "2026-12-28T20:00") }.exceptionOrNull() as TaskCreateFailure
        assertEquals("REQUEST_CONFLICT", conflict.code)
        assertEquals(first.id, conflict.taskId)
        val invalid = runCatching { create("读书", "tomorrow") }.exceptionOrNull() as TaskCreateFailure
        assertEquals("dueLocal", invalid.field)
        assertEquals(listOf(first), tasks.snapshotAll(owner))
    }
}

package me.rerere.rikkahub.data.vault

import java.nio.file.Files
import java.util.UUID
import javax.crypto.KeyGenerator
import kotlin.uuid.Uuid
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import me.rerere.rikkahub.data.repository.IntentTasks
import me.rerere.rikkahub.data.repository.TaskRepository
import me.rerere.rikkahub.data.repository.TaskLifecycleTest
import org.junit.Assert.*
import org.junit.Test

class PrivateIntentReviewTest {
    private class Fixture {
        val root = Files.createTempDirectory("private-review").toFile()
        val actor = Uuid.random()
        val key = KeyGenerator.getInstance("AES").generateKey()
        val journal get() = LocalJournal(root.resolve(actor.toString()), key)
        val tasks = TaskRepository(TaskLifecycleTest.Rows())
        val ledger get() = IntentTasks(actor.toString(), journal, tasks)
        var allowed = true
        var calls = 0
        var beforeReply: () -> Unit = {}
        var inject = false
        val seen = mutableListOf<String>()
        val privateModel = object : VaultBrain {
            override val binding = VaultBrainBinding(actor, Uuid.random(), "test", "isolated")
            override suspend fun run(instruction: String, input: String): String {
                calls++
                val evidence = Json.parseToJsonElement(input).jsonArray
                seen += input
                beforeReply()
                return buildJsonObject {
                    putJsonArray("items") {
                        evidence.forEachIndexed { index, item ->
                            addJsonObject {
                                put("n", index)
                                put("priority", "HIGH")
                                put("next", "CONTINUE")
                                if ("字符串 work" in instruction) put("work", "private-output-" + item.jsonObject.field("body"))
                                if (inject) put("body", "private-injected")
                            }
                        }
                    }
                }.toString()
            }
        }

        fun request(action: String, id: UUID? = null, version: Long = 1, after: String? = null) = buildJsonObject {
            put("action", action)
            if (id != null) {
                put("ref", id.toString())
                put("version", version)
            }
            after?.let { put("after", it) }
        }

        suspend fun call(input: JsonObject) =
            PrivateIntentReview(actor.toString(), journal, privateModel) { allowed }.run(input) { query ->
                ledger.execute(query) { allowed }
            }.also { assertFalse("private-" in it.toString()) }

        suspend fun fail(code: String, input: JsonObject) {
            val error = runCatching { call(input) }.exceptionOrNull()
            assertEquals(code, (error as? IntentReviewFailure)?.code)
        }
    }

    private fun runCase(block: suspend Fixture.() -> Unit) = runBlocking {
        val test = Fixture()
        try { test.block() } finally { test.root.deleteRecursively() }
    }

    @Test fun localBodiesPagePrivatelyAndWorkPersistsAcrossReopen() = runCase {
        val ids = List(26) { journal.append(UUID.randomUUID(), "INT", "private-intent-$it-" + "a".repeat(920)) }
        val diary = journal.append(UUID.randomUUID(), "JRN", "private-diary")
        val first = call(request("review"))
        val second = call(request("review", after = first.field("next")))
        assertEquals(20, first.getValue("items").jsonArray.size)
        assertEquals(6, second.getValue("items").jsonArray.size)
        assertTrue(calls >= 3)
        assertFalse(seen.any { "private-diary" in it })
        for (n in ids.indices) assertTrue(seen.any { "private-intent-$n-" in it })
        fail("NOT_FOUND", request("review", diary))
        val result = call(request("work", ids.first()))
        assertEquals("2", result.field("version"))
        val current = journal.intent(actor.toString(), ids.first())
        assertEquals("IN_PROGRESS", current.state)
        assertEquals("HIGH", current.plan.field("priority"))
        assertTrue(current.plan.field("privateWork").startsWith("private-output-private-intent-0-"))
        assertEquals(current.receipt, result.field("receipt"))
        assertFalse(root.walk().filter { it.isFile }.any { "private-" in it.readBytes().decodeToString() })
        fail("STALE_VERSION", request("work", ids.first()))
        call(request("review", ids.first(), 2))
        assertTrue("private-output-private-intent-0-" in seen.last())
    }

    @Test fun actualLinkAndUndoRespectEncryptedWorkAndNeverCopyItIntoTasks() = runCase {
        val id = journal.append(UUID.randomUUID(), "INT", "private-task")
        call(request("work", id))
        val undone = ledger.execute(request("undo", id, 2)) { true }
        assertEquals("PENDING", undone.field("intentState"))
        assertFalse("privateWork" in journal.intent(actor.toString(), id).plan)
        call(request("work", id, 3))
        val promotion = JsonObject(request("promote", id, 4) + ("publicTitle" to JsonPrimitive("处理一项事务")))
        val linked = ledger.execute(promotion) { true }
        val task = tasks.snapshotAll(actor.toString()).single()
        assertEquals(task.id, linked.field("taskId"))
        assertFalse("private-" in task.toString())
        assertFalse("private-" in linked.toString())
        val completed = ledger.execute(request("complete", id, 5)) { true }
        assertEquals("DONE", completed.field("state"))
        assertFalse("private-" in completed.toString())
        fail("CONFLICT", request("work", id, 5))
    }

    @Test fun handoffIsPrivateAndCreatesOneIdempotentFollowUpOnly() = runCase {
        val id = journal.append(UUID.randomUUID(), "HOF", "private-handoff")
        assertEquals(1, call(request("handoff_review")).getValue("items").jsonArray.size)
        fail("NOT_FOUND", request("work", id))
        val first = call(request("handoff_work", id))
        val second = call(request("handoff_work", id))
        assertEquals(first.field("intentRef"), second.field("intentRef"))
        assertEquals(1, journal.intents(actor.toString(), false).size)
        assertEquals("private-output-private-handoff", journal.load(UUID.fromString(first.field("intentRef"))).field("body"))
        assertFalse(journal.load(id).handoffArchived())
    }

    @Test fun injectedFieldsRevocationAndConcurrentEditsNeverSaveModelText() = runCase {
        val id = journal.append(UUID.randomUUID(), "INT", "private-text")
        val args = request("work", id)
        inject = true
        fail("INVALID_PRIVATE_REPLY", args)
        inject = false
        beforeReply = { allowed = false }
        fail("PRIVATE_ACCESS_DENIED", args)
        fail("PRIVATE_ACCESS_DENIED", args)
        assertEquals(2, calls)
        allowed = true
        beforeReply = { journal.revise(id, "1", buildJsonObject { put("title", "private-edit") }) }
        fail("STALE_VERSION", args)
        assertFalse("privateWork" in journal.intent(actor.toString(), id).plan)
    }
}

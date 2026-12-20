package me.rerere.rikkahub.data.runtime

import java.nio.file.Files
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.datastore.ModelOperation
import me.rerere.rikkahub.utils.JsonInstant
import org.junit.Assert.*
import org.junit.Test

class RuntimeToolDispatchTest {
    @Test
    fun skillContractIsChatOnlyEvenForBackgroundAgents() {
        val tools = listOf("use_skill", "infoset_create_skill").map { name ->
            me.rerere.ai.core.Tool(name = name, description = name, execute = { emptyList() })
        }
        val params = me.rerere.ai.provider.TextGenerationParams(
            model = me.rerere.ai.provider.Model(), tools = tools,
        )
        for (operation in ModelOperation.entries) {
            val result = runCatching { operation.contextPolicy().textParams(params, "skills").tools }
            when (operation) {
                ModelOperation.CHAT -> assertEquals(tools, result.getOrThrow())
                ModelOperation.MEMORY_EMBED -> assertTrue(result.isFailure)
                else -> assertTrue(operation.name, result.getOrThrow().isEmpty())
            }
        }
    }

    private val conversation = Uuid.random()
    private val directory = "infoset_tool_directory"
    private val key = "mcp:fixture:read"

    private fun task(id: String = "one", status: RuntimeExecutionStatus = RuntimeExecutionStatus.RUNNING) =
        RuntimeTaskExecution(
            taskId = id,
            operation = ModelOperation.CHAT,
            currentStepKey = "model:1",
            status = status,
            routingSnapshot = ModelRoutingSnapshot(ModelOperation.CHAT, 1, 0, emptyList(), 0),
            createdAt = 1,
            updatedAt = 1,
            conversationId = conversation,
        )

    private fun verify(block: suspend (RuntimeExecutionStore, () -> RuntimeExecutionStore) -> Unit) = runBlocking {
        val root = Files.createTempDirectory("runtime-dispatch").toFile()
        try {
            block(RuntimeExecutionStore.inDirectory(root)) { RuntimeExecutionStore.inDirectory(root) }
        } finally {
            root.deleteRecursively()
        }
    }

    private suspend fun RuntimeExecutionStore.begin(id: String = "one") =
        startTool(id, directory, key, false, conversation)

    private suspend fun expired(block: suspend () -> Unit) {
        val error = runCatching { block() }.exceptionOrNull()
        assertTrue("Expected cancellation, got $error", error is CancellationException)
    }

    @Test fun missingAndRetiredTaskCannotRunOrBeResurrected() = verify { store, _ ->
        expired { store.begin() }
        expired { store.finishTool("one", key, "gone") }
        assertTrue(store.state.value.tasks.isEmpty())
        for (status in RuntimeExecutionStatus.entries.filterNot { it == RuntimeExecutionStatus.RUNNING }) {
            val before = task(status = status)
            store.upsertTask(before)
            expired { store.begin() }
            expired { store.finishTool("one", key, "stale") }
            assertEquals(before, store.task("one"))
        }
    }

    @Test fun simultaneousClaimsAndLateSameNameReceiptCannotReplaceAnOwner() = verify { store, disk ->
        store.upsertTask(task())
        val winners = coroutineScope {
            List(12) {
                async(Dispatchers.Default) {
                    try { store.begin() } catch (_: CancellationException) { null }
                }
            }.awaitAll().filterNotNull()
        }
        val first = checkNotNull(winners.single().activeToolLease)
        assertEquals(first, disk().task("one")?.activeToolLease)
        store.finishTool("one", key, first)
        val second = checkNotNull(store.begin().activeToolLease)
        assertNotEquals(first, second)
        expired { store.finishTool("one", key, first) }
        expired { store.finishTool("one", "different", second) }
        assertEquals(second, disk().task("one")?.activeToolLease)
        assertNull(store.finishTool("one", key, second).activeToolKey)
    }

    @Test fun wrongConversationAndOverlappingModelCannotDispatch() = verify { store, _ ->
        store.upsertTask(task())
        expired { store.startTool("one", directory, key, false, Uuid.random()) }
        store.upsertTask(task().copy(currentAttemptId = "provider-still-running"))
        expired { store.begin() }
        assertNull(store.task("one")?.activeToolLease)
    }

    @Test fun restartRecoversOnlyUntouchedRowsLoadedFromDisk() = verify { store, disk ->
        store.upsertTask(task())
        store.upsertTask(task("two"))
        val restored = disk()
        assertTrue(restored.interruptedAtStartup(restored.task("one")!!))
        restored.begin()
        restored.upsertTask(task("created-in-this-process"))
        val interrupted = restored.state.value.tasks.filter(restored::interruptedAtStartup)
        assertEquals(listOf("two"), interrupted.map { it.taskId })
        assertFalse(restored.interruptedAtStartup(restored.task("one")!!))
    }

    @Test fun cancellationDoesNotClearAnotherTurnsIdenticalTool() = verify { store, disk ->
        store.upsertTask(task())
        store.upsertTask(task("two"))
        val original = store.begin()
        val other = store.begin("two")
        store.upsertTask(task(status = RuntimeExecutionStatus.CANCELLED))
        expired { store.finishTool("one", key, original.activeToolLease!!) }
        assertEquals(RuntimeExecutionStatus.CANCELLED, disk().task("one")?.status)
        assertEquals(other, store.task("two"))
        store.finishTool("two", key, other.activeToolLease!!)
    }

    @Test fun legacyRuntimeRowsDoNotRequireALease() {
        val previous = RuntimePersistedState(tasks = listOf(task().copy(activeToolKey = key)))
        val json = JsonInstant.encodeToString(RuntimePersistedState.serializer(), previous)
            .replace(",\"activeToolLease\":null", "")
        assertFalse(json.contains("activeToolLease"))
        val restored = JsonInstant.decodeFromString<RuntimePersistedState>(json)
        assertEquals(previous, restored)
        assertNull(restored.tasks.single().activeToolLease)
    }
}

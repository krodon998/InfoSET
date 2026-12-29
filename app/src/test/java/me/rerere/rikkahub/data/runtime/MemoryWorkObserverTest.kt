package me.rerere.rikkahub.data.runtime

import me.rerere.ai.ui.StreamChunk
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.ai.UsageSource
import me.rerere.rikkahub.data.ai.UsageTag
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.memoryId
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class MemoryWorkObserverTest {
    @Test fun manuallyUpdatingAllLedgersAlsoExposesTheActiveSingleGalaxyRequest() {
        val actor = Assistant(enableMemory = true, atomizationModelEnabled = true)
        val settings = Settings(assistantId = actor.id, assistants = listOf(actor))
        val g = UUID.randomUUID().toString()
        val task = "ledger/${actor.id}/${me.rerere.rikkahub.data.ai.galaxyLedgerPath(g)}"
        val real = MemoryWorkObserver.begin(settings, UsageTag(UsageSource.MEMORY, actor.id, memoryTask = task),
            "test-ledger", "星系账本", "test", listOf(UIMessage.user("synthetic")), false)
        val keys = manualLedgerTaskKeys(actor.id.toString(), listOf(g))
        assertEquals("test-ledger",MemoryWorkObserver.current(MemoryWorkObserver.snapshots.value, settings,
            actor.id.toString(), actor.memoryId, keys)?.attempt)
        assertFalse(task in manualLedgerTaskKeys(actor.id.toString(), emptyList()))
        MemoryWorkObserver.finish(real, settings)
    }

    @Test fun exactScopeAndRealChunksOnly() {
        val actor = Assistant(enableMemory = true, atomizationModelEnabled = true)
        val other = Assistant(enableMemory = true, atomizationModelEnabled = true)
        val settings = Settings(assistantId = actor.id, assistants = listOf(actor, other))
        val task = "galaxy-review/" + UUID.randomUUID()
        val tag = UsageTag(UsageSource.MEMORY, actor.id, memoryTask = task)
        val lease = requireNotNull(MemoryWorkObserver.begin(settings, tag, "attempt", "整理", "test-model",
            listOf(UIMessage.system("fixture instruction"), UIMessage.user("fixture input")), streaming = true))
        val scope = setOf(task)
        fun row(current: Settings = settings) = MemoryWorkObserver.current(MemoryWorkObserver.snapshots.value,
            current, actor.id.toString(), actor.memoryId, scope)
        assertEquals(MemoryWorkPhase.REQUEST, row()?.phase)
        assertEquals(listOf("fixture instruction", "fixture input"), row()?.request?.map { it.body })
        assertNull(MemoryWorkObserver.current(MemoryWorkObserver.snapshots.value, settings,
            actor.id.toString(), actor.memoryId, setOf("galaxy-review/not-this-run")))
        MemoryWorkObserver.delta(lease, settings, StreamChunk.ReasoningDelta("r", "not visible text"))
        assertEquals("", row()?.response)
        MemoryWorkObserver.delta(lease, settings, StreamChunk.TextDelta("t", "actual "))
        MemoryWorkObserver.delta(lease, settings, StreamChunk.TextDelta("t", "reply"))
        assertEquals("actual reply", row()?.response)
        assertEquals(MemoryWorkPhase.STREAMING, row()?.phase)
        assertNull(row(settings.copy(assistantId = other.id)))
        MemoryWorkObserver.finish(lease, settings)
        assertEquals(MemoryWorkPhase.RESPONSE, row()?.phase)
    }

    @Test fun supersededAttemptCannotModifyReplacementAndRevokedScopeHidesPayload() {
        val actor = Assistant(enableMemory = true, atomizationModelEnabled = true)
        val settings = Settings(assistantId = actor.id, assistants = listOf(actor))
        val name = "atomize/" + UUID.randomUUID()
        val tag = UsageTag(UsageSource.MEMORY, actor.id, memoryTask = name)
        val first = MemoryWorkObserver.begin(settings, tag, "A", "原子", "model",
            listOf(UIMessage.user("first")), streaming = false)
        val second = MemoryWorkObserver.begin(settings, tag, "B", "原子", "model",
            listOf(UIMessage.user("new")), streaming = false)
        MemoryWorkObserver.finish(first, settings, UIMessage.assistant("stale"))
        val key = MemoryWorkKey(actor.id.toString(), actor.memoryId, name)
        assertEquals("B", MemoryWorkObserver.snapshots.value[key]?.attempt)
        assertEquals("", MemoryWorkObserver.snapshots.value[key]?.response)
        val revoked = settings.copy(assistants = listOf(actor.copy(enableMemory = false)))
        MemoryWorkObserver.finish(second, revoked, UIMessage.assistant("must disappear"))
        assertNull(MemoryWorkObserver.snapshots.value[key])
        assertNull(MemoryWorkObserver.begin(settings, tag.copy(source = UsageSource.CHAT), "C", "chat", "model",
            listOf(UIMessage.user("not memory")), streaming = false))
    }
}

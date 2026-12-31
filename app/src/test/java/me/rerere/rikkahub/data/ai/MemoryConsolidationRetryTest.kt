package me.rerere.rikkahub.data.ai

import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.tools.MemoryGalaxyToolNames
import me.rerere.rikkahub.data.datastore.ModelOperation
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.runtime.ModelRoutingSnapshot
import me.rerere.rikkahub.data.runtime.RuntimeExecutionStatus
import me.rerere.rikkahub.data.runtime.RuntimeTaskExecution
import org.junit.Assert.*
import org.junit.Test

class MemoryConsolidationRetryTest {
    private fun stalled(key: String) =
        RuntimeTaskExecution(
            taskId = key,
            operation = ModelOperation.MEMORY_ORGANIZE,
            currentStepKey = "model:0",
            status = RuntimeExecutionStatus.WAITING_MODEL,
            routingSnapshot =
                ModelRoutingSnapshot(ModelOperation.MEMORY_ORGANIZE, 1, 1, emptyList(), 1),
            checkpointRef = key,
            waitingReason = "all_candidates_exhausted",
            createdAt = 1,
            updatedAt = 1,
        )

    @Test
    fun retryStartsANewEpochOncePerStageAndNeverDuringFallback() {
        val stage = MemoryConsolidationRetry()
        val first = stalled("dream:0")
        assertTrue(stage.shouldRestart("dream:0", first))
        assertFalse(stage.shouldRestart("dream:0", first))
        assertFalse(stage.shouldRestart("dream:1", null))
        assertFalse(stage.shouldRestart("dream:1", stalled("dream:1")))
        assertTrue(MemoryConsolidationRetry().shouldRestart("dream:0", first))
    }

    @Test
    fun retryNeverReplacesOtherTasksOrAnActivePermissionWait() {
        val original = stalled("dream")
        for (task in
            listOf(
                original.copy(taskId = "different"),
                original.copy(checkpointRef = "another"),
                original.copy(status = RuntimeExecutionStatus.WAITING_PERMISSION),
                original.copy(status = RuntimeExecutionStatus.RUNNING),
                original.copy(status = RuntimeExecutionStatus.WAITING_TOOL),
                original.copy(waitingReason = "dependency_wait:model"),
            )) assertFalse(MemoryConsolidationRetry().shouldRestart("dream", task))
    }

    @Test
    fun queuedChatIsNeverReextractedEvenDuringManualReview() {
        val assistant = Assistant(enableMemory = true, atomizationEnabled = true)
        assertFalse(assistant.dreamExtractsChat)
        assertFalse(assistant.copy(autoConsolidateMemory = false).dreamExtractsChat)
        assertTrue(assistant.copy(atomizationEnabled = false).dreamExtractsChat)
        assertFalse(
            assistant.copy(enableMemory = false, atomizationEnabled = false).dreamExtractsChat
        )
    }

    @Test
    fun onlyCommittedAssignmentsCountAsChanges() {
        fun assigned(body: String, tool: String = MemoryGalaxyToolNames.ASSIGN) =
            UIMessagePart.Tool("call", tool, "{}", output = listOf(UIMessagePart.Text(body)))
                .assignedAtomIds()
        val ok = """{"status":"assigned","change_ids":["change"],"atom_ids":["a","b","a"]}"""
        assertEquals(listOf("a", "b"), assigned(ok))
        assertTrue(assigned(ok, "other").isEmpty())
        assertTrue(assigned(ok.replace("assigned", "locked_by_user")).isEmpty())
        assertTrue(assigned(ok.replace("""["change"]""", "[]")).isEmpty())
        assertTrue(assigned("not a receipt").isEmpty())
    }
}

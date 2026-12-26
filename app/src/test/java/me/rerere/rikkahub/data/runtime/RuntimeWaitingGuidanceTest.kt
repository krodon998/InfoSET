package me.rerere.rikkahub.data.runtime

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import me.rerere.rikkahub.data.datastore.ModelOperation

class RuntimeWaitingGuidanceTest {
    @Test
    fun compressionRetryRefreshesOnlyTheStalledSelectionAtThisBoundary() {
        val op = ModelOperation.COMPRESSION
        val task = RuntimeTaskExecution(
            taskId = "t", operation = op, currentStepKey = "model:0",
            status = RuntimeExecutionStatus.WAITING_MODEL, checkpointRef = "boundary",
            routingSnapshot = ModelRoutingSnapshot(op, 1L, 1L, emptyList(), 1L),
            waitingReason = "no_available_candidate", createdAt = 1L, updatedAt = 1L,
        )
        fun refresh(previous: RuntimeTaskExecution) = previous.refreshCompressionRoute(op, "boundary")
        assertTrue(refresh(task))
        assertTrue(refresh(task.copy(waitingReason = "all_candidates_exhausted")))
        assertTrue(refresh(task.copy(status = RuntimeExecutionStatus.READY_TO_RESUME, waitingReason = null)))
        assertFalse(refresh(task.copy(status = RuntimeExecutionStatus.RUNNING)))
        assertFalse(refresh(task.copy(status = RuntimeExecutionStatus.WAITING_PERMISSION)))
        assertFalse(refresh(task.copy(currentAttemptId = "active")))
        assertFalse(refresh(task.copy(checkpointRef = "different")))
        assertFalse(refresh(task.copy(waitingReason = "process_interrupted_model")))
        assertFalse(task.refreshCompressionRoute(ModelOperation.CHAT, "boundary"))
        assertTrue(RuntimeExecutionWaitingException(task).message.orEmpty().contains("聊天设置 → 设置 → 压缩设置"))
        val hint = waitingGuidance("上下文压缩", "no_available_candidate", false,
            listOf("provider_disabled", "private-provider"), emptyList()).orEmpty()
        assertTrue(hint.contains("停用"))
        assertFalse(hint.contains("private-provider"))
    }

    @Test
    fun configurationReasonsAreScopedAndSanitized() {
        fun hint(empty: Boolean, vararg skipped: String) =
            waitingGuidance("记忆整理", "no_available_candidate", empty, skipped.toList(), emptyList())
        assertTrue(hint(true).orEmpty().contains("添加候选"))
        val text = hint(false, "provider_disabled", "capability_mismatch", "private-label").orEmpty()
        assertTrue(text.contains("已停用") && text.contains("不匹配"))
        assertFalse(text.contains("private-label"))
        assertNull(hint(false, "unknown_reason"))
    }

    @Test
    fun distinguishConnectTimeoutFromMixedFailureAndReadTimeout() {
        val timeout = ModelAttemptFact(
            id = "a", taskId = "task", stepKey = "turn", sequence = 1, providerId = "hidden",
            modelId = "hidden", modelName = "hidden", status = ModelAttemptStatus.FAILED,
            decisionReason = "test", failureReason = "NETWORK", startedAt = 1L,
            failureDetail = "SocketTimeoutException: failed to connect to hidden after 20000ms",
        )
        fun hint(vararg attempts: ModelAttemptFact) =
            waitingGuidance("聊天", "all_candidates_exhausted", false, emptyList(), attempts.toList())
        val text = hint(timeout).orEmpty()
        assertTrue(text.contains("所有请求均连接超时"))
        assertFalse(text.contains("hidden"))
        assertTrue(hint(timeout, timeout.copy(failureReason = "UNKNOWN")).orEmpty().contains("其他错误"))
        assertNull(hint(timeout.copy(failureDetail = "Read timed out")))
        val compression = waitingGuidance("上下文压缩", "all_candidates_exhausted", false, emptyList(),
            listOf(timeout, timeout.copy(sequence = 2, failureDetail = "compression_invalid_format: private")))
            .orEmpty()
        assertTrue(compression.contains("超时") && compression.contains("摘要缺节"))
        assertFalse(compression.contains("hidden") || compression.contains("private"))
    }
}

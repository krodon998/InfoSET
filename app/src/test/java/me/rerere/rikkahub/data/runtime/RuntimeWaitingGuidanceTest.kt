package me.rerere.rikkahub.data.runtime

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RuntimeWaitingGuidanceTest {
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
    }
}

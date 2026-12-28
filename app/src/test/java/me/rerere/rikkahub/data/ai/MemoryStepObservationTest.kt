package me.rerere.rikkahub.data.ai

import org.junit.Assert.*
import org.junit.Test

class MemoryStepObservationTest {
    @Test fun reusedDecisionCountIsNotAWriteOrFee() {
        val observation = MemoryStepObservation()
        observation.begin()
        val label = observation.completedLabel("记忆决策", 42)
        assertEquals("记忆决策 · 当前保留 42 条 · 本次未调用模型 · 文件未变", label)
        assertFalse(label.contains("已更新 42"))
        assertFalse(label.contains("费用"))
    }

    @Test fun localWriteAndProviderResponseAreSeparateAndUnknownIsNotZero() {
        val local = MemoryStepObservation()
        assertTrue(local.completedLabel("星系账本", 2).contains("未核对"))
        local.begin()
        local.fileChanged("/ledger")
        local.fileChanged("/ledger")
        assertTrue(local.completedLabel("星系账本", 2).contains("本次未调用模型 · 1 份文件已变更"))
        val model = MemoryStepObservation()
        model.begin()
        model.providerReturned()
        model.providerReturned()
        assertTrue(model.completedLabel("记忆决策", 1).contains("本次模型回执 2 次 · 文件未变"))
    }
}

package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.ai.AtomicMemoryRecallEngine
import me.rerere.rikkahub.data.model.MemoryAtom
import org.junit.Assert.*
import org.junit.Test

class MemoryFeedbackTest {
    @Test fun reviewSeparatesTechnicalAndAmbiguousMaterial() {
        val plan = AtomizationPlan(emptyList())
        assertEquals(AtomLane.QUIET, plan.candidates("a", "请记住这段提示词").single().reviewLane())
        assertEquals(AtomLane.CHECK, plan.candidates("b", "我们在一起", "Aire").single().reviewLane())
        assertEquals(AtomLane.KEEP, plan.candidates("c", "我们约定每周去散步").single().reviewLane())
        assertTrue(plan.candidates("d", "我爱你，别记").isEmpty())
    }

    @Test fun retainSeparateSourcesAndInjectOnlyOneCopyPerEvent() {
        val plan = AtomizationPlan(emptyList())
        val rows = listOf("a", "b", "a").map { plan.candidates(it, "我爱你").single() }
        assertEquals(listOf("create", "create", "skip"), rows.map { it.action })
        val atom = MemoryAtom("a", "lib", "我爱你", createdAt = 1L, updatedAt = 1L)
        val input = listOf(atom, atom.copy(id = "b", statement = "我爱你！"),
            atom.copy(id = "c", event = "第一次表白"), atom.copy(id = "d", statement = "Aire 说「我爱你」"))
        val selection = AtomicMemoryRecallEngine.recall(input, "我爱你", 2048, allowNonLexicalMatch = true)
        assertEquals(3, selection.candidates.count { it.injected })
    }
}

package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.ai.RecallIntent
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import org.junit.Assert.*
import org.junit.Test

class ReviewStartSelectionTest {
    @Test fun eachOriginalReceivesOneStartupDispositionAcrossSingleAndWholeScopes() {
        fun atom(id: String, statement: String = "普通记录") = MemoryAtom(id, "lib", statement,
            sourceKind = "CHAT", sourceRef = "$id#msg", createdAt = 1, updatedAt = 1)
        val technical = atom("technical", "应用崩溃后草稿本地保存")
        val privateRow = atom("private", "私密日记")
        val emotional = atom("emotional", "应用崩溃后我很难过")
        val archived = atom("archived")
        val scoped = atom("scoped")
        val pinned = atom("pinned").copy(pinned = true)
        val negative = atom("negative").copy(negativeFeedbackCount = 1)
        val fixed = atom("fixed")
        val dormant = atom("dormant").copy(state = MemoryAtomState.DORMANT)
        val markdown = atom("markdown").copy(sourceKind = "MARKDOWN")
        val drifting = atom("drifting")
        val foreign = atom("foreign").copy(memoryId = "other")
        val rows = listOf(technical, privateRow, emotional, archived, scoped, pinned, negative, fixed, dormant, markdown, drifting, foreign)
        val homes = rows.associate { it.id to when (it.id) { "fixed" -> listOf("g", "closed"); "drifting" -> emptyList(); else -> listOf("g") } }
        fun select(whole: Boolean) = fullReviewStartSelection(rows + technical, "lib", "g", whole, homes, setOf("g"),
            setOf("scoped"), setOf("archived"), RecallIntent(""))
        val single = select(false)
        assertEquals(ReviewStartBreakdown(12, 2, 4, 3, 1, markdownProjection = 1), single.breakdown)
        assertEquals(listOf(technical.id, dormant.id), single.candidates.map { it.id })
        val whole = select(true)
        assertEquals(ReviewStartBreakdown(12, 1, 4, 3, 1, markdownProjection = 1), whole.breakdown)
        assertEquals(setOf(technical.id, dormant.id, drifting.id), whole.candidates.map { it.id }.toSet())
        val progress = ReviewProgress("run", "g", 1, emptyList(), 0, Int.MAX_VALUE, fullReview = true,
            startBreakdown = single.breakdown, noModelResult = true, globalDecisionDeferred = true)
        assertTrue(progress.done && progress.retentionAudit()!!.visible)
        assertTrue(progress.label.contains("未发送模型"))
        assertTrue(progress.summary.contains("无权 4"))
    }
    @Test fun temperatureIsNotAReviewExclusionAndUnknownSourcesHaveAnExactCount() {
        fun atom(id: String, state: MemoryAtomState, kind: String?) =
            MemoryAtom(id, "lib", "普通记录", state = state, sourceKind = kind, createdAt = 1, updatedAt = 1)
        val rows = listOf(atom("a", MemoryAtomState.ACTIVE, "CHAT"), atom("c", MemoryAtomState.COOLING, "CHAT"),
            atom("d", MemoryAtomState.DORMANT, "MANUAL"), atom("t", MemoryAtomState.TOMBSTONED, "CHAT"),
            atom("m", MemoryAtomState.ACTIVE, "MARKDOWN"), atom("u", MemoryAtomState.ACTIVE, null))
        val result = fullReviewStartSelection(rows, "lib", "g", true, emptyMap(), setOf("g"), emptySet(), emptySet(), RecallIntent(""))
        assertEquals(setOf("a", "c", "d"), result.candidates.map { it.id }.toSet())
        assertEquals(3, result.breakdown.ineligible)
        assertEquals(1, result.breakdown.tombstoned)
        assertEquals(1, result.breakdown.markdownProjection)
        assertEquals(1, result.breakdown.unsupportedSource)
        assertEquals(0, result.breakdown.textFiltered)
    }
}

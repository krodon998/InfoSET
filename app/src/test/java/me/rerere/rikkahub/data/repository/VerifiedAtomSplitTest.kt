package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.model.MemoryAtom
import org.junit.Assert.*
import org.junit.Test

class VerifiedAtomSplitTest {
    private val ref = "00000000-0000-0000-0000-000000000001#00000000-0000-0000-0000-000000000002"
    private val text = "我喜欢蓝莓。我不喜欢红茶。"
    private val line = EvidenceLine(ref, text, null, "source-stamp")
    private val parent = AtomRevision(MemoryAtom("parent", "lib", text, tags = listOf("偏好"),
        sourceKind = "CHAT", sourceRef = ref, createdAt = 1, updatedAt = 2), setOf("CHAT" to ref))
    private val parts = listOf(AtomSplitPart("我喜欢蓝莓", "隐喜欢蓝莓"), AtomSplitPart("我不喜欢红茶", "隐不喜欢红茶"))

    @Test fun literalIndependentPartsRetainUniqueOffsetsAndSameAuthorizedSource() {
        val proposal = requireNotNull(verifiedSplitCandidates(parent, line, parts.reversed()))
        assertEquals(parent.atom.id, proposal.parentId)
        assertEquals(parent.atom.updatedAt, proposal.parentVersion)
        assertEquals("source-stamp", proposal.sourceStamp)
        assertEquals(parts.map { it.interpretation }, proposal.children.map { it.candidate.fact })
        proposal.children.forEach { child ->
            assertEquals(child.candidate.statement, text.substring(child.start, child.end))
            assertEquals(setOf(ref), child.candidate.sources)
            assertNull(child.candidate.target)
            assertEquals("create", child.candidate.action)
        }
    }

    @Test fun refusesWrongSubjectsPolarityPrivateMultiSourceAndAmbiguousSplits() {
        assertNull(verifiedSplitCandidates(parent, line.copy(speaker = "Aire"), parts))
        assertNotNull(verifiedSplitCandidates(parent, line.copy(speaker = "Aire"), parts.map {
            it.copy(interpretation = it.interpretation.replace("隐", "Aire")) }))
        assertNull(verifiedSplitCandidates(parent, line, parts.map { it.copy(interpretation = "隐喜欢红茶") }))
        assertNull(verifiedSplitCandidates(parent.copy(scope = "conversation:private"), line, parts))
        assertNull(verifiedSplitCandidates(parent.copy(sources = parent.sources + ("CHAT" to "elsewhere")), line, parts))
        assertNull(verifiedSplitCandidates(parent.copy(atom = parent.atom.copy(statement = "隐谈过水果")), line, parts))
        assertNull(verifiedSplitCandidates(parent, line, listOf(parts.first(), parts.first())))
        val reversal = "我以前喜欢蓝莓。现在不喜欢了。"
        assertNull(verifiedSplitCandidates(parent.copy(atom = parent.atom.copy(statement = reversal)), line.copy(text = reversal),
            listOf(AtomSplitPart("我以前喜欢蓝莓", "隐以前喜欢蓝莓"), AtomSplitPart("现在不喜欢了", "隐不喜欢蓝莓"))))
    }
}

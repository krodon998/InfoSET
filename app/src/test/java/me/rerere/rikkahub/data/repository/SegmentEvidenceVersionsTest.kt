package me.rerere.rikkahub.data.repository

import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.skills.SkillFrontmatterParser
import org.junit.Assert.*
import org.junit.Test

class SegmentEvidenceVersionsTest {
    private val atom = MemoryAtom(id = "a", memoryId = "m", statement = "blue flower", createdAt = 1, updatedAt = 2)
    private val edges = linkedSetOf("CHAT" to "window#one", "CHAT" to "window#two")
    private fun version(value: MemoryAtom = atom, sources: Set<Pair<String, String>> = edges, scope: String = "library") =
        segmentEvidenceVersion(value, sources, scope)

    @Test fun fingerprintsMaterialEvidenceButNotAccessCounters() {
        assertEquals(version(), version(atom.copy(updatedAt = 9, surfaceCount = 4, activation = .3)))
        assertEquals(version(), version(sources = edges.reversed().toSet()))
        assertNotEquals(version(), version(atom.copy(statement = "white flower")))
        assertNotEquals(version(), version(atom.copy(sourceExcerpt = "the flower is blue")))
        assertNotEquals(version(), version(sources = setOf(edges.first())))
        assertNotEquals(version(), version(scope = "conversation:one"))
    }

    @Test fun verifiesAllSourcesAndNeverBroadensScope() = runBlocking {
        val meta = SkillFrontmatterParser.parse(SkillFrontmatterParser.compose(
            mapOf("sourceAtomIds" to listOf("a"), "sourceEvidenceVersions" to listOf(version())), "fixture"))
        assertTrue(segmentVersionsMatch(meta, false) { SegmentSourceVersion(version(), "library") })
        assertFalse(segmentVersionsMatch(meta, false) { null })
        assertFalse(segmentVersionsMatch(meta, false) { SegmentSourceVersion(version(atom.copy(statement = "new")), "library") })
        assertFalse(segmentVersionsMatch(meta, false) { SegmentSourceVersion(version(), "conversation:one") })
        val legacy = SkillFrontmatterParser.parse(SkillFrontmatterParser.compose(mapOf("sourceAtomIds" to listOf("a")), "fixture"))
        assertFalse(segmentVersionsMatch(legacy, false) { SegmentSourceVersion(version(), "library") })
        assertTrue(segmentVersionsMatch(legacy, true) { SegmentSourceVersion(version(), "library") })
        val linkedLegacy = SkillFrontmatterParser.parse(SkillFrontmatterParser.compose(
            mapOf("sourceAtomIds" to listOf("a"), "sourceArchiveRefs" to listOf("window#one")), "fixture"))
        assertTrue(segmentVersionsMatch(linkedLegacy, true) { SegmentSourceVersion(version(), "library", edges) })
        assertFalse(segmentVersionsMatch(linkedLegacy, true) { SegmentSourceVersion(version(), "library", setOf(edges.last())) })
    }
}

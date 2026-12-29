package me.rerere.rikkahub.data.repository

import kotlinx.serialization.json.*
import me.rerere.rikkahub.data.model.MemoryAtom
import org.junit.Assert.*
import org.junit.Test

class GalaxyAuditCacheLayoutTest {
    @Test fun completeStatementIncludesNegationBeyondOldEightHundredCharacterCutoff() {
        val source = MemoryGalaxy("g", "fixture", "源星系", null, null, "fixture", 1, 1, setOf("a"))
        val text = "旧记忆与历史材料。".repeat(100) + "但是现在明确不喜欢红茶，不是隐的偏好。"
        assertTrue(text.indexOf("但是现在") > 800)
        val atom = MemoryAtom(id = "a", memoryId = "fixture", statement = text, createdAt = 1, updatedAt = 1)
        val actual = galaxyAuditInput(source, emptyList(), listOf(atom), "").getValue("stars").jsonArray.single().jsonObject
        assertEquals(text, actual.getValue("text").jsonPrimitive.content)
        assertTrue(reviewPageDemand(atom).inputTokens > reviewPageDemand(atom.copy(statement = text.take(800))).inputTokens)
    }
    @Test fun ownsOnlyDisclosedDestinationsAndNeverTruncatesAnAuthorizedNewCatalog() {
        val source = MemoryGalaxy("origin", "fixture", "源星系", null, null, "fixture", 1, 1, setOf("star"))
        val empty = (0..94).map { source.copy(id = "g%03d".format(it), name = "目标星系$it", atomIds = emptySet()) }
        val all = listOf(source, source.copy(id = "fixed", lockLevel = "FIXED"), source.copy(id = "otherLibrary", memoryId = "other")) + empty
        assertEquals(empty.map { it.id }, reviewEditableCatalog(source, all, false, true).map { it.id })
        assertEquals((empty + source).map { it.id }.toSet(), reviewEditableCatalog(source, all, true, true).map { it.id }.toSet())
        assertEquals(empty.take(80).map { it.id }, reviewEditableCatalog(source, all, true, false).map { it.id })
    }

    @Test fun revokedOrRenamedDestinationsAreNotSentButUnrelatedNewOnesDoNotExpandTheGrant() {
        val source = MemoryGalaxy("g", "fixture", "源星系", null, null, "fixture", 1, 1, setOf("a"))
        val dest = source.copy(id = "target", name = "目标", atomIds = emptySet())
        assertTrue(reviewOutboundCatalogIntact(source, listOf(dest), listOf(source, dest, dest.copy(id = "new"))))
        assertFalse(reviewOutboundCatalogIntact(source, listOf(dest), listOf(source)))
        assertFalse(reviewOutboundCatalogIntact(source, listOf(dest), listOf(source, dest.copy(name = "已更名"))))
        assertFalse(reviewOutboundCatalogIntact(source, listOf(dest), listOf(source, dest.copy(lockLevel = "FIXED"))))
    }

    @Test fun stableAuthorizedDestinationPrefixChangesWhenCatalogChangesButNotForNewEvidence() {
        val source = MemoryGalaxy("g", "fixture", "源星系", null, null, "fixture", 1, 1, setOf("a"))
        val destination = source.copy(id = "other", name = "目的地", atomIds = emptySet())
        val a = MemoryAtom(id = "a", memoryId = "fixture", statement = "第一条事实", createdAt = 1, updatedAt = 1)
        val b = a.copy(id = "b", statement = "后续事实")
        val first = galaxyAuditInput(source, listOf(destination), listOf(a), "参考一")
        val next = galaxyAuditInput(source, listOf(destination), listOf(b), "参考二")
        val changed = galaxyAuditInput(source, listOf(destination.copy(name = "新名称")), listOf(b), "参考二")
        fun prefix(j: JsonObject) = j.toString().substringBefore("\"stars\":")
        assertEquals(listOf("source", "destinations", "stars", "reference"), first.keys.toList())
        assertEquals(prefix(first), prefix(next))
        assertNotEquals(prefix(first), prefix(changed))
        assertTrue(prefix(first).contains("目的地"))
        assertEquals("参考二", next.getValue("reference").jsonPrimitive.content)
        assertEquals("后续事实", next.getValue("stars").jsonArray.single().jsonObject.getValue("text").jsonPrimitive.content)
        assertFalse(next.getValue("stars").jsonArray.single().jsonObject.getValue("in_source").jsonPrimitive.boolean)
    }
}

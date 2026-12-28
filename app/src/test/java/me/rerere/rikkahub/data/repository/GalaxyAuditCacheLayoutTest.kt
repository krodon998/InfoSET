package me.rerere.rikkahub.data.repository

import kotlinx.serialization.json.*
import me.rerere.rikkahub.data.model.MemoryAtom
import org.junit.Assert.*
import org.junit.Test

class GalaxyAuditCacheLayoutTest {
    @Test fun ownsOnlyDisclosedDestinationsAndNeverTruncatesAnAuthorizedNewCatalog() {
        val source = MemoryGalaxy("origin", "fixture", "源星系", null, null, "fixture", 1, 1, setOf("star"))
        val empty = (0..94).map { source.copy(id = "g%03d".format(it), name = "目标星系$it", atomIds = emptySet()) }
        val all = listOf(source, source.copy(id = "fixed", lockLevel = "FIXED"), source.copy(id = "otherLibrary", memoryId = "other")) + empty
        assertEquals(empty.map { it.id }, reviewEditableCatalog(source, all, false, true).map { it.id })
        assertEquals((empty + source).map { it.id }.toSet(), reviewEditableCatalog(source, all, true, true).map { it.id }.toSet())
        assertEquals(empty.take(80).map { it.id }, reviewEditableCatalog(source, all, true, false).map { it.id })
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

package me.rerere.rikkahub.service

import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.datastore.MemorySyncCategory
import me.rerere.rikkahub.data.datastore.MemorySyncPolicy
import me.rerere.rikkahub.data.memory.universe.sync.GalaxySyncV2Layout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryGalaxySyncV2Test {
    @Test
    fun inventoryReadsOnlyTheCurrentLocalBodyAndVisitsRemoteOnlyPathsLast() = runBlocking {
        val keys = (1..411).mapTo(linkedSetOf()) { "changes/$it.json" }
        val inventory = MemorySyncInventory(keys, linkedSetOf("changes/412.json", "changes/2.json"))
        val reads = mutableListOf<String>()
        val paths = inventory.paths.iterator()
        repeat(411) { i ->
            assertEquals(i, reads.size)
            val path = paths.next()
            assertEquals("changes/${i + 1}.json", path)
            assertEquals("body-$path", inventory.readLocal(path) {
                reads.add(it)
                "body-$it"
            })
        }
        val remoteOnly = paths.next()
        assertEquals("changes/412.json", remoteOnly)
        assertEquals(null, inventory.readLocal(remoteOnly) { error("unexpected local read") })
        assertTrue(!paths.hasNext())
    }

    @Test
    fun deletedAfterInventoryCannotBeTreatedAsRemoteOnly() = runBlocking {
        val inventory = MemorySyncInventory(setOf("a.json"), setOf("a.json"))
        val result = runCatching { inventory.readLocal("a.json") { null } }
        assertTrue(result.exceptionOrNull() is IllegalStateException)
    }


    @Test
    fun d18_v2GalaxyRootNeverWritesLegacyV1Directory() {
        val policy = MemorySyncPolicy(directory = "InfoSET/忆脉")

        val v1Root = "${policy.root("m")}/${MemorySyncCategory.GALAXIES.label}"
        val v2Root = memorySyncCategoryRoot(policy, "m", MemorySyncCategory.GALAXIES)

        assertEquals("InfoSET/忆脉/${GalaxySyncV2Layout.ROOT_LABEL}", v2Root)
        assertNotEquals(v1Root, v2Root)
        assertTrue(v2Root.endsWith("/星系与归属.v2"))
        assertEquals("InfoSET/忆脉/星系与归属", v1Root)
    }

    @Test
    fun d18_changeFilesAreAppendOnly() {
        val hashA = "aaaaaaaa"
        val hashB = "bbbbbbbb"

        assertEquals(MemorySyncAction.PUSH, appendOnlyGalaxyChangeAction(hashA, null))
        assertEquals(MemorySyncAction.PULL, appendOnlyGalaxyChangeAction(null, hashA))
        assertEquals(MemorySyncAction.IDENTICAL, appendOnlyGalaxyChangeAction(hashA, hashA))
        assertEquals(MemorySyncAction.CONFLICT, appendOnlyGalaxyChangeAction(hashA, hashB))
        assertEquals(MemorySyncAction.IDENTICAL, appendOnlyGalaxyChangeAction(null, null))
    }

    @Test
    fun d18_v2CheckpointNamespaceCannotAliasLegacyCheckpoint() {
        val v2 =
            GalaxySyncV2Layout.checkpointKey(
                library = "m",
                bindingId = "binding",
                pathPrefix = "prefix",
                branch = "main",
                path = "InfoSET/忆脉/m/星系与归属.v2/galaxies/g.json",
            )
        val legacy = "binding/prefix/main/InfoSET/忆脉/m/星系与归属/g.json"

        assertTrue(v2.startsWith("galaxy-v2/m/"))
        assertNotEquals(legacy, v2)
    }

    @Test
    fun d18_threeWayDecisionStillSeparatesIndependentEditsFromConflicts() {
        val baseline = "base"
        assertEquals(
            MemorySyncAction.PUSH,
            memorySyncAction(baseline, baseline, "local-change", baseline),
        )
        assertEquals(
            MemorySyncAction.PULL,
            memorySyncAction(baseline, baseline, baseline, "remote-change"),
        )
        assertEquals(
            MemorySyncAction.CONFLICT,
            memorySyncAction(baseline, baseline, "local-change", "remote-change"),
        )
    }
}

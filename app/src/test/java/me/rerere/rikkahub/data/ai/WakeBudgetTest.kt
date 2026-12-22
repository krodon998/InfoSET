package me.rerere.rikkahub.data.ai

import kotlin.uuid.Uuid
import me.rerere.rikkahub.data.ai.tools.wakeAllows
import org.junit.Assert.*
import org.junit.Test

class WakeBudgetTest {
    @Test fun discoveryNeverAuthorizesAnUnrelatedWrite() {
        val play = setOf("PLAY")
        assertTrue(wakeAllows(play, "infoset_reading", discovery = true))
        assertTrue(wakeAllows(play, "infoset_reading", "read_section"))
        assertFalse(wakeAllows(play, "infoset_reading", "new_book"))
        assertFalse(wakeAllows(play, "infoset_reading", "import_known_aire_memory"))
        assertTrue(wakeAllows(setOf("CREATE"), "infoset_reading", "write_chapter"))
        assertTrue(wakeAllows(setOf("ORGANIZE"), "memory_dream_sweep"))
        assertFalse(wakeAllows(setOf("CREATE"), "memory_dream_sweep"))
        assertTrue(wakeAllows(setOf("MAINTAIN"), "infoset_tasks", "create"))
        assertFalse(wakeAllows(setOf("MAINTAIN"), "infoset_diary"))
        assertFalse(wakeAllows(setOf("MAINTAIN"), "workspace_shell"))
        assertFalse(wakeAllows(emptySet(), "infoset_vault_append"))
        assertFalse(wakeAllows(play, "mcp__files__save"))
        assertTrue(wakeAllows(play, "mcp__garden__read"))
    }

    @Test fun allAwakeKindsCanAcknowledgeTheInboxWithoutChangingItsPolicy() {
        for (kind in listOf("CREATE", "PLAY", "ORGANIZE", "MAINTAIN")) {
            for (action in listOf("list", "read", "ack", "acted")) {
                assertTrue(wakeAllows(setOf(kind), "infoset_event_inbox", action))
            }
            assertFalse(wakeAllows(setOf(kind), "infoset_event_inbox", "mute"))
        }
        assertFalse(wakeAllows(emptySet(), "infoset_event_inbox", "list"))
        assertTrue(wakeAllows(setOf("PLAY"), "infoset_reading", "read_original"))
        assertTrue(wakeAllows(setOf("PLAY"), "infoset_reading", "set_progress"))
        assertTrue(wakeAllows(setOf("CREATE"), "mailbox_query"))
        assertTrue(wakeAllows(setOf("MAINTAIN"), "infoset_vault_intent", "list"))
        assertTrue(wakeAllows(setOf("ORGANIZE"), "memory_atom_write", "update"))
        assertFalse(wakeAllows(setOf("ORGANIZE"), "memory_atom_write", "purge"))
        assertFalse(wakeAllows(setOf("ORGANIZE"), "memory_galaxy_manage", "unlock"))
    }

    @Test fun stableKeysAreScopedAndPercentagesNeverInventData() {
        val actor = Uuid.random()
        val key = memoryCacheSession(actor, "a", "b", "c", "m")
        assertEquals(key, memoryCacheSession(actor, "a", "b", "c", "m"))
        assertNotEquals(key, memoryCacheSession(Uuid.random(), "a", "b", "c", "m"))
        assertNotEquals(key, memoryCacheSession(actor, "a", "bc", "", "m"))
        assertNotEquals(key, memoryCacheSession(actor, "a", "b", "c", "m2"))
        assertEquals("—", cachePercentage(0, 0))
        assertEquals("—", cachePercentage(4, 5))
        assertEquals("25%", cachePercentage(100, 25))
    }
}

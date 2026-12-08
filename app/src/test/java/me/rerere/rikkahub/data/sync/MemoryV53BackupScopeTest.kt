package me.rerere.rikkahub.data.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryV53BackupScopeTest {
    @Test
    fun memoryBackupContainsPersistentUniverseTablesButNotDerivedEvents() {
        val tables = InfoSetBackupApp.MEMORY.tables

        assertTrue("memory_galaxy_alias" in tables)
        assertTrue("memory_galaxy_lineage" in tables)
        assertTrue("memory_galaxy_change" in tables)
        assertTrue("memory_galaxy_proposal" in tables)
        assertFalse("memory_universe_event" in tables)
        assertEquals(4, tables.count {
            it.startsWith("memory_galaxy_") &&
                it !in setOf("memory_galaxy", "memory_galaxy_membership")
        })
    }
}

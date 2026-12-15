package me.rerere.rikkahub.data.ai.tools

import org.junit.Assert.assertEquals
import org.junit.Test

class SourceMigrationToolDirectoryTest {
    @Test
    fun sourceMigrationHandIsDiscoverableAsImportMigrationCapability() {
        assertEquals("import_migration", toolDirectoryCategory("infoset_source_migration"))
    }
}

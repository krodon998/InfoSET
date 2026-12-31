package me.rerere.rikkahub.data.ai.tools

import org.junit.Assert.assertEquals
import org.junit.Test

class SourceMigrationToolDirectoryTest {
    @Test
    fun sourceMigrationHandIsDiscoverableAsImportMigrationCapability() {
        assertEquals("import_migration", toolDirectoryCategory("infoset_source_migration"))
        assertEquals("import_migration", toolDirectoryCategory("infoset_life_import"))
    }

    @Test
    fun duplicateMaintenanceDoesNotSelectTheMonthlyManifestImporter() {
        val entries = listOf(
            ToolDirectoryEntry("historical_import_github", "import_migration", "导入 GitHub 生活信"),
            ToolDirectoryEntry("infoset_life_import", "import_migration", "预览重复件"),
        )
        assertEquals("infoset_life_import",
            rankToolDirectory(entries, "GitHub 迁入的生活信重复了", "import_migration").first().first.name)
        assertEquals("historical_import_github",
            rankToolDirectory(entries, "GitHub 导入生活信").first().first.name)
    }
}

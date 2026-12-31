package me.rerere.rikkahub.data.sync

import org.junit.Assert.assertTrue
import org.junit.Test

class SourceMigrationBackupScopeTest {
    @Test
    fun workspaceBackupCarriesStableSourceRegistryAndImmutableVersions() {
        val tables = InfoSetBackupApp.WORKSPACE.tables

        assertTrue("source_object_registry" in tables)
        assertTrue("source_document_version" in tables)
        assertTrue("source_import_receipt" in tables)
    }
}

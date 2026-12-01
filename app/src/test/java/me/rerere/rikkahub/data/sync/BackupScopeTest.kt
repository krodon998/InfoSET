package me.rerere.rikkahub.data.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupScopeTest {
    @Test
    fun defaultSelectionIncludesEveryCategoryAndApp() {
        val selection = BackupSelection.all().validated()

        assertEquals(BackupCategory.entries.toList(), selection.categories)
        assertEquals(InfoSetBackupApp.allIds, selection.appIds)
        assertTrue(selection.isAllApps)
    }

    @Test
    fun memoryBackupCarriesGalaxyClassification() {
        assertTrue(InfoSetBackupApp.MEMORY.tables.contains("memory_galaxy"))
        assertTrue(InfoSetBackupApp.MEMORY.tables.contains("memory_galaxy_membership"))
    }

    @Test
    fun singleAppSelectionKeepsStableIdentity() {
        val selection = BackupSelection(
            categories = listOf(BackupCategory.APP_DATA),
            appIds = listOf(InfoSetBackupApp.MAILBOX.appId),
        ).validated()

        assertTrue(selection.isSingleAppExport)
        assertEquals(listOf("infoset.mailbox"), selection.appIds)
    }
}

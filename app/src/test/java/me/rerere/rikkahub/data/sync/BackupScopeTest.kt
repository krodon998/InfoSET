package me.rerere.rikkahub.data.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun oldWholeDatabaseKeepsTablesOutsideTheAppSelection() {
        val oldSelection = BackupSelection(appIds = InfoSetBackupApp.allIds - InfoSetBackupApp.HABITAT.appId)
        val whole = InfoSetBackupManifest(createdAt = 1, databaseSchemaVersion = 51, selection = oldSelection)
        assertTrue(whole.restoresWholeDatabase(BackupSelection.all()))
        assertFalse(whole.restoresWholeDatabase(BackupSelection(appIds = listOf(InfoSetBackupApp.CHAT.appId))))
        assertFalse(whole.copy(databaseSchemaVersion = 52).restoresWholeDatabase(BackupSelection.all()))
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

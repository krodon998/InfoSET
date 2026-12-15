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
        val preHabitat = BackupSelection(
            appIds = InfoSetBackupApp.allIds -
                InfoSetBackupApp.HABITAT.appId -
                InfoSetBackupApp.READING.appId -
                InfoSetBackupApp.RANDOM.appId
        )
        val v51 = InfoSetBackupManifest(createdAt = 1, databaseSchemaVersion = 51, selection = preHabitat)
        assertTrue(v51.restoresWholeDatabase(BackupSelection.all()))
        assertFalse(v51.restoresWholeDatabase(BackupSelection(appIds = listOf(InfoSetBackupApp.CHAT.appId))))

        val preReading = BackupSelection(
            appIds = InfoSetBackupApp.allIds -
                InfoSetBackupApp.READING.appId -
                InfoSetBackupApp.RANDOM.appId
        )
        val v54 = InfoSetBackupManifest(createdAt = 1, databaseSchemaVersion = 54, selection = preReading)
        assertTrue(v54.restoresWholeDatabase(BackupSelection.all()))
        assertFalse(v54.restoresWholeDatabase(BackupSelection(appIds = listOf(InfoSetBackupApp.CHAT.appId))))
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

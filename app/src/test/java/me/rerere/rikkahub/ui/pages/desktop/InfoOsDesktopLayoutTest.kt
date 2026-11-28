package me.rerere.rikkahub.ui.pages.desktop

import me.rerere.rikkahub.data.datastore.InfoOsDesktopItemKind
import me.rerere.rikkahub.data.datastore.InfoOsSettings
import me.rerere.rikkahub.data.datastore.NewAppPlacement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InfoOsDesktopLayoutTest {
    private val appIds = listOf("chat", "memory", "mailbox", "settings")

    @Test
    fun oldSettingsBootstrapOnceAndDoNotReAddRemovedApps() {
        val migrated = normalizeDesktopSettings(InfoOsSettings(), appIds)
        assertEquals(appIds, migrated.desktopPages.single().items.map { it.targetId })

        val removed = removeDesktopItem(migrated, "app:memory")
        val normalizedAgain = normalizeDesktopSettings(removed, appIds)
        assertFalse(normalizedAgain.desktopPages.single().items.any { it.targetId == "memory" })
    }

    @Test
    fun drawerOnlyKeepsNewAppsOffHome() {
        val initial = normalizeDesktopSettings(
            InfoOsSettings(newAppPlacement = NewAppPlacement.DRAWER_ONLY),
            appIds.take(2),
        )
        val withNewApp = normalizeDesktopSettings(initial, appIds.take(3))
        assertTrue(withNewApp.desktopPages.single().items.isEmpty())
        assertTrue("mailbox" in withNewApp.knownDesktopAppIds)
    }

    @Test
    fun droppingAppsIntoFolderKeepsSingleReferences() {
        val initial = normalizeDesktopSettings(InfoOsSettings(), appIds)
        val grouped = createDesktopFolder(
            initial,
            firstAppId = "chat",
            secondAppId = "memory",
            folderId = "folder-1",
            folderName = "Folder",
            pageId = DEFAULT_DESKTOP_PAGE_ID,
            insertionIndex = 0,
        )

        assertEquals(listOf("chat", "memory"), grouped.desktopFolders.single().appIds)
        assertEquals(InfoOsDesktopItemKind.FOLDER, grouped.desktopPages.single().items.first().kind)
        assertFalse(grouped.desktopPages.single().items.any { it.id == "app:chat" || it.id == "app:memory" })
    }

    @Test
    fun deletingFolderReturnsAppsToDesktop() {
        val initial = normalizeDesktopSettings(InfoOsSettings(), appIds)
        val grouped = createDesktopFolder(
            initial, "chat", "memory", "folder-1", "Folder", DEFAULT_DESKTOP_PAGE_ID, 0,
        )
        val deleted = deleteDesktopFolder(grouped, "folder-1")

        assertTrue(deleted.desktopFolders.isEmpty())
        assertTrue(deleted.desktopPages.single().items.any { it.id == "app:chat" })
        assertTrue(deleted.desktopPages.single().items.any { it.id == "app:memory" })
    }

    @Test
    fun moveAcrossPagesPreservesStableItemIdentity() {
        var settings = normalizeDesktopSettings(InfoOsSettings(), appIds)
        settings = addDesktopPage(settings, "home-1")
        settings = moveDesktopItem(settings, "app:chat", "home-1", 0)

        assertFalse(settings.desktopPages.first().items.any { it.id == "app:chat" })
        assertEquals("app:chat", settings.desktopPages[1].items.single().id)
    }

    @Test
    fun removingPageMovesItsItemsToRemainingPage() {
        var settings = normalizeDesktopSettings(InfoOsSettings(), appIds)
        settings = addDesktopPage(settings, "home-1")
        settings = moveDesktopItem(settings, "app:chat", "home-1", 0)

        val removed = removeDesktopPage(settings, "home-1")

        assertEquals(1, removed.desktopPages.size)
        assertTrue(removed.desktopPages.single().items.any { it.id == "app:chat" })
    }

    @Test
    fun widgetsUseUniqueInstancesOnHomeAndMinusOne() {
        var settings = normalizeDesktopSettings(InfoOsSettings(), appIds)
        settings = addWidgetToDesktop(settings, "memory", "one", DEFAULT_DESKTOP_PAGE_ID)
        settings = addWidgetToMinusOne(settings, "memory", "two")

        assertEquals("widget:one", settings.desktopPages.single().items.last().id)
        assertEquals("widget:two", settings.minusOneItems.single().id)
    }
}

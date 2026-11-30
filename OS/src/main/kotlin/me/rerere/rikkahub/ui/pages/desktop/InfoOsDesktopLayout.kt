package me.rerere.rikkahub.ui.pages.desktop

import me.rerere.rikkahub.data.datastore.InfoOsDesktopFolder
import me.rerere.rikkahub.data.datastore.InfoOsDesktopItem
import me.rerere.rikkahub.data.datastore.InfoOsDesktopItemKind
import me.rerere.rikkahub.data.datastore.InfoOsDesktopPage
import me.rerere.rikkahub.data.datastore.InfoOsSettings
import me.rerere.rikkahub.data.datastore.NewAppPlacement

internal const val DEFAULT_DESKTOP_PAGE_ID = "home-0"

internal fun appDesktopItem(appId: String) = InfoOsDesktopItem(
    id = "app:$appId",
    kind = InfoOsDesktopItemKind.APP,
    targetId = appId,
)

internal fun folderDesktopItem(folderId: String) = InfoOsDesktopItem(
    id = "folder:$folderId",
    kind = InfoOsDesktopItemKind.FOLDER,
    targetId = folderId,
)

internal fun widgetDesktopItem(widgetId: String, instanceId: String) = InfoOsDesktopItem(
    id = "widget:$instanceId",
    kind = InfoOsDesktopItemKind.WIDGET,
    targetId = widgetId,
    spanColumns = 2,
    spanRows = 1,
)

/**
 * Migrates the old projected desktop once, registers newly introduced apps, and repairs stale
 * folder/page references without discarding unknown future items from a newer backup.
 */
internal fun normalizeDesktopSettings(
    settings: InfoOsSettings,
    registryAppIds: List<String>,
): InfoOsSettings {
    val registryIds = registryAppIds.distinct()
    val firstBootstrap = settings.desktopPages.isEmpty() && settings.knownDesktopAppIds.isEmpty()
    val foldersById = settings.desktopFolders.associateBy { it.id }
    val appsInFolders = settings.desktopFolders.flatMapTo(linkedSetOf()) { it.appIds }
    val seenItemIds = linkedSetOf<String>()

    var pages = (settings.desktopPages.ifEmpty {
        listOf(InfoOsDesktopPage(DEFAULT_DESKTOP_PAGE_ID))
    }).map { page ->
        page.copy(
            items = page.items.filter { item ->
                val validReference = when (item.kind) {
                    InfoOsDesktopItemKind.APP -> item.targetId !in appsInFolders
                    InfoOsDesktopItemKind.FOLDER -> item.targetId in foldersById
                    InfoOsDesktopItemKind.WIDGET -> true
                }
                validReference && seenItemIds.add(item.id)
            }
        )
    }

    val presentFolderIds = pages.flatMap { it.items }
        .filter { it.kind == InfoOsDesktopItemKind.FOLDER }
        .mapTo(mutableSetOf()) { it.targetId }
    val missingFolderItems = settings.desktopFolders
        .filterNot { it.id in presentFolderIds }
        .map { folderDesktopItem(it.id) }

    val presentAppIds = pages.flatMap { it.items }
        .filter { it.kind == InfoOsDesktopItemKind.APP }
        .mapTo(mutableSetOf()) { it.targetId }
    val newRegistryApps = if (firstBootstrap) {
        registryIds
    } else {
        registryIds - settings.knownDesktopAppIds.toSet()
    }
    val appsToPlace = if (settings.newAppPlacement == NewAppPlacement.HOME_AND_DRAWER) {
        newRegistryApps.filterNot { it in appsInFolders || it in presentAppIds }.map(::appDesktopItem)
    } else {
        emptyList()
    }

    if (missingFolderItems.isNotEmpty() || appsToPlace.isNotEmpty()) {
        pages = pages.toMutableList().apply {
            this[0] = first().copy(items = first().items + missingFolderItems + appsToPlace)
        }
    }

    return settings.copy(
        desktopPages = pages,
        knownDesktopAppIds = (settings.knownDesktopAppIds + registryIds).distinct(),
    )
}

internal fun addAppToDesktop(
    settings: InfoOsSettings,
    appId: String,
    pageId: String = settings.desktopPages.firstOrNull()?.id ?: DEFAULT_DESKTOP_PAGE_ID,
): InfoOsSettings {
    val withoutFolderMembership = settings.copy(
        desktopFolders = settings.desktopFolders.map { folder ->
            folder.copy(appIds = folder.appIds - appId)
        }
    )
    val item = appDesktopItem(appId)
    val pages = withoutFolderMembership.desktopPages.ifEmpty {
        listOf(InfoOsDesktopPage(DEFAULT_DESKTOP_PAGE_ID))
    }.map { page -> page.copy(items = page.items.filterNot { it.id == item.id }) }.toMutableList()
    val destination = pages.indexOfFirst { it.id == pageId }.takeIf { it >= 0 } ?: 0
    pages[destination] = pages[destination].copy(items = pages[destination].items + item)
    return withoutFolderMembership.copy(desktopPages = pages)
}

internal fun removeDesktopItem(settings: InfoOsSettings, itemId: String): InfoOsSettings =
    settings.copy(
        desktopPages = settings.desktopPages.map { page ->
            page.copy(items = page.items.filterNot { it.id == itemId })
        },
        minusOneItems = settings.minusOneItems.filterNot { it.id == itemId },
    )

internal fun addDesktopPage(settings: InfoOsSettings, pageId: String): InfoOsSettings =
    if (settings.desktopPages.any { it.id == pageId }) settings
    else settings.copy(desktopPages = settings.desktopPages + InfoOsDesktopPage(pageId))

internal fun removeDesktopPage(settings: InfoOsSettings, pageId: String): InfoOsSettings {
    if (settings.desktopPages.size <= 1) return settings
    val removedIndex = settings.desktopPages.indexOfFirst { it.id == pageId }
    if (removedIndex < 0) return settings
    val removed = settings.desktopPages[removedIndex]
    val remaining = settings.desktopPages.filterNot { it.id == pageId }.toMutableList()
    val destination = (removedIndex - 1).coerceAtLeast(0).coerceAtMost(remaining.lastIndex)
    remaining[destination] = remaining[destination].copy(
        items = remaining[destination].items + removed.items,
    )
    return settings.copy(desktopPages = remaining)
}

internal fun addWidgetToDesktop(
    settings: InfoOsSettings,
    widgetId: String,
    instanceId: String,
    pageId: String,
): InfoOsSettings {
    val item = widgetDesktopItem(widgetId, instanceId)
    val pages = settings.desktopPages.map { page ->
        if (page.id == pageId) page.copy(items = page.items + item) else page
    }
    return settings.copy(desktopPages = pages)
}

internal fun addWidgetToMinusOne(
    settings: InfoOsSettings,
    widgetId: String,
    instanceId: String,
): InfoOsSettings = settings.copy(
    minusOneItems = settings.minusOneItems + widgetDesktopItem(widgetId, instanceId),
)

internal fun moveDesktopItem(
    settings: InfoOsSettings,
    itemId: String,
    destinationPageId: String,
    destinationIndex: Int,
): InfoOsSettings {
    val item = settings.desktopPages.asSequence()
        .flatMap { it.items.asSequence() }
        .firstOrNull { it.id == itemId } ?: return settings
    val pages = settings.desktopPages.map { page ->
        page.copy(items = page.items.filterNot { it.id == itemId })
    }.toMutableList()
    val destination = pages.indexOfFirst { it.id == destinationPageId }
    if (destination < 0) return settings
    val items = pages[destination].items.toMutableList()
    items.add(destinationIndex.coerceIn(0, items.size), item)
    pages[destination] = pages[destination].copy(items = items)
    return settings.copy(desktopPages = pages)
}

internal fun createDesktopFolder(
    settings: InfoOsSettings,
    firstAppId: String,
    secondAppId: String,
    folderId: String,
    folderName: String,
    pageId: String,
    insertionIndex: Int,
): InfoOsSettings {
    if (firstAppId == secondAppId) return settings
    val appItemIds = setOf("app:$firstAppId", "app:$secondAppId")
    val folder = InfoOsDesktopFolder(
        id = folderId,
        name = folderName,
        appIds = listOf(firstAppId, secondAppId),
    )
    val pages = settings.desktopPages.map { page ->
        page.copy(items = page.items.filterNot { it.id in appItemIds })
    }.toMutableList()
    val destination = pages.indexOfFirst { it.id == pageId }
    if (destination < 0) return settings
    val items = pages[destination].items.toMutableList()
    items.add(insertionIndex.coerceIn(0, items.size), folderDesktopItem(folderId))
    pages[destination] = pages[destination].copy(items = items)
    return settings.copy(
        desktopPages = pages,
        desktopFolders = settings.desktopFolders + folder,
    )
}

internal fun addAppToFolder(
    settings: InfoOsSettings,
    appId: String,
    folderId: String,
): InfoOsSettings = settings.copy(
    desktopPages = settings.desktopPages.map { page ->
        page.copy(items = page.items.filterNot { it.id == "app:$appId" })
    },
    desktopFolders = settings.desktopFolders.map { folder ->
        when {
            folder.id == folderId -> folder.copy(appIds = (folder.appIds + appId).distinct())
            else -> folder.copy(appIds = folder.appIds - appId)
        }
    },
)

internal fun removeAppFromFolder(
    settings: InfoOsSettings,
    appId: String,
    folderId: String,
    destinationPageId: String,
): InfoOsSettings {
    val folder = settings.desktopFolders.firstOrNull { it.id == folderId } ?: return settings
    val updatedFolders = settings.desktopFolders.mapNotNull { candidate ->
        if (candidate.id != folderId) candidate
        else candidate.copy(appIds = candidate.appIds - appId).takeIf { it.appIds.isNotEmpty() }
    }
    var result = settings.copy(desktopFolders = updatedFolders)
    if (folder.appIds.size == 1) {
        result = removeDesktopItem(result, "folder:$folderId")
    }
    return addAppToDesktop(result, appId, destinationPageId)
}

internal fun deleteDesktopFolder(settings: InfoOsSettings, folderId: String): InfoOsSettings {
    val folder = settings.desktopFolders.firstOrNull { it.id == folderId } ?: return settings
    val pageId = settings.desktopPages.firstOrNull { page ->
        page.items.any { it.id == "folder:$folderId" }
    }?.id ?: settings.desktopPages.firstOrNull()?.id ?: DEFAULT_DESKTOP_PAGE_ID
    var result = removeDesktopItem(
        settings.copy(desktopFolders = settings.desktopFolders.filterNot { it.id == folderId }),
        "folder:$folderId",
    )
    folder.appIds.forEach { result = addAppToDesktop(result, it, pageId) }
    return result
}

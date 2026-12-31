package me.rerere.rikkahub.ui.pages.software

import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.repository.memoryId

internal fun Settings.selectedSetMemoryLibrary(): String? =
    assistants.firstOrNull { it.id == assistantId }?.memoryId

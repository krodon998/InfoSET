package me.rerere.rikkahub.data.datastore

import kotlin.uuid.Uuid
import me.rerere.rikkahub.data.ai.*

/** No new layout until the first explicit edit. A shared library is not a shared prompt owner. */
internal fun Settings.contextFor(id: Uuid): ContextConfiguration {
    val scoped = assistantContexts[id.toString()] ?: return contextConfiguration
    val permission = contextConfiguration.withRequiredDefaults().previewSlots().first { it.id == PERMISSION_SLOT }
    return scoped.copy(
        slots = scoped.slots.map { if (it.id == PERMISSION_SLOT) permission else it },
        presets = scoped.presets.map { p -> p.copy(slots = p.slots.filterNot { it.slotId == PERMISSION_SLOT }) },
    )
}

internal fun Settings.promptView(id: Uuid): Settings {
    val owner = assistants.single { it.id == id }
    val modes = modeInjections.filter { it.id in owner.modeInjectionIds }
    val books = lorebooks.filter { it.id in owner.lorebookIds }
    val allowed = (modes.map { it.id } + books.flatMap { it.entries.map { row -> row.id } })
        .mapTo(hashSetOf()) { "prompt-injection:$it" }
    val config = contextFor(id)
    val slots = config.slots.filter {
        (it.scope.assistantId == null || it.scope.assistantId == id.toString()) &&
            (!it.id.startsWith("prompt-injection:") || it.id in allowed)
    }
    val ids = slots.mapTo(hashSetOf()) { it.id }
    val scoped = config.copy(slots = slots, presets = config.presets.map { p ->
        p.copy(slots = p.slots.filter { it.slotId in ids &&
            (it.scopeOverride?.assistantId == null || it.scopeOverride.assistantId == id.toString()) })
    }, history = if (id.toString() in assistantContexts) config.history else emptyList())
    return copy(assistantId = id, contextConfiguration = scoped, modeInjections = modes, lorebooks = books)
}

internal fun Settings.saveContextFor(id: Uuid, next: ContextConfiguration): Settings {
    check(assistants.any { it.id == id })
    val key = id.toString()
    require(next.slots.all { it.scope.assistantId == null || it.scope.assistantId == key })
    // Keep temporarily unlinked mode/lore edits available on reattachment.
    val old = assistantContexts[key]
    val hidden = if (old == null) emptyList() else {
        val visible = promptView(id).contextConfiguration.slots.mapTo(hashSetOf()) { it.id }
        old.slots.filter { it.id !in visible && it.id.startsWith("prompt-injection:") }
    }
    return copy(assistantContexts = assistantContexts + (key to next.copy(slots =
        (next.slots + hidden).distinctBy { it.id })))
}

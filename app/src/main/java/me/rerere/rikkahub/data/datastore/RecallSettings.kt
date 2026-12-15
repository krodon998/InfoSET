package me.rerere.rikkahub.data.datastore

import kotlin.uuid.Uuid
import me.rerere.rikkahub.data.model.RecallPolicy

internal fun Settings.editRecallPolicy(id: Uuid, edit: (RecallPolicy) -> RecallPolicy): Settings {
    val index = assistants.indexOfFirst { it.id == id }
    require(index >= 0) { "Assistant no longer exists" }
    val live = assistants[index]
    return copy(assistants = assistants.toMutableList().apply {
        set(index, live.copy(recallPolicy = edit(live.recallPolicy)))
    })
}

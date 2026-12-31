package me.rerere.rikkahub.data.repository

import kotlinx.coroutines.flow.first
import kotlin.uuid.Uuid
import me.rerere.rikkahub.data.model.narrationWindow
import me.rerere.rikkahub.data.datastore.SettingsStore

internal class WindowTimelineVisibility(
    private val settings: SettingsStore,
    private val conversations: ConversationRepository,
) {
    suspend fun change(owner: Uuid, ids: Set<Uuid>, hidden: Boolean): Int {
        require(ids.isNotEmpty())
        val windows = conversations.getConversationsOfAssistant(owner).first()
        if (hidden) require(windows.narrationWindow(owner) !in ids) { "主时间线不能隐藏" }
        val owned = windows.mapTo(hashSetOf()) { it.id }
        require(owned.containsAll(ids)) { "One or more selected windows are unavailable" }
        val selected = ids.mapTo(hashSetOf()) { it.toString() }
        var changed = 0
        settings.update { live ->
            val previous = live.timelineHiddenWindows[owner.toString()].orEmpty()
            val next = if (hidden) previous + selected else previous - selected
            changed = kotlin.math.abs(next.size - previous.size)
            val byOwner = if (next.isEmpty()) live.timelineHiddenWindows - owner.toString()
                else live.timelineHiddenWindows + (owner.toString() to next)
            live.copy(timelineHiddenWindows = byOwner)
        }
        return changed
    }
}

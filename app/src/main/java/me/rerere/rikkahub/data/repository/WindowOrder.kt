package me.rerere.rikkahub.data.repository

import kotlinx.coroutines.flow.first
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.narrationWindow
import kotlin.uuid.Uuid

/** New windows keep their relative order, below the manually sorted rows of their pin group. */
internal fun orderedWindows(windows: List<Conversation>, saved: List<String>): List<Conversation> {
    if (saved.isEmpty()) return windows
    val rank = saved.withIndex().associate { it.value to it.index }
    return windows.sortedWith(
        compareByDescending<Conversation> { it.isPinned }
            .thenBy { rank[it.id.toString()] ?: Int.MAX_VALUE }
    )
}

/** Only move slots in the visible pin group. Other folders keep their positions. */
internal fun movedWindowOrder(all: List<String>, band: List<String>, id: String, position: Int): List<String> {
    require(position in 1..band.size && id in band)
    val members = band.toSet()
    require(members.size == band.size && all.filter { it in members } == band) { "Window list changed" }
    val moved = band.toMutableList()
    moved.remove(id)
    moved.add(position - 1, id)
    val next = moved.iterator()
    return all.map { if (it in members) next.next() else it }
}

internal class WindowOrder(
    private val settings: SettingsStore,
    private val conversations: ConversationRepository,
) {
    suspend fun move(owner: Uuid, window: Uuid, position: Int, visibleBand: List<String>? = null): Int {
        val windows = conversations.getConversationsOfAssistant(owner).first()
        val primary = windows.narrationWindow(owner)
        val source = windows.filterNot { it.id == primary || it.config?.branchJoin != null }
        val target = requireNotNull(source.find { it.id == window })
        val key = owner.toString()
        settings.update { live ->
            val rows = orderedWindows(source, live.windowOrder[key].orEmpty())
            val band = rows.filter { it.isPinned == target.isPinned }.map { it.id.toString() }
            val visible = visibleBand ?: band
            val ids = band.toSet()
            require(visible.all { it in ids })
            val result = movedWindowOrder(rows.map { it.id.toString() }, visible, window.toString(), position)
            live.copy(windowOrder = live.windowOrder + (key to result))
        }
        return position
    }
}

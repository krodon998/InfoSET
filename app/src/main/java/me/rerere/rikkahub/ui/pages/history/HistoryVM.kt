package me.rerere.rikkahub.ui.pages.history

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.getCurrentAssistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.service.ChatService
import kotlin.uuid.Uuid

private const val TAG = "HistoryVM"

class HistoryVM(
    private val conversationRepo: ConversationRepository,
    private val settingsStore: SettingsStore,
    private val chatService: ChatService,
) : ViewModel() {
    val assistant = settingsStore.settingsFlow
        .map { it.getCurrentAssistant() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val conversations = assistant.flatMapLatest { assistant ->
        conversationRepo.getConversationsOfAssistant(assistant?.id ?: Uuid.random())
    }.catch {
        Log.e(TAG, "Error: ${it.message}")
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    suspend fun setTimelineHidden(owner: Uuid, ids: Set<Uuid>, hidden: Boolean) =
        me.rerere.rikkahub.data.repository.WindowTimelineVisibility(
            settingsStore,
            conversationRepo
        ).change(owner, ids, hidden)

    suspend fun moveWindow(owner: Uuid, id: Uuid, position: Int, band: List<String>) =
        me.rerere.rikkahub.data.repository.WindowOrder(settingsStore, conversationRepo).move(owner, id, position, band)

    fun deleteConversations(conversationIds: Collection<Uuid>) {
        val owner = assistant.value?.id ?: return
        viewModelScope.launch {
            chatService.deleteSelectedWindows(owner, conversationIds.distinct(), java.util.UUID.randomUUID(), "UI")
        }
    }

    fun deleteAllConversations() {
        val assistant = assistant.value ?: return
        viewModelScope.launch {
            chatService.deleteConversationsOfAssistant(assistant.id)
        }
    }

    fun togglePinStatus(conversationId: Uuid) {
        viewModelScope.launch {
            chatService.toggleConversationPinned(conversationId)
        }
    }

    fun renameConversation(conversationId: Uuid, title: String) {
        val normalized = title.trim()
        if (normalized.isEmpty()) return
        viewModelScope.launch {
            chatService.updateTitle(conversationId, normalized)
        }
    }

    fun getPinnedConversations(): Flow<List<Conversation>> =
        conversationRepo.getPinnedConversations()
}

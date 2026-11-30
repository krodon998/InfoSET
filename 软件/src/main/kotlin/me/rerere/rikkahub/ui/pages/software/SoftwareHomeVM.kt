package me.rerere.rikkahub.ui.pages.software

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.repository.DynamicPostRepository
import me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID

class SoftwareHomeVM(
    private val posts: DynamicPostRepository,
    private val state: SavedStateHandle,
) : ViewModel() {
    val timeline = posts.observePublishedRows()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val draft = state.getStateFlow("draft", "")
    var publishing by mutableStateOf(false)
        private set
    var publishFailed by mutableStateOf(false)
        private set

    fun edit(text: String) {
        if (publishing) return
        state["draft"] = text
        publishFailed = false
    }

    fun publish(authorLabel: String) {
        val text = draft.value.trim()
        if (publishing || text.isEmpty()) return
        publishing = true
        publishFailed = false
        viewModelScope.launch {
            try {
                posts.publishNow(INFOSET_USER_ACTOR_ID, authorLabel, body = text)
                state["draft"] = ""
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                publishFailed = true
            } finally {
                publishing = false
            }
        }
    }
}

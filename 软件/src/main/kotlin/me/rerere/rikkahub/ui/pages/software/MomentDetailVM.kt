package me.rerere.rikkahub.ui.pages.software

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.db.entity.DynamicPostEntity
import me.rerere.rikkahub.data.db.entity.DynamicPostInteractionEntity
import me.rerere.rikkahub.data.db.entity.DynamicPostInteractionTypes
import me.rerere.rikkahub.data.repository.DynamicPostRepository
import me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID

data class CommentLine(val row: DynamicPostInteractionEntity, val parent: DynamicPostInteractionEntity?)

private fun commentLines(rows: List<DynamicPostInteractionEntity>): List<CommentLine> {
    val comments = rows.filter {
        it.type == DynamicPostInteractionTypes.COMMENT || it.type == DynamicPostInteractionTypes.REPLY
    }.sortedWith(compareBy({ it.createdAt }, { it.id }))
    val byId = comments.associateBy { it.id }
    val children = comments.groupBy { it.parentInteractionId }
    val pending = ArrayDeque(comments.filter { it.parentInteractionId == null || !byId.containsKey(it.parentInteractionId) }.asReversed())
    return buildList {
        while (pending.isNotEmpty()) {
            val row = pending.removeLast()
            add(CommentLine(row, row.parentInteractionId?.let(byId::get)))
            children[row.id]?.asReversed()?.let(pending::addAll)
        }
    }
}

sealed interface MomentState {
    data object Loading : MomentState
    data object Unavailable : MomentState
    data class Open(val post: DynamicPostEntity, val comments: List<CommentLine>, val objects: List<me.rerere.rikkahub.data.db.entity.DynamicPostObjectEntity>) : MomentState
}

class MomentDetailVM(
    private val postId: String,
    private val posts: DynamicPostRepository,
    private val saved: SavedStateHandle,
) : ViewModel() {
    val detail = posts.observePublishedDiscussion(postId).map { record ->
        if (record == null) MomentState.Unavailable else MomentState.Open(record.post, commentLines(record.interactions), record.objects)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MomentState.Loading)
    val text = saved.getStateFlow("text", "")
    val target = saved.getStateFlow<String?>("target", null)
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf(false)
        private set
    var sentId by mutableStateOf<String?>(null)
        private set

    fun edit(value: String) {
        if (!busy) { saved["text"] = value; error = false }
    }

    fun choose(id: String?) {
        if (!busy) { saved["target"] = id; error = false }
    }

    fun acknowledged() { sentId = null }

    fun send(label: String) {
        val body = text.value.trim()
        if (busy || body.isEmpty() || detail.value !is MomentState.Open) return
        val parent = target.value
        busy = true
        error = false
        viewModelScope.launch {
            try {
                val posted = if (parent == null) {
                    posts.addComment(postId, INFOSET_USER_ACTOR_ID, label, body)
                } else {
                    posts.reply(postId, parent, INFOSET_USER_ACTOR_ID, label, body)
                }
                saved["text"] = ""
                saved.set<String?>("target", null)
                sentId = posted.id
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = true
            } finally {
                busy = false
            }
        }
    }
}

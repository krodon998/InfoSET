package me.rerere.rikkahub.ui.pages.software

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.SharingStarted
import me.rerere.rikkahub.data.db.entity.DynamicPostObjectEntity
import kotlinx.coroutines.flow.combine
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
    data object Deleted : MomentState
    data object Unrestored : MomentState
    data object Restricted : MomentState
    data object Unavailable : MomentState
    data class Open(
        val post: DynamicPostEntity,
        val comments: List<CommentLine>,
        val objects: List<DynamicPostObjectEntity>,
        val reaction: String?,
        val reactionCount: Int,
        val favorite: Boolean,
    ) : MomentState
}

class MomentDetailVM(
    private val postId: String,
    private val posts: DynamicPostRepository,
    private val saved: SavedStateHandle,
) : ViewModel() {
    suspend fun videoFile(memberId: String, files: me.rerere.rikkahub.data.files.FilesManager) =
        posts.publishedVideo(postId, memberId, files)

    val detail = combine(
        posts.observePublishedDiscussion(postId),
        posts.observeChatMoment(postId),
    ) { record, availability ->
        if (record == null) {
            return@combine when (availability.state) {
                "DELETED" -> MomentState.Deleted
                "UNAVAILABLE" -> MomentState.Unrestored
                "RESTRICTED" -> MomentState.Restricted
                else -> MomentState.Unavailable
            }
        }
        val reactions = record.interactions.filter { it.type == DynamicPostInteractionTypes.REACTION }
        MomentState.Open(
            post = record.post, comments = commentLines(record.interactions), objects = record.objects,
            reaction = reactions.firstOrNull { it.actorId == INFOSET_USER_ACTOR_ID }?.value,
            reactionCount = reactions.size,
            favorite = record.interactions.any { it.actorId == INFOSET_USER_ACTOR_ID && it.type == DynamicPostInteractionTypes.FAVORITE },
        )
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

    var changing by mutableStateOf(false)
        private set
    var interactionFailed by mutableStateOf(false)
        private set

    fun react(label: String, value: String) = changeInteraction {
        posts.setReaction(postId, INFOSET_USER_ACTOR_ID, label, value, toggleIfCurrent = true)
    }

    fun favorite(label: String) = changeInteraction {
        posts.setFavorite(postId, INFOSET_USER_ACTOR_ID, label, enabled = true, toggleIfCurrent = true)
    }

    fun deleteComment(id: String) = changeInteraction {
        posts.deleteComment(id, INFOSET_USER_ACTOR_ID)
    }

    private fun changeInteraction(write: suspend () -> Unit) {
        if (changing || detail.value !is MomentState.Open) return
        changing = true
        interactionFailed = false
        viewModelScope.launch {
            try {
                write()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                interactionFailed = true
            } finally {
                changing = false
            }
        }
    }

    var leftPublished by mutableStateOf(false)
        private set

    fun editPublishedBody(body: String, onSaved: () -> Unit) = changeInteraction {
        posts.editPublishedBody(postId, INFOSET_USER_ACTOR_ID, body)
        onSaved()
    }

    fun removePublished(permanently: Boolean) = changeInteraction {
        val current = detail.value as? MomentState.Open ?: return@changeInteraction
        if (current.post.authorId != INFOSET_USER_ACTOR_ID) return@changeInteraction
        if (permanently) posts.deletePost(postId, INFOSET_USER_ACTOR_ID)
        else posts.archive(postId, INFOSET_USER_ACTOR_ID)
        leftPublished = true
    }

    fun handledRemoval() { leftPublished = false }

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

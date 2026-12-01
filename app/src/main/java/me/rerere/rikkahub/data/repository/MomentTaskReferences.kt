package me.rerere.rikkahub.data.repository

import kotlinx.coroutines.flow.combine
import me.rerere.rikkahub.data.db.AppDatabase

class MomentTaskReferences(
    private val db: AppDatabase,
    private val references: ObjectReferenceRepository,
    private val posts: DynamicPostRepository,
) {
    private fun ref(id: String) = ObjectRef(InfoSetObjectTypes.TODO_APP, InfoSetObjectTypes.TASK, id)
    private fun changes() = db.invalidationTracker.createFlow("todo_task", "object_source_state")

    fun choices() = db.taskDao().referenceChoices(INFOSET_USER_ACTOR_ID)

    suspend fun member(id: String): DynamicPostObjectDraft {
        check(references.resolve(ref(id), INFOSET_USER_ACTOR_ID).availability == ObjectAvailability.AVAILABLE)
        return DynamicPostObjectDraft("TASK", id)
    }

    fun observe(postId: String, id: String) = combine(posts.observePublishedDiscussion(postId), changes()) { post, _ ->
        if (post != null && post.post.authorId == INFOSET_USER_ACTOR_ID &&
            post.post.sourceKind == DYNAMIC_POST_SOURCE_NATIVE && post.objects.any { it.kind == "TASK" && it.ref == id }) {
            references.resolve(ref(id), INFOSET_USER_ACTOR_ID)
        } else ObjectResolution(ref(id), ObjectAvailability.RESTRICTED, "暂不可访问")
    }
}

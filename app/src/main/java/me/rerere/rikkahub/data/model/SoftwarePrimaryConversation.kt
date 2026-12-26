package me.rerere.rikkahub.data.model

import java.util.UUID
import kotlin.uuid.Uuid

/** Stable writable host for software-mode Narration. Imported/ordinary source windows only project into its timeline. */
fun softwarePrimaryConversationId(owner: Uuid): Uuid = Uuid.parse(
    UUID.nameUUIDFromBytes(
        "infoset:software-primary:$owner".toByteArray(Charsets.UTF_8)
    ).toString()
)

/** The pinned entry is a role. Follow only persisted joins in this assistant's own windows. */
internal fun narrationMain(owner: Uuid, trusted: Uuid?, owned: List<BranchMetadata>): Uuid {
    val root = softwarePrimaryConversationId(owner)
    return trusted?.let { writableBranch(it, owned) } ?: writableBranch(root, owned) ?: root
}

internal fun List<Conversation>.narrationWindow(owner: Uuid, trusted: Uuid? = null): Uuid =
    narrationMain(owner, trusted, filter { it.assistantId == owner }.map {
        BranchMetadata(it.id, it.title, it.config?.forkOrigin, it.config?.branchJoin)
    })


/** Separate durable activity host; never a narration branch or a second human conversation. */
internal fun activityConversationId(owner: Uuid): Uuid = Uuid.parse(
    UUID.nameUUIDFromBytes("infoset:activity-window:$owner".toByteArray(Charsets.UTF_8)).toString()
)

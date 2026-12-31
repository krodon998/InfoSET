@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package me.rerere.ai.ui

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNames
import kotlinx.serialization.json.JsonObject
import me.rerere.ai.core.MessageRole
import kotlin.uuid.Uuid

@Serializable
sealed class UIMessageAnnotation {
    /**
     * Immutable source coordinates for a message projected into InfoSET's Conversation Archive.
     *
     * Imported text continues to live in the ordinary [UIMessage] parts. This annotation keeps the
     * source graph and its time precision beside that text so Archive Browser can return to the
     * original window/node without inventing a second message store.
     */
    @Serializable
    @SerialName("archive_origin")
    data class ArchiveOrigin(
        val source: String,
        val sourceConversationId: String,
        val sourceConversationTitle: String? = null,
        val sourceNodeId: String,
        val sourceMessageId: String,
        val sourceParentNodeId: String? = null,
        val sourceChildNodeIds: List<String> = emptyList(),
        val sourceBranchIds: List<String> = emptyList(),
        val selectedBranch: Boolean = false,
        val sourceOrder: Long,
        val sourceTime: String? = null,
        val sourceTimeEpochMillis: Long? = null,
        val sourceTimePrecision: ArchiveTimePrecision = ArchiveTimePrecision.UNKNOWN,
        val sourceUpdateTime: String? = null,
        val model: String? = null,
        val frontend: String,
        val metadata: JsonObject? = null,
    ) : UIMessageAnnotation()

    @Serializable
    @SerialName("url_citation")
    data class UrlCitation(
        val title: String,
        val url: String
    ) : UIMessageAnnotation()

    /**
     * Stable reply target kept separately from the user's text.
     *
     * [previewSnapshot] is deliberately persisted so the reply remains understandable when the
     * target is outside the current branch, omitted from an import, or deleted later.
     */
    @Serializable
    @SerialName("message_lifecycle")
    data class MessageLifecycle(
        val state: MessageLifecycleState,
        val hiddenByArchiveBatch: String? = null,
    ) : UIMessageAnnotation()

    /**
     * A direct display correction keeps the original provider-history parts here.
     * The visible message keeps its stable messageId/createdAt while future model requests can replay what the model actually saw.
     */
    @Serializable
    @SerialName("message_revision")
    data class MessageRevision(
        val originalParts: List<UIMessagePart>,
        val previousDisplayParts: List<List<UIMessagePart>> = emptyList(),
        val revisedAtEpochMillis: Long,
    ) : UIMessageAnnotation()

    /** Reference only. Deleting or restricting the source must also remove its chat preview. */
    @Serializable
    @SerialName("moment_reference")
    data class MomentReference(val postId: String) : UIMessageAnnotation()

    /** Local mailbox reference, never a persisted copy of a letter body. */
    @Serializable
    @SerialName("letter_reference")
    data class LetterReference(val letterId: String) : UIMessageAnnotation()

    /** Only source coordinates: never a second copy of a book or diary. */
    @Serializable
    @SerialName("chat_object_reference")
    data class ChatObjectReference(
        val kind: String,
        val objectId: String,
        val documentVersion: Int? = null,
    ) : UIMessageAnnotation()

    @Serializable
    @SerialName("reply_reference")
    data class ReplyReference(
        @SerialName("message_id")
        @JsonNames("targetMessageId")
        val targetMessageId: Uuid,
        val targetPartId: Uuid? = null,
        // Compatibility locator for archives created before stable part IDs.
        val targetPartIndex: Int? = null,
        val targetSegmentIndex: Int? = null,
        val scope: ReplyScope? = null,
        val targetRole: MessageRole,
        val speakerSnapshot: String,
        @SerialName("excerpt")
        @JsonNames("previewSnapshot")
        val previewSnapshot: String,
    ) : UIMessageAnnotation() {
        val effectiveScope: ReplyScope
            get() = scope ?: if (targetPartIndex != null || targetPartId != null || targetSegmentIndex != null) {
                ReplyScope.SELECTION
            } else {
                ReplyScope.WHOLE
            }
    }
}

@Serializable
enum class ArchiveTimePrecision {
    @SerialName("exact")
    EXACT,

    @SerialName("window_anchor")
    WINDOW_ANCHOR,

    @SerialName("range")
    RANGE,

    @SerialName("date")
    DATE,

    @SerialName("unknown")
    UNKNOWN,
}

@Serializable
enum class ReplyScope {
    @SerialName("whole")
    WHOLE,

    @SerialName("selection")
    SELECTION,
}


@Serializable
enum class MessageLifecycleState {
    @SerialName("hidden")
    HIDDEN,

    @SerialName("deleted")
    DELETED,
}

package me.rerere.rikkahub.data.repository

import me.rerere.ai.ui.UIMessageAnnotation.ChatObjectReference

/** Never let a generic annotation select an arbitrary object class or grant access. */
internal fun ChatObjectReference.sourceRefOrNull(): ObjectRef? {
    if (objectId.isBlank() || objectId.length > 512) return null
    return when (kind) {
        "reading_item" -> if ((documentVersion ?: 0) > 0) readingItemRef(objectId) else null
        "shared_diary" -> if (documentVersion == null && runCatching {
            java.util.UUID.fromString(objectId).toString() == objectId
        }.getOrDefault(false)) ObjectRef("infoset.diary", "segment", objectId) else null
        else -> null
    }
}

internal suspend fun resolveChatObjectShare(
    share: ChatObjectReference,
    objects: ObjectReferenceRepository,
    books: ReadingRepository,
    actorId: String,
): ObjectResolution? {
    val ref = share.sourceRefOrNull() ?: return null
    if (share.kind == "reading_item" &&
        !books.canShareReference(share.objectId, share.documentVersion!!, actorId)) return null
    // The diary resolver denies ALL private pages, even with a temporary disclosure grant.
    // Only use source availability and title. Never return diary/reading body to the caller.
    return objects.resolve(ref, actorId).takeIf { it.availability == ObjectAvailability.AVAILABLE }
        ?.copy(summary = null)
}

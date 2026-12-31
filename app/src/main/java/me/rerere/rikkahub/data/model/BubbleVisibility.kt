package me.rerere.rikkahub.data.model

/** Segment actions are only display metadata. A stale gesture must never broaden to a whole turn. */
internal fun updateBubbleVisibility(
    current: Set<String>,
    messageId: String,
    segmentKey: String,
    hide: Boolean,
    streamingTarget: Boolean,
): Set<String> {
    if (streamingTarget) return current
    if (segmentKey.isEmpty()) return if (hide) current else emptySet()
    if (!segmentKey.startsWith("$messageId/")) return current
    return if (hide) current + segmentKey else current - segmentKey
}

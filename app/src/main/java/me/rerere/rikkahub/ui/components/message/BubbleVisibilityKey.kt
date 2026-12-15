package me.rerere.rikkahub.ui.components.message

import me.rerere.ai.ui.DerivedMessageSegment
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.partIdAt

/** Use the same identity before and after save. Old clients used the index until the
 * repository persisted a part id. Keep those markers addressable for in-place restore. */
internal fun DerivedMessageSegment.visibilityKey(message: UIMessage): String {
    val suffix = "/${sourceRange.first}/${sourceRange.last}/${text.hashCode()}"
    val stable = "${message.id}/${message.partIdAt(sourcePartIndex)}$suffix"
    if (message.hiddenSegments.isEmpty() || stable in message.hiddenSegments) return stable
    val legacy = "${message.id}/$sourcePartIndex$suffix"
    return if (legacy in message.hiddenSegments) legacy else stable
}

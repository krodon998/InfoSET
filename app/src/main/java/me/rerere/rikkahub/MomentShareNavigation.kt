package me.rerere.rikkahub

import androidx.navigation3.runtime.NavKey

/**
 * 此刻 shares always target the user's existing main timeline. Remove the source from the
 * actual stacks too, since predictive back draws the home entries under the chat axis.
 * A non-primary chat must go through SetChatStart's normal owner check.
 */
internal fun focusMomentChat(
    home: MutableList<NavKey>,
    origin: MutableList<NavKey>,
    chat: MutableList<NavKey>,
    primaryId: String?,
) {
    fun MutableList<NavKey>.leaveMoments() {
        while (lastOrNull() is Screen.SoftwareMoment || lastOrNull() == Screen.SetMoments) {
            removeAt(lastIndex)
        }
    }
    home.leaveMoments()
    if (origin !== home && origin !== chat) origin.leaveMoments()
    while (chat.size > 2) chat.removeAt(chat.lastIndex)
    val root = chat.getOrNull(1)
    if (root == null) {
        chat.add(Screen.SetChatStart)
    } else if (root is Screen.Chat && root.unifiedTimeline && root.id == primaryId &&
        root.branchOffset == null && root.nodeId == null && root.messageId == null &&
        root.partId == null && root.text == null && root.files.isEmpty()
    ) {
        // Keep the same key and ViewModel, including its current draft and attachments.
        return
    } else if (root != Screen.SetChatStart) {
        chat[1] = Screen.SetChatStart
    }
}

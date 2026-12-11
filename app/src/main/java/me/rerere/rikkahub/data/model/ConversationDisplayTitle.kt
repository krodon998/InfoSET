package me.rerere.rikkahub.data.model

private const val DEFAULT_CONVERSATION_DISPLAY_TITLE = "助手"

/**
 * Resolves the user-visible title without mutating the persisted conversation title.
 *
 * Blank titles therefore follow assistant renames immediately, while explicit user titles remain
 * stable. Main timeline/window surfaces and the external floating chat use this same rule.
 */
fun conversationDisplayTitle(
    title: String,
    assistantName: String?,
): String = when {
    title.isNotBlank() -> title
    !assistantName.isNullOrBlank() -> assistantName
    else -> DEFAULT_CONVERSATION_DISPLAY_TITLE
}

package me.rerere.rikkahub.ui.components.richtext

internal fun String.needsTextFold(): Boolean = length > 480 || lineSequence().drop(10).any()

internal fun String.foldPreview(): String {
    val head = take(180).lineSequence().take(4).joinToString("\n").trimEnd()
    return (if (head.lastOrNull()?.isHighSurrogate() == true) head.dropLast(1) else head) + "…"
}

/** A fenced listing has its own expand action, even when it only contains a few lines. */
internal fun foldListing(code: String, language: String, numbered: Boolean, fullText: Boolean): Boolean {
    if (fullText || code.isBlank()) return false
    if (language.equals("mermaid", ignoreCase = true)) return code.needsTextFold()
    return numbered || language.isBlank() || language.equals("text", true) ||
        language.equals("json", true) || code.needsTextFold()
}

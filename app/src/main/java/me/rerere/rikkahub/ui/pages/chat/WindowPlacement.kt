package me.rerere.rikkahub.ui.pages.chat

/** Positions refer to the original visible slots, even after the preview has moved. */
internal fun <T> previewWindowOrder(items: List<T>, from: Int, to: Int): List<T> {
    if (from == to || from !in items.indices || to !in items.indices) return items
    return items.toMutableList().apply { add(to, removeAt(from)) }
}

internal fun visibleWindowSlot(index: Int, total: Int, visible: Int): Int? {
    if (visible <= 0 || total < visible) return null
    return (index - (total - visible)).takeIf { it in 0 until visible }
}

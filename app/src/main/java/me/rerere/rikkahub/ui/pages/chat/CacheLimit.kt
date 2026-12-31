package me.rerere.rikkahub.ui.pages.chat

// A pasted value must never turn into a different, valid budget by truncation or rounding.
internal fun cacheLimitMicros(text: String): Long? {
    if (text.length !in 1..10 || text.any { it !in '0'..'9' && it != '.' }) return null
    val dollars = text.toBigDecimalOrNull() ?: return null
    if (dollars.scale() > 6) return null
    return dollars.movePointRight(6).toLong().takeIf { it in 1L..1_000_000L }
}

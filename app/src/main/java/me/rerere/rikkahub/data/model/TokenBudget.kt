package me.rerere.rikkahub.data.model

/** The editor is in thousands by default, explicit tokens and M units round-trip exactly. */
internal fun parseContextBudget(value: String): Int? {
    val text = value.trim().lowercase().replace(",", "")
    val unit = listOf("million", "tokens", "token", "k", "m", "万").firstOrNull { text.endsWith(it) }.orEmpty()
    val digits = text.removeSuffix(unit).trim()
    if (!Regex("[0-9]{1,9}(?:[.][0-9]{1,6})?").matches(digits)) return null
    val scale = when (unit) {
        "million", "m" -> 1_000_000
        "万" -> 10_000
        "token", "tokens" -> 1
        "" -> if (digits.toDouble() >= 1000) 1 else 1000
        else -> 1000
    }
    return runCatching { digits.toBigDecimal().multiply(scale.toBigDecimal()).intValueExact() }
        .getOrNull()?.takeIf { it in 1_000..16_000_000 }
}

internal fun Int.budgetText() = if (this % 1000 == 0) "${this / 1000}K" else "$this tokens"

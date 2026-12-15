package me.rerere.rikkahub.ui.pages.reading

import androidx.compose.ui.graphics.Color

private val mist =
    listOf(
        Color(0xFFD3E5F5),
        Color(0xFFE8DFF4),
        Color(0xFFD5E9E2),
        Color(0xFFF2E5CE),
        Color(0xFFDBE1F8),
        Color(0xFFF1DFDD),
        Color(0xFFD8EBF0),
        Color(0xFFDEE1D4),
    )
private val lake =
    listOf(
        Color(0xFF31639A),
        Color(0xFF745892),
        Color(0xFF205F63),
        Color(0xFF96613C),
        Color(0xFF43498C),
        Color(0xFF975761),
        Color(0xFF28677B),
        Color(0xFF505D38),
    )

internal class VolumeStock(id: String, series: String?) {
    private val index = (((series ?: id).hashCode() - 1) and Int.MAX_VALUE) % mist.size
    val paper = mist[index]
    val dye = lake[index]
    val phase = (id.hashCode() * 0x45d9f3b).ushr(8) % 263 * .024f
    val scene = ((id.hashCode() - 1) and Int.MAX_VALUE) % 8
}

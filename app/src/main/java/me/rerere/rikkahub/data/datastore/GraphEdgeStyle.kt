package me.rerere.rikkahub.data.datastore

import kotlinx.serialization.Serializable

@Serializable
data class GraphEdgeStyle(val weight: Float = 0.5f, val pinned: Boolean = false) {
    init { require(weight in 0f..1f) }
}

fun graphEdgeKey(source: String, target: String): String {
    val (a, b) = if (source < target) source to target else target to source
    return "${a.length}:$a${b.length}:$b"
}

internal fun Settings.withGraphEdgeStyle(library: String, key: String, style: GraphEdgeStyle?): Settings {
    val edges = graphEdgeStyles[library].orEmpty()
    val changed = if (style == null || style == GraphEdgeStyle()) edges - key else edges + (key to style)
    return copy(graphEdgeStyles = if (changed.isEmpty()) graphEdgeStyles - library else graphEdgeStyles + (library to changed))
}

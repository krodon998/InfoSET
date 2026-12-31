package me.rerere.rikkahub.data.memory.universe

internal data class UndoImpact(
    val galaxyNames: List<String>,
    val affectedAtomCount: Int,
)

internal sealed interface UndoPreviewResult {
    val changeId: String
    val impact: UndoImpact

    data class Direct(
        override val changeId: String,
        override val impact: UndoImpact,
    ) : UndoPreviewResult

    data class CascadeRequired(
        override val changeId: String,
        override val impact: UndoImpact,
        val laterChangeIds: List<String>,
    ) : UndoPreviewResult

    data class Unavailable(
        override val changeId: String,
        override val impact: UndoImpact,
        val reason: String,
    ) : UndoPreviewResult
}

package me.rerere.rikkahub.ui.pages.software.universe

data class LabelRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    fun intersects(other: LabelRect): Boolean =
        left < other.right &&
            right > other.left &&
            top < other.bottom &&
            bottom > other.top

    fun inside(bounds: LabelRect): Boolean =
        left >= bounds.left &&
            top >= bounds.top &&
            right <= bounds.right &&
            bottom <= bounds.bottom
}

data class LabelCandidate(
    val id: String,
    val anchorX: Float,
    val anchorY: Float,
    val width: Float,
    val height: Float,
    val priority: Int = 0,
)

data class PositionedLabel(
    val id: String,
    val rect: LabelRect,
    val anchorX: Float,
    val anchorY: Float,
)

// Clear the central 14 dp name exclusion zone before trying diagonal placements.
internal const val ATLAS_LABEL_GAP_DP = 18f

object LabelLayout {
    fun layout(
        candidates: List<LabelCandidate>,
        bounds: LabelRect,
        blocked: List<LabelRect>,
        gap: Float,
        maxLeaderDistance: Float = Float.POSITIVE_INFINITY,
    ): List<PositionedLabel> {
        val placed = ArrayList<PositionedLabel>(candidates.size)
        candidates
            .sortedWith(compareByDescending<LabelCandidate> { it.priority }.thenBy { it.id })
            .forEach { candidate ->
                val halfWidth = candidate.width / 2f
                val halfHeight = candidate.height / 2f
                val outer = if (maxLeaderDistance.isFinite()) maxLeaderDistance else candidate.width + gap
                val offsets =
                    arrayOf(
                        (halfWidth + gap) to -(halfHeight + gap),
                        (halfWidth + gap) to (halfHeight + gap),
                        -(halfWidth + gap) to -(halfHeight + gap),
                        -(halfWidth + gap) to (halfHeight + gap),
                        0f to -(candidate.height + gap),
                        0f to (candidate.height + gap),
                        (candidate.width + gap) to 0f,
                        -(candidate.width + gap) to 0f,
                        0f to -outer,
                        0f to outer,
                        -outer to 0f,
                        outer to 0f,
                    )
                var result: PositionedLabel? = null
                offsets.forEach offsetLoop@{ (offsetX, offsetY) ->
                    if (result != null) return@offsetLoop
                    val leaderDistance =
                        kotlin.math.sqrt(offsetX * offsetX + offsetY * offsetY)
                    if (leaderDistance > maxLeaderDistance) return@offsetLoop
                    val centerX = candidate.anchorX + offsetX
                    val centerY = candidate.anchorY + offsetY
                    val rect =
                        LabelRect(
                            left = centerX - halfWidth,
                            top = centerY - halfHeight,
                            right = centerX + halfWidth,
                            bottom = centerY + halfHeight,
                        )
                    if (!rect.inside(bounds)) return@offsetLoop
                    if (blocked.any(rect::intersects)) return@offsetLoop
                    if (placed.any { rect.intersects(it.rect) }) return@offsetLoop
                    result =
                        PositionedLabel(
                            id = candidate.id,
                            rect = rect,
                            anchorX = candidate.anchorX,
                            anchorY = candidate.anchorY,
                        )
                }
                result?.let(placed::add)
            }
        return placed
    }

    fun labelsVisible(
        moving: Boolean,
        idleForMs: Long,
    ): Boolean = !moving && idleForMs >= IDLE_LAYOUT_DELAY_MS

    const val IDLE_LAYOUT_DELAY_MS = 150L
}

data class OverviewLabelPresentation(
    val showLeaderLines: Boolean,
    val showMeta: Boolean,
)

fun overviewLabelPresentation(fontScale: Float): OverviewLabelPresentation {
    val compact = fontScale <= 1.3f
    return OverviewLabelPresentation(
        showLeaderLines = compact,
        showMeta = compact,
    )
}

package me.rerere.rikkahub.ui.pages.software.universe

import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.sqrt

internal enum class StarShape {
    ROUND,
    STAMP,
}

internal enum class StarLifecycleVisual {
    ACTIVE,
    COOLING,
    DORMANT,
    WHITE_DWARF,
}

internal data class StarAppearance(
    val size: Float,
    val brightness: Float,
    val warmth: Float,
    val sharpness: Float,
    val glowRatio: Float,
    val shape: StarShape,
    val pinnedBorder: Boolean,
    val whiteDwarf: Boolean,
    val accretionDisk: Boolean,
    val accretionThickness: Float,
    val lifecycle: StarLifecycleVisual,
    val explanationFacts: List<String>,
)

/**
 * P9 appearance mapping. Deliberately has no activation input: activation is not a visual fact.
 */
internal fun starAppearance(
    atom: MemoryAtom,
    recallCount30d: Int,
    sourceEdgeCount: Int,
    incomingRelationCount: Int,
    nowMillis: Long,
): StarAppearance {
    val importance = (atom.importance ?: 0.5).coerceIn(0.0, 1.0)
    val confidence = (atom.confidence ?: 1.0).coerceIn(0.0, 1.0)
    val lastUse =
        listOfNotNull(atom.lastRecalledAt, atom.lastSurfacedAt)
            .maxOrNull()
            ?: atom.createdAt
    val deltaDays =
        ((nowMillis - lastUse).coerceAtLeast(0L)).toDouble() / DAY_MILLIS.toDouble()
    val recentRecallTerm =
        min(
            1.0,
            log2(1.0 + recallCount30d.coerceAtLeast(0).toDouble()) / 4.0,
        )
    val warmth =
        (
            0.6 * exp(-deltaDays / 14.0) +
                0.4 * recentRecallTerm
            ).coerceIn(0.0, 1.0)

    val lowConfidence = confidence < 0.4
    val whiteDwarf =
        (atom.pinned || importance >= 0.7) &&
            atom.state in setOf(MemoryAtomState.COOLING, MemoryAtomState.DORMANT)
    val lifecycle =
        when {
            whiteDwarf -> StarLifecycleVisual.WHITE_DWARF
            atom.state == MemoryAtomState.COOLING -> StarLifecycleVisual.COOLING
            atom.state == MemoryAtomState.DORMANT -> StarLifecycleVisual.DORMANT
            else -> StarLifecycleVisual.ACTIVE
        }

    var size = (2.0 + 4.2 * sqrt(importance)).toFloat()
    if (atom.pinned) size += 0.8f
    if (lowConfidence) size *= 0.86f
    size *=
        when (atom.state) {
            MemoryAtomState.DORMANT -> 0.72f
            MemoryAtomState.COOLING -> 0.92f
            else -> 1f
        }
    if (whiteDwarf) size = min(size, 3.35f)

    var brightness = (0.30 + 0.70 * warmth).toFloat()
    brightness *=
        when (atom.state) {
            MemoryAtomState.COOLING -> 0.70f
            MemoryAtomState.DORMANT -> 0.42f
            else -> 1f
        }
    if (whiteDwarf) brightness = maxOf(brightness, 0.84f)

    val evidenceCount =
        sourceEdgeCount.coerceAtLeast(0) + incomingRelationCount.coerceAtLeast(0)
    val accretionDisk = evidenceCount >= 4
    val accretionThickness =
        if (accretionDisk) {
            (ln(1.0 + evidenceCount.toDouble()) / ln(2.0)).toFloat()
        } else {
            0f
        }

    return StarAppearance(
        size = size.coerceAtLeast(1.2f),
        brightness = brightness.coerceIn(0.10f, 1f),
        warmth = warmth.toFloat(),
        sharpness = if (lowConfidence) 0.52f else (0.82 + confidence * 0.18).toFloat(),
        glowRatio = if (lowConfidence) 1.62f else (1.0 + warmth * 0.34).toFloat(),
        shape =
        if (atom.sourceKind.equals("MARKDOWN", ignoreCase = true)) {
            StarShape.STAMP
        } else {
            StarShape.ROUND
        },
        pinnedBorder = atom.pinned,
        whiteDwarf = whiteDwarf,
        accretionDisk = accretionDisk,
        accretionThickness = accretionThickness,
        lifecycle = lifecycle,
        explanationFacts =
        buildList {
            if (atom.pinned) add("已置顶")
            if (importance >= 0.7) add("重要性较高")
            if (lowConfidence) add("可信度仍低，边缘更柔")
            when (atom.state) {
                MemoryAtomState.COOLING -> add("正在冷却")
                MemoryAtomState.DORMANT -> add("长期未被想起")
                else -> Unit
            }
            if (whiteDwarf) add("重要且长期未被想起")
            if (accretionDisk) add("有 $evidenceCount 条关系或来源证据")
            if (atom.sourceKind.equals("MARKDOWN", ignoreCase = true)) {
                add("来自文档，只读")
            }
        },
    )
}

private fun log2(value: Double): Double = ln(value) / LN_2

private val LN_2 = ln(2.0)
private const val DAY_MILLIS = 24L * 60L * 60L * 1000L

/** Negative camera-space depth is further away. Fade only the far hemisphere,
 * preserving a readable lower bound and all selected-star affordances. */
internal fun starDepthOpacity(depth: Float): Float =
    if (depth.isFinite()) 1f - .30f * (-depth / .9f).coerceIn(0f, 1f) else 1f

/** Six opacity bins preserve a visible depth gradient while batching large star fields. */
internal fun starAlphaBucket(alpha: Float): Int = when {
    alpha < .29f -> 0
    alpha < .43f -> 1
    alpha < .57f -> 2
    alpha < .71f -> 3
    alpha < .85f -> 4
    else -> 5
}

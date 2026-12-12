package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.dp
import kotlinx.serialization.decodeFromString
import me.rerere.rikkahub.data.memory.universe.analyzer.AnalyzerNebula
import me.rerere.rikkahub.data.memory.universe.analyzer.UniverseProposalBasis
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseProposal
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseSnapshot
import me.rerere.rikkahub.ui.pages.software.visual.ShaderFactory
import me.rerere.rikkahub.ui.pages.software.visual.ShaderKind
import me.rerere.rikkahub.utils.JsonInstant

@Immutable
data class NebulaVisual(
    val fingerprint: String,
    val memberIds: List<String>,
    val cohesion: Double,
    val days: Int,
    val sources: Int,
    val persistence: Int,
    val proposalId: String?,
    val anchorGalaxyIds: List<String>,
) {
    val drifting: Boolean get() = anchorGalaxyIds.isEmpty()
    val memberCount: Int get() = memberIds.size
    val explanation: String get() = "这些记忆最近经常一起出现"
}

object NebulaReadModel {
    fun build(
        analyzerNebulae: List<AnalyzerNebula>,
        pendingProposals: List<UniverseProposal>,
        snapshot: UniverseSnapshot,
    ): List<NebulaVisual> {
        val candidates = buildList {
            analyzerNebulae.forEach { nebula ->
                add(
                    NebulaVisual(
                        fingerprint = nebula.fingerprint,
                        memberIds = nebula.memberIds.distinct().sorted(),
                        cohesion = nebula.metrics.cohesion.coerceIn(0.0, 1.0),
                        days = nebula.metrics.distinctDays,
                        sources = nebula.metrics.distinctSources,
                        persistence = nebula.runsObserved,
                        proposalId = null,
                        anchorGalaxyIds = emptyList(),
                    )
                )
            }
            pendingProposals
                .asSequence()
                .filter { it.status == "PENDING" && it.kind == "BIRTH" }
                .forEach { proposal ->
                    val basis =
                        runCatching {
                            JsonInstant.decodeFromString<UniverseProposalBasis>(proposal.basisJson)
                        }.getOrNull() ?: return@forEach
                    if (basis.memberIds.isEmpty()) return@forEach
                    add(
                        NebulaVisual(
                            fingerprint = proposal.fingerprint,
                            memberIds = basis.memberIds.distinct().sorted(),
                            cohesion = (basis.cohesion ?: proposal.score).coerceIn(0.0, 1.0),
                            days = basis.distinctDays ?: 0,
                            sources = basis.distinctSources ?: 0,
                            persistence = basis.runsObserved,
                            proposalId = proposal.id,
                            anchorGalaxyIds = emptyList(),
                        )
                    )
                }
        }

        return candidates
            .groupBy(NebulaVisual::fingerprint)
            .map { (fingerprint, rows) ->
                val members = rows.flatMap(NebulaVisual::memberIds).distinct().sorted()
                val anchors =
                    members
                        .flatMap { atomId ->
                            snapshot.activeMembershipsByAtom[atomId].orEmpty().map { it.galaxyId }
                        }
                        .distinct()
                        .sorted()
                NebulaVisual(
                    fingerprint = fingerprint,
                    memberIds = members,
                    cohesion = rows.maxOf { it.cohesion },
                    days = rows.maxOf { it.days },
                    sources = rows.maxOf { it.sources },
                    persistence = rows.maxOf { it.persistence },
                    proposalId = rows.firstOrNull { it.proposalId != null }?.proposalId,
                    anchorGalaxyIds = anchors,
                )
            }
            .sortedWith(compareByDescending<NebulaVisual> { it.cohesion }.thenBy { it.fingerprint })
            .take(MAX_NEBULAE)
    }

    private const val MAX_NEBULAE = 4
}

object NebulaLayer {
    private val dottedContour by lazy {
        Stroke(width = 1.25f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(2f, 6f)))
    }

    fun DrawScope.draw(
        nebulae: List<NebulaVisual>,
        scene: Scene,
        projection: ProjectionBuffer,
        budget: RenderBudget,
        palette: UniverseRenderPalette,
        shaders: ShaderFactory?,
        night: Boolean,
        lowGpu: Boolean,
        hitIndex: NebulaHitIndex? = null,
    ) {
        val targets = ArrayList<NebulaHitTarget>(4)
        val simplified = lowGpu || budget.nebulaDetail <= 0
        nebulae.take(4).forEach { nebula ->
            val points =
                nebula.memberIds.mapNotNull { atomId ->
                    val index = scene.starAtomIds.indexOf(atomId)
                    if (index < 0 || projection.starVisible.getOrNull(index) != 1.toByte()) {
                        null
                    } else {
                        Offset(projection.starX[index], projection.starY[index])
                    }
                }
            if (points.isEmpty()) return@forEach

            var minX = points.first().x
            var maxX = minX
            var minY = points.first().y
            var maxY = minY
            points.drop(1).forEach { point ->
                minX = minOf(minX, point.x)
                maxX = maxOf(maxX, point.x)
                minY = minOf(minY, point.y)
                maxY = maxOf(maxY, point.y)
            }
            val pad = 28f + nebula.cohesion.toFloat() * 20f
            val left = minX - pad
            val top = minY - pad
            val width = (maxX - minX + pad * 2f).coerceAtLeast(48f)
            val height = (maxY - minY + pad * 2f).coerceAtLeast(48f)
            val size = Size(width, height)
            val center = Offset(left + width / 2f, top + height / 2f)
            targets +=
                NebulaHitTarget(
                    fingerprint = nebula.fingerprint,
                    center = center,
                    radiusX = width / 2f,
                    radiusY = height / 2f,
                )
            val color = NebulaColorResolver.resolve(nebula, scene, palette)

            if (simplified) {
                drawOval(color, Offset(left, top), size, alpha = .36f, style = dottedContour)
                val arm = minOf(3.dp.toPx(), width / 10f)
                val offset = Offset(width / 2f, 0f)
                drawLine(color, center - offset, center - offset + Offset(arm, 0f), .75.dp.toPx())
                drawLine(color, center + offset, center + offset - Offset(arm, 0f), .75.dp.toPx())
                return@forEach
            }

            val shaderBrush =
                if (budget.nebulaDetail >= 2) {
                    shaders?.brush(
                        ShaderKind.Nebula,
                        left,
                        top,
                        width,
                        height,
                        0f,
                        night,
                    )
                } else {
                    null
                }
            if (shaderBrush != null) {
                drawOval(
                    brush = shaderBrush,
                    topLeft = Offset(left, top),
                    size = size,
                    alpha = (0.38f + nebula.cohesion.toFloat() * 0.22f).coerceAtMost(0.68f),
                )
            } else {
                // Gradient brushes resolve their centre against DrawScope.size. Use a
                // square local canvas, then stretch it to the same bounds as the hit ellipse.
                val brushes = NebulaFallbackBrushCache.brushes(color)
                inset(left, top, this.size.width - left - width, this.size.height - top - width) {
                    scale(1f, height / width, Offset.Zero) {
                        drawCircle(brushes[0], width * .5f, this.center, .82f)
                        scale(.68f, .42f, this.center) {
                            drawCircle(brushes[1], width * .5f, this.center, .56f)
                        }
                    }
                }
            }

            // Only two short limbs of the measured footprint survive on the luminous layer.
            val rim = Stroke(.75.dp.toPx())
            drawArc(color, 152f, 38f, false, Offset(left, top), size, .26f, rim)
            drawArc(color, 332f, 38f, false, Offset(left, top), size, .26f, rim)
        }
        hitIndex?.rebuild(targets)
    }
}

internal object NebulaColorResolver {
    val driftingColor = Color(0xFF7289A6)

    fun resolve(
        nebula: NebulaVisual,
        scene: Scene,
        palette: UniverseRenderPalette,
    ): Color {
        val buckets =
            nebula.memberIds
                .mapNotNull { atomId ->
                    val star = scene.starAtomIds.indexOf(atomId)
                    val galaxy = if (star >= 0) scene.starGalaxyIndex.getOrNull(star) ?: -1 else -1
                    if (galaxy in scene.galaxyColorBuckets.indices) {
                        scene.galaxyColorBuckets[galaxy].toInt()
                    } else {
                        null
                    }
                }
                .distinct()
        if (buckets.isEmpty()) return driftingColor
        val colors = buckets.map { galaxyColor(it, palette) }
        return Color(
            red = colors.map { it.red }.average().toFloat(),
            green = colors.map { it.green }.average().toFloat(),
            blue = colors.map { it.blue }.average().toFloat(),
            alpha = 1f,
        )
    }

    private fun galaxyColor(
        bucket: Int,
        palette: UniverseRenderPalette,
    ): Color =
        when (bucket) {
            0 -> Color(0xFF6F9CFF)
            1 -> Color(0xFF75B6D7)
            2 -> Color(0xFFA5B8E8)
            3 -> Color(0xFFC8AE6A)
            4 -> Color(0xFF7FA4C4)
            5 -> Color(0xFFB0A7D5)
            else -> palette.accent
        }
}

private object NebulaFallbackBrushCache {
    private val cached = linkedMapOf<Int, List<Brush>>()

    fun brushes(color: Color): List<Brush> =
        cached.getOrPut(color.hashCode()) {
            listOf(
                Brush.radialGradient(
                    listOf(color.copy(alpha = .20f), color.copy(alpha = .07f), Color.Transparent)
                ),
                Brush.radialGradient(
                    listOf(color.copy(alpha = .14f), color.copy(alpha = .045f), Color.Transparent)
                ),
            )
        }
}

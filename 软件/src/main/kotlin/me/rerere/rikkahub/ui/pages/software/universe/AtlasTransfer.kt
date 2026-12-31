package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.InfosetMotion
import me.rerere.rikkahub.ui.pages.software.visual.mix
import me.rerere.rikkahub.ui.pages.software.visual.window
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/** Each chapter and each occurrence of a memory has its own address on the page. */
internal data class AtlasAddress(
    val atomId: String?,
    val galaxyId: String?,
    val primary: Boolean,
    val ribbon: Boolean = false,
)

internal fun AtlasAddress.preference(focusedId: String?): Int = when {
    focusedId != null && galaxyId == focusedId -> 2
    primary -> 1
    else -> 0
}

internal fun atlasPoint(origin: Offset, destination: Offset, depth: Float, press: Float, lift: Float): Offset {
    val bend = 4f * press * (1f - press)
    return Offset(
        mix(origin.x, destination.x, press),
        mix(origin.y, destination.y, press) - depth.coerceIn(-1f, 1f) * lift * bend,
    )
}

/** R2 uses one linear playhead with a stable delay per atom. Reverse the same path. */
internal fun inkDelay(id: String): Float {
    var hash = id.hashCode() * -1640531527
    hash = hash xor (hash ushr 16)
    return (hash and 65535) * (.35f / 65535f)
}

internal fun inkProgress(paper: Float, delay: Float): Float {
    if (paper <= 0f || paper >= 1f) return paper.coerceIn(0f, 1f)
    val sky = ((1f - paper - delay) / .65f).coerceIn(0f, 1f)
    return 1f - InfosetMotion.Std.transform(sky)
}

internal val LocalAtlasTransfer = staticCompositionLocalOf<AtlasTransfer?> { null }

/**
 * One short-lived projection at the instant the user leaves either surface. Never retain the
 * renderer's mutable projection or sample the camera from composition. The same progress and
 * endpoints survive a reversal. The archive only registers marks for composed, visible rows.
 */
internal class AtlasTransfer(
    val scene: Scene,
    pose: CameraPose,
    val width: Int,
    val height: Int,
    maxStars: Int,
    fromSky: Boolean,
    private val skyTop: Int,
    private val skyBottom: Int,
    val verticalShiftY: Float = 0f,
) {
    val camera = UniverseCamera().also { it.applyPose(pose) }
    val progress = Animatable(if (fromSky) 0f else 1f)
    private val projection = ProjectionBuffer()
    private val projectedStars = HashMap<String, Int>()
    private val marks = linkedMapOf<AtlasAddress, Pair<LayoutCoordinates, Color>>()
    private data class Ribbon(
        val coordinates: LayoutCoordinates,
        val marks: List<AtlasAddress>,
        val ink: Color,
        val pitch: Float,
    )

    private val ribbons = mutableMapOf<String, Ribbon>()
    private var root: LayoutCoordinates? = null
    private var links: List<Link>? = null

    private data class Link(
        val address: AtlasAddress,
        val origin: Offset,
        val destination: Offset,
        val depth: Float,
        val ink: Color,
        val delay: Float = inkDelay(address.atomId ?: address.galaxyId.orEmpty()),
    )

    init {
        UniverseProjection.project(
            scene, width.toFloat(), height.toFloat(),
            pose.yaw, pose.pitch, pose.zoom, pose.targetX, pose.targetY, pose.targetZ, projection,
        )
        var remaining = maxStars
        for (i in projection.starOrder) {
            if (remaining <= 0) break
            if (projection.starVisible[i].toInt() != 0) {
                projectedStars[scene.starAtomIds[i]] = i
                remaining--
            }
        }
    }

    fun attach(coordinates: LayoutCoordinates) {
        root = coordinates
        links = null
    }

    fun register(address: AtlasAddress, point: LayoutCoordinates, color: Color) {
        marks[address] = point to color
        links = null
    }

    fun forget(address: AtlasAddress) {
        marks.remove(address)
        links = null
    }

    fun ribbon(key: String, node: LayoutCoordinates?, ids: List<AtlasAddress>, ink: Color, pitch: Float) {
        if (node == null) ribbons.remove(key) else ribbons[key] = Ribbon(node, ids, ink, pitch)
        links = null
    }

    private fun pairVisibleMarks(): List<Link> {
        val frame = root?.takeIf { it.isAttached } ?: return emptyList()
        val atoms = mutableMapOf<String, Link>()
        val chapters = mutableListOf<Link>()
        for ((address, entry) in marks) {
            val (node, ink) = entry
            if (!node.isAttached) continue
            val half = Offset(node.size.width / 2f, node.size.height / 2f)
            val end = frame.localPositionOf(node, half)
            val bounds = frame.localBoundingBoxOf(node, clipBounds = true)
            if (!bounds.contains(end)) continue
            val atomId = address.atomId
            val link = if (atomId == null) {
                val galaxy = scene.galaxyIds.indexOf(address.galaxyId ?: continue)
                if (galaxy < 0 || projection.galaxyVisible[galaxy].toInt() == 0) continue
                Link(
                    address,
                    Offset(projection.galaxyX[galaxy], projection.galaxyY[galaxy] + verticalShiftY),
                    end,
                    projection.galaxyDepth[galaxy],
                    ink,
                )
            } else {
                val star = projectedStars[atomId] ?: continue
                Link(
                    address,
                    Offset(projection.starX[star], projection.starY[star] + verticalShiftY),
                    end,
                    projection.starDepth[star],
                    ink,
                )
            }
            if (link.origin.x !in 0f..width.toFloat() ||
                link.origin.y !in skyTop.toFloat()..(height - skyBottom).toFloat()
            ) {
                continue
            }
            if (atomId == null) {
                chapters += link
            } else {
                val old = atoms[atomId]
                if (old == null ||
                    address.preference(scene.focusedGalaxyId) > old.address.preference(scene.focusedGalaxyId)) {
                    atoms[atomId] = link
                }
            }
        }
        // Rows win. The remaining projected atoms can use a real, visible halftone cell
        // in their own section, even when the list virtualizes all but the first few rows.
        for ((node, ids, color, pitch) in ribbons.values) {
            if (!node.isAttached) continue
            val bounds = frame.localBoundingBoxOf(node, clipBounds = true)
            for (index in ids.indices) {
                val mark = ids[index]
                val id = mark.atomId ?: continue
                if (id in atoms) continue
                val star = projectedStars[id] ?: continue
                val x = projection.starX[star]
                val y = projection.starY[star] + verticalShiftY
                if (x !in 0f..width.toFloat() || y !in skyTop.toFloat()..(height - skyBottom).toFloat()) continue
                val cell = cellCenter(index, node.size.width.toFloat(), node.size.height.toFloat(), pitch) ?: break
                val end = frame.localPositionOf(node, cell)
                if (!bounds.contains(end)) continue
                atoms[id] = Link(mark, Offset(x, y), end, projection.starDepth[star], color)
            }
        }
        return chapters + atoms.values
    }

    fun carries(address: AtlasAddress): Boolean = links?.any { it.address == address } == true

    fun draw(scope: androidx.compose.ui.graphics.drawscope.DrawScope, star: Color) = with(scope) {
        val p = progress.value
        val paths = links ?: pairVisibleMarks().also { links = it }
        val fade = window(p, 0f, .1f) * (1f - window(p, .9f, 1f))
        val lift = 6.dp.toPx()
        // Only actual visible membership pairs can straighten into the gutter of a chapter.
        val thread = window(p, .12f, .48f) * (1f - window(p, .72f, 1f))
        for (link in paths) {
            if (link.address.ribbon || link.address.atomId == null || link.address.galaxyId == null) continue
            val group = paths.firstOrNull {
                it.address.atomId == null && it.address.galaxyId == link.address.galaxyId
            } ?: continue
            val from = atlasPoint(group.origin, group.destination, group.depth, inkProgress(p, group.delay), lift)
            val to = atlasPoint(link.origin, link.destination, link.depth, inkProgress(p, link.delay), lift)
            drawLine(link.ink, from, to, .75.dp.toPx(), alpha = .32f * thread)
        }
        for (link in paths) {
            val press = inkProgress(p, link.delay)
            val point = atlasPoint(link.origin, link.destination, link.depth, press, lift)
            val chapter = link.address.atomId == null
            val endRadius = when {
                chapter -> 6f
                link.address.ribbon -> 1.15f
                link.address.galaxyId == null -> 2.25f
                else -> 3.5f
            }
            val radius = mix(if (chapter) 5f else 2.1f, endRadius, press) * density
            val tint = lerp(star, link.ink, press)
            val light = 1f - press
            if (light > 0f) {
                drawCircle(star, radius * (1f + light * 3f), point, alpha = light * .15f * fade)
                drawCircle(star, radius * (1f + light), point, alpha = light * .32f * fade)
            }
            if (chapter || (!link.address.ribbon && !link.address.primary && link.address.galaxyId != null)) {
                drawCircle(tint, radius, point, fade, Stroke(1.25.dp.toPx()))
                if (chapter) drawCircle(tint, radius * .3f, point, fade)
            } else {
                drawCircle(tint, radius, point, fade)
            }
        }
    }
}

/** An outgoing surface remains visible underneath, with no accessible or clickable overlay. */
internal fun Modifier.atlasLayer(transfer: AtlasTransfer?, paper: Boolean, active: Boolean): Modifier {
    if (transfer == null) return this
    val order = if (active) this else clearAndSetSemantics {}
    return order.graphicsLayer {
        // Keep both endpoints in the very same coordinate space through a reversal.
        // The ink travels, while the paper develops over a fixed, dark field.
        val p = transfer.progress.value
        alpha = if (paper) window(p, .09f, .89f) else 1f - window(p, 0f, .65f)
    }
}

@Composable
internal fun Modifier.atlasMark(address: AtlasAddress?, color: Color): Modifier {
    val transfer = LocalAtlasTransfer.current ?: return this
    if (address == null) return this
    DisposableEffect(transfer, address) {
        onDispose { transfer.forget(address) }
    }
    return onGloballyPositioned { transfer.register(address, it, color) }
        .graphicsLayer {
            val value = transfer.progress.value
            alpha = if (transfer.carries(address)) window(value, .9f, 1f) else 1f
        }
}

@Composable
internal fun AtlasTransferOverlay(transfer: AtlasTransfer, toPaper: Boolean, onFinish: () -> Unit) {
    LaunchedEffect(transfer, toPaper) {
        val target = if (toPaper) 1f else 0f
        val duration = (abs(target - transfer.progress.value) * InfosetMotion.MID).roundToInt()
        // The depth, light and paper windows each apply smoothstep. A linear playhead
        // gives exactly the same positions in both directions, including a mid-flight reversal.
        transfer.progress.animateTo(target, tween(duration, easing = LinearEasing))
        onFinish()
    }
    AtlasTransferInk(transfer)
}

@Composable
internal fun AtlasTransferInk(transfer: AtlasTransfer) {
    val ink = Infoset.palette.ink
    Canvas(
        Modifier.fillMaxSize().onGloballyPositioned(transfer::attach).clearAndSetSemantics {},
    ) {
        transfer.draw(this, ink)
    }
}

// A cell is a location, not a synthetic star or an independent hit target.
internal fun cellCenter(index: Int, width: Float, height: Float, pitch: Float = height * .5f): Offset? {
    if (height <= 0f || width <= 0f || pitch <= 0f || index < 0) return null
    val columns = floor(width / pitch).toInt()
    if (columns < 1 || (index / columns + 1) * pitch > height) return null
    return Offset((index % columns + .5f) * pitch, (index / columns + .5f) * pitch)
}

internal fun ribbonRows(count: Int, width: Int, pitch: Int): Int {
    if (count <= 0 || pitch <= 0) return 0
    return 1 + (count - 1) / (width / pitch).coerceAtLeast(1)
}

@Composable
internal fun AtlasRibbon(key: String, ids: List<AtlasAddress>, motion: ChapterMotion? = null) {
    val ink = Infoset.palette.accent
    val transfer = LocalAtlasTransfer.current
    val pitch = with(LocalDensity.current) { 6.dp.roundToPx().coerceAtLeast(1) }
    DisposableEffect(transfer, key, pitch) {
        onDispose { transfer?.ribbon(key, null, emptyList(), ink, pitch.toFloat()) }
    }
    Canvas(
        Modifier.fillMaxWidth().clipToBounds().layout { measurable, constraints ->
            val width = constraints.maxWidth
            val height = ribbonRows(ids.size, width, pitch) * pitch
            val child = measurable.measure(Constraints.fixed(width, height))
            val space = 1f - window(motion?.progress ?: 0f, .34f, 1f)
            layout(width, (height * space).roundToInt()) { child.place(0, 0) }
        }.onGloballyPositioned {
            if (motion != null) {
                motion.origin = it.positionInRoot()
                motion.width = it.size.width.toFloat()
            }
            transfer?.ribbon(key, it, ids, ink, pitch.toFloat())
        }.clearAndSetSemantics {}
    ) {
        val reveal = transfer?.let { window(it.progress.value, .87f, 1f) } ?: 1f
        for (i in ids.indices) {
            val center = cellCenter(i, size.width, size.height, pitch.toFloat()) ?: break
            val remaining = if (motion == null) 1f else 1f - window(chapterTime(motion.progress, i), 0f, .14f)
            val weight = if (ids[i].primary) .64f else .34f
            if (remaining > 0f) drawCircle(ink, 1.15.dp.toPx(), center, weight * reveal * remaining)
        }
    }
}

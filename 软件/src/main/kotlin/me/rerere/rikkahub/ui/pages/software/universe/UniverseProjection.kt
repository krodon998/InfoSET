package me.rerere.rikkahub.ui.pages.software.universe

import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

class ProjectionBuffer(
    starCapacity: Int = 0,
    galaxyCapacity: Int = 0,
    dustCapacity: Int = 0,
) {
    var starX = FloatArray(starCapacity)
        private set
    var starY = FloatArray(starCapacity)
        private set
    var starDepth = FloatArray(starCapacity)
        private set
    var starRadius = FloatArray(starCapacity)
        private set
    var starVisible = ByteArray(starCapacity)
        private set
    var starOrder = IntArray(starCapacity) { it }
        private set

    var galaxyX = FloatArray(galaxyCapacity)
        private set
    var galaxyY = FloatArray(galaxyCapacity)
        private set
    var galaxyDepth = FloatArray(galaxyCapacity)
        private set
    var galaxyDepthScale = FloatArray(galaxyCapacity)
        private set
    var galaxyHitRadius = FloatArray(galaxyCapacity)
        private set
    var galaxyVisible = ByteArray(galaxyCapacity)
        private set

    var dustX = FloatArray(dustCapacity)
        private set
    var dustY = FloatArray(dustCapacity)
        private set
    var dustBand = ByteArray(dustCapacity)
        private set
    var dustVisible = ByteArray(dustCapacity)
        private set

    // Point evidence must lie in the actual visible aperture. The general
    // picker visibility flags intentionally include large edge hit radii.
    private var apertureWidth = Float.POSITIVE_INFINITY
    private var apertureTop = Float.NEGATIVE_INFINITY
    private var apertureBottom = Float.POSITIVE_INFINITY
    private var opticalShiftX = 0f
    private var opticalShiftY = 0f

    internal fun projectionAperture(width: Float, height: Float, shiftX: Float, shiftY: Float) {
        apertureWidth = width
        apertureTop = 0f
        apertureBottom = height
        opticalShiftX = shiftX
        opticalShiftY = shiftY
    }

    internal fun clipPhenomenaTo(top: Float, bottom: Float) {
        apertureTop = top.coerceAtLeast(apertureTop)
        apertureBottom = bottom.coerceAtMost(apertureBottom)
    }

    private fun pointInAperture(x: Float, y: Float): Boolean =
        x.isFinite() && y.isFinite() && x + opticalShiftX >= 0f &&
            x + opticalShiftX <= apertureWidth && y + opticalShiftY >= apertureTop &&
            y + opticalShiftY <= apertureBottom

    fun phenomenonStarVisible(index: Int): Boolean =
        starVisible.getOrNull(index) == 1.toByte() && pointInAperture(starX[index], starY[index])

    fun phenomenonGalaxyVisible(index: Int): Boolean =
        galaxyVisible.getOrNull(index) == 1.toByte() && pointInAperture(galaxyX[index], galaxyY[index])

    internal val scratch = ProjectionScratch()

    fun ensure(scene: Scene) {
        if (starX.size != scene.starWorldX.size) {
            starX = FloatArray(scene.starWorldX.size)
            starY = FloatArray(scene.starWorldX.size)
            starDepth = FloatArray(scene.starWorldX.size)
            starRadius = FloatArray(scene.starWorldX.size)
            starVisible = ByteArray(scene.starWorldX.size)
            starOrder = IntArray(scene.starWorldX.size) { it }
        }
        if (galaxyX.size != scene.galaxyWorldX.size) {
            galaxyX = FloatArray(scene.galaxyWorldX.size)
            galaxyY = FloatArray(scene.galaxyWorldX.size)
            galaxyDepth = FloatArray(scene.galaxyWorldX.size)
            galaxyDepthScale = FloatArray(scene.galaxyWorldX.size)
            galaxyHitRadius = FloatArray(scene.galaxyWorldX.size)
            galaxyVisible = ByteArray(scene.galaxyWorldX.size)
        }
        if (dustX.size != scene.dustWorldX.size) {
            dustX = FloatArray(scene.dustWorldX.size)
            dustY = FloatArray(scene.dustWorldX.size)
            dustBand = ByteArray(scene.dustWorldX.size)
            dustVisible = ByteArray(scene.dustWorldX.size)
        }
    }
}

internal fun ProjectionBuffer.starOpacity(index: Int, selected: Int): Float =
    if (index == selected) 1f else starDepthOpacity(starDepth[index])

/** The painter's order is back to front. Allocate limited point batches in reverse
 * so a dense background cannot exhaust the budget before reaching the foreground. */
internal inline fun ProjectionBuffer.forEachNearestStar(
    limit: Int,
    selected: Int,
    carried: Int,
    emit: (Int) -> Unit,
) {
    var remaining = limit
    if (selected in starVisible.indices && selected != carried && starVisible[selected].toInt() != 0) {
        emit(selected)
        remaining--
    }
    for (i in starOrder.lastIndex downTo 0) {
        if (remaining <= 0) break
        val index = starOrder[i]
        if (index == selected || index == carried || starVisible[index].toInt() == 0) continue
        emit(index)
        remaining--
    }
}

internal class ProjectionScratch {
    var x: Float = 0f
    var y: Float = 0f
    var depth: Float = 0f
    var depthScale: Float = 1f
}

// An empty event anchor set cannot be mutated; never recreate it per frame.
internal val NO_PHENOMENON_STAR_INDICES = IntArray(0)

object UniverseProjection {
    fun project(
        scene: Scene,
        width: Float,
        height: Float,
        yaw: Float,
        pitch: Float,
        zoom: Float,
        targetX: Float,
        targetY: Float,
        targetZ: Float,
        out: ProjectionBuffer,
        galaxiesOnly: Boolean = false,
        shiftX: Float = 0f,
        shiftY: Float = 0f,
        phenomenaStarIndices: IntArray = NO_PHENOMENON_STAR_INDICES,
    ) {
        out.ensure(scene)
        out.projectionAperture(width, height, shiftX, shiftY)
        val minDimension = min(width, height)
        val scratch = out.scratch

        for (index in 0 until scene.galaxyWorldX.size) {
            projectPoint(
                x = scene.galaxyWorldX[index] - targetX,
                y = scene.galaxyWorldY[index] - targetY,
                z = scene.galaxyWorldZ[index] - targetZ,
                width = width,
                height = height,
                yaw = yaw,
                pitch = pitch,
                zoom = zoom,
                out = scratch,
                depthBias = scene.galaxyDepthBias[index],
            )
            out.galaxyX[index] = scratch.x
            out.galaxyY[index] = scratch.y
            out.galaxyDepth[index] = scratch.depth
            out.galaxyDepthScale[index] = scratch.depthScale
            out.galaxyHitRadius[index] =
                (
                    minDimension *
                        0.43f *
                        zoom *
                        scratch.depthScale *
                        scene.galaxyExtent[index] *
                        0.72f
                    ).coerceAtLeast(34f)
            out.galaxyVisible[index] =
                visible(scratch.x + shiftX, scratch.y + shiftY, out.galaxyHitRadius[index], width, height)
        }

        // The stationary catalogue has its own optical samples. Avoid projecting and
        // sorting every archived atom while the camera or the lighting is in motion.
        // Only transient event evidence needs an atom projection in the catalogue.
        // Clear stale slots even when this frame has no events; never sort the
        // catalogue's whole archive or add these points to its navigation index.
        if (galaxiesOnly) out.starVisible.fill(0)
        if (galaxiesOnly && phenomenaStarIndices.isEmpty()) return
        // Primitive indexing on both paths. asIterable() boxes event indices and
        // constructs an iterator on every rendered frame, even after warm-up.
        val starCount = if (galaxiesOnly) phenomenaStarIndices.size else scene.starWorldX.size
        for (slot in 0 until starCount) {
            val index = if (galaxiesOnly) phenomenaStarIndices[slot] else slot
            if (index < 0 || index >= scene.starWorldX.size) continue
            projectPoint(
                x = scene.starWorldX[index] - targetX,
                y = scene.starWorldY[index] - targetY,
                z = scene.starWorldZ[index] - targetZ,
                width = width,
                height = height,
                yaw = yaw,
                pitch = pitch,
                zoom = zoom,
                out = scratch,
                depthBias = scene.starDepthBias[index],
            )
            val displayScale =
                if (scene.mode == UniverseSceneMode.OVERVIEW) 0.82f else 1.06f
            val radius =
                scene.starBaseRadius[index] *
                    scratch.depthScale.coerceIn(0.72f, 1.38f) *
                    displayScale
            out.starX[index] = scratch.x
            out.starY[index] = scratch.y
            out.starDepth[index] = scratch.depth
            out.starRadius[index] = radius
            out.starVisible[index] = if (scene.mode == UniverseSceneMode.OVERVIEW &&
                (scene.starFlags[index] and SceneStarFlags.REVIEW_ONLY != 0 ||
                    !galaxiesOnly && scene.starFlags[index] and SceneStarFlags.DRIFTING != 0)
            ) 0 else visible(scratch.x + shiftX, scratch.y + shiftY, radius * 5f, width, height)
            out.starOrder[index] = index
        }
        if (galaxiesOnly) return
        sortByDepth(out.starOrder, out.starDepth)

        for (index in 0 until scene.dustWorldX.size) {
            projectPoint(
                x = scene.dustWorldX[index] - targetX,
                y = scene.dustWorldY[index] - targetY,
                z = scene.dustWorldZ[index] - targetZ,
                width = width,
                height = height,
                yaw = yaw,
                pitch = pitch,
                zoom = zoom,
                out = scratch,
                depthBias = scene.dustDepthBias[index],
            )
            out.dustX[index] = scratch.x
            out.dustY[index] = scratch.y
            out.dustBand[index] = dustDepthBand(scratch.depth).toByte()
            out.dustVisible[index] = visible(scratch.x + shiftX, scratch.y + shiftY, 4f, width, height)
        }
    }

    internal fun projectPoint(
        x: Float,
        y: Float,
        z: Float,
        width: Float,
        height: Float,
        yaw: Float,
        pitch: Float,
        zoom: Float,
        out: ProjectionScratch,
        depthBias: Float = 0f,
    ) {
        val cy = cos(yaw)
        val sy = sin(yaw)
        val x1 = x * cy + z * sy
        val z1 = -x * sy + z * cy

        val cp = cos(pitch)
        val sp = sin(pitch)
        val y1 = y * cp - z1 * sp
        val z2 = y * sp + z1 * cp + depthBias

        val perspective = 2.75f
        val depthScale = perspective / (perspective - z2)
        val screenScale = min(width, height) * 0.43f * zoom * depthScale
        out.x = width / 2f + x1 * screenScale
        out.y = height / 2f + y1 * screenScale
        out.depth = z2
        out.depthScale = depthScale
    }

    private fun visible(
        x: Float,
        y: Float,
        radius: Float,
        width: Float,
        height: Float,
    ): Byte =
        if (
            x + radius >= 0f &&
            y + radius >= 0f &&
            x - radius <= width &&
            y - radius <= height
        ) {
            1
        } else {
            0
        }

    private fun sortByDepth(
        order: IntArray,
        depths: FloatArray,
    ) {
        if (order.size < 2) return
        quickSort(order, depths, 0, order.lastIndex)
    }

    private fun quickSort(
        order: IntArray,
        depths: FloatArray,
        left: Int,
        right: Int,
    ) {
        var low = left
        var high = right
        val pivot = depths[order[(left + right) ushr 1]]
        while (low <= high) {
            while (low <= right && depths[order[low]] < pivot) low += 1
            while (high >= left && depths[order[high]] > pivot) high -= 1
            if (low <= high) {
                val tmp = order[low]
                order[low] = order[high]
                order[high] = tmp
                low += 1
                high -= 1
            }
        }
        if (left < high) quickSort(order, depths, left, high)
        if (low < right) quickSort(order, depths, low, right)
    }
}

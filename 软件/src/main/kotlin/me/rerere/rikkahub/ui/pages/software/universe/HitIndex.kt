package me.rerere.rikkahub.ui.pages.software.universe

import kotlin.math.floor
import kotlin.math.max

class HitIndex {
    private var width = 0f
    private var height = 0f
    private var cellSize = 1f
    private var columns = 0
    private var rows = 0
    private var heads = IntArray(0)
    private var next = IntArray(0)

    private var starX = FloatArray(0)
    private var starY = FloatArray(0)
    private var starRadius = FloatArray(0)
    private var starCount = 0

    private var galaxyX = FloatArray(0)
    private var galaxyY = FloatArray(0)
    private var galaxyRadius = FloatArray(0)
    private var galaxyCount = 0
    private var galaxyVisible = ByteArray(0)
    private var starVisible = ByteArray(0)

    fun rebuild(
        width: Float,
        height: Float,
        cellSizePx: Float,
        projection: ProjectionBuffer,
        minimumStarRadius: Float = 18f,
        allowStars: Boolean = true,
        shiftX: Float = 0f,
        shiftY: Float = 0f,
    ) {
        require(cellSizePx > 0f)
        starCount = if (allowStars) projection.starX.size else 0
        configure(width, height, cellSizePx, starCount, projection.galaxyX.size)

        starVisible = projection.starVisible
        galaxyVisible = projection.galaxyVisible
        for (index in 0 until starCount) {
            starX[index] = projection.starX[index] + shiftX
            starY[index] = projection.starY[index] + shiftY
            starRadius[index] = max(minimumStarRadius, legacyHitRadius(projection.starRadius[index]))
        }

        galaxyCount = projection.galaxyX.size
        for (index in 0 until galaxyCount) {
            galaxyX[index] = projection.galaxyX[index] + shiftX
            galaxyY[index] = projection.galaxyY[index] + shiftY
            galaxyRadius[index] = projection.galaxyHitRadius[index]
        }

        heads.fill(-1)
        next.fill(-1)
        for (index in 0 until starCount) {
            if (projection.starVisible[index].toInt() == 0) continue
            val cell = cellOfOrMinusOne(starX[index], starY[index])
            if (cell < 0) continue
            next[index] = heads[cell]
            heads[cell] = index
        }
    }

    fun hitGalaxy(
        x: Float,
        y: Float,
    ): Int {
        var best = -1
        var bestDistance2 = Float.POSITIVE_INFINITY
        for (index in 0 until galaxyCount) {
            val dx = galaxyX[index] - x
            val dy = galaxyY[index] - y
            val distance2 = dx * dx + dy * dy
            val radius = galaxyRadius[index]
            if (distance2 <= radius * radius && distance2 < bestDistance2) {
                best = index
                bestDistance2 = distance2
            }
        }
        return best
    }

    /** Only an unambiguous nucleus actually inside the reticle can enter on zoom. */
    fun alignedGalaxy(tolerancePx: Float): Int {
        var candidate = -1
        for (i in 0 until galaxyCount) {
            if (galaxyVisible[i].toInt() == 0) continue
            val x = galaxyX[i] - width * .5f
            val y = galaxyY[i] - height * .5f
            if (x * x + y * y > tolerancePx * tolerancePx) continue
            if (candidate >= 0) return -1
            candidate = i
        }
        return candidate
    }

    // Checked only on a tap. Edge-on projections can place different memories at one pixel.
    fun overlappingStars(index: Int, tolerancePx: Float): List<Int> {
        if (index !in 0 until starCount) return emptyList()
        return (0 until starCount).filter { other ->
            val x = starX[other] - starX[index]
            val y = starY[other] - starY[index]
            starVisible[other].toInt() != 0 && x * x + y * y <= tolerancePx * tolerancePx
        }
    }

    fun nearestGalaxy(
        x: Float,
        y: Float,
    ): Int {
        var best = -1
        var bestDistance2 = Float.POSITIVE_INFINITY
        for (index in 0 until galaxyCount) {
            val dx = galaxyX[index] - x
            val dy = galaxyY[index] - y
            val distance2 = dx * dx + dy * dy
            if (
                distance2 < bestDistance2 ||
                (distance2 == bestDistance2 && (best < 0 || index < best))
            ) {
                best = index
                bestDistance2 = distance2
            }
        }
        return best
    }

    fun hitStar(
        x: Float,
        y: Float,
    ): Int {
        if (columns == 0 || rows == 0) return -1
        val baseX = floor(x / cellSize).toInt().coerceIn(0, columns - 1)
        val baseY = floor(y / cellSize).toInt().coerceIn(0, rows - 1)
        var best = -1
        var bestDistance2 = Float.POSITIVE_INFINITY

        for (cellY in (baseY - 1).coerceAtLeast(0)..(baseY + 1).coerceAtMost(rows - 1)) {
            for (cellX in (baseX - 1).coerceAtLeast(0)..(baseX + 1).coerceAtMost(columns - 1)) {
                var index = heads[cellY * columns + cellX]
                while (index >= 0) {
                    val dx = starX[index] - x
                    val dy = starY[index] - y
                    val distance2 = dx * dx + dy * dy
                    val radius = starRadius[index]
                    if (
                        distance2 <= radius * radius &&
                        (distance2 < bestDistance2 ||
                            (distance2 == bestDistance2 && (best < 0 || index < best)))
                    ) {
                        best = index
                        bestDistance2 = distance2
                    }
                    index = next[index]
                }
            }
        }
        return best
    }

    internal fun legacyHitRadius(starRadius: Float): Float = max(18f, starRadius * 2.2f)

    private fun configure(
        width: Float,
        height: Float,
        cellSizePx: Float,
        starCapacity: Int,
        galaxyCapacity: Int,
    ) {
        this.width = width
        this.height = height
        cellSize = cellSizePx
        val nextColumns = max(1, kotlin.math.ceil(width / cellSizePx).toInt())
        val nextRows = max(1, kotlin.math.ceil(height / cellSizePx).toInt())
        if (nextColumns != columns || nextRows != rows) {
            columns = nextColumns
            rows = nextRows
            heads = IntArray(columns * rows) { -1 }
        }
        if (next.size != starCapacity) {
            next = IntArray(starCapacity) { -1 }
            starX = FloatArray(starCapacity)
            starY = FloatArray(starCapacity)
            starRadius = FloatArray(starCapacity)
        }
        if (galaxyX.size != galaxyCapacity) {
            galaxyX = FloatArray(galaxyCapacity)
            galaxyY = FloatArray(galaxyCapacity)
            galaxyRadius = FloatArray(galaxyCapacity)
        }
    }

    private fun cellOfOrMinusOne(
        x: Float,
        y: Float,
    ): Int {
        if (x < 0f || y < 0f || x > width || y > height) return -1
        val cellX = floor(x / cellSize).toInt().coerceIn(0, columns - 1)
        val cellY = floor(y / cellSize).toInt().coerceIn(0, rows - 1)
        return cellY * columns + cellX
    }
}

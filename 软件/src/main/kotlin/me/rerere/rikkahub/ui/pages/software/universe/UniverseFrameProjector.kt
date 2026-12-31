package me.rerere.rikkahub.ui.pages.software.universe

internal class UniverseFrameProjector(
    scene: Scene,
    private val hitIndex: HitIndex,
    private val passage: GalaxyPassage? = null,
) {
    private val projection =
        ProjectionBuffer(
            starCapacity = scene.starWorldX.size,
            galaxyCapacity = scene.galaxyWorldX.size,
            dustCapacity = scene.dustWorldX.size,
        )

    fun project(
        scene: Scene,
        width: Float,
        height: Float,
        cellSizePx: Float,
        yaw: Float,
        pitch: Float,
        zoom: Float,
        targetX: Float,
        targetY: Float,
        targetZ: Float,
        shiftX: Float = 0f,
        shiftY: Float = 0f,
        phenomenaStarIndices: IntArray = NO_PHENOMENON_STAR_INDICES,
    ): ProjectionBuffer {
        UniverseProjection.project(
            scene = scene,
            width = width,
            height = height,
            yaw = yaw,
            pitch = pitch,
            zoom = zoom,
            targetX = targetX,
            targetY = targetY,
            targetZ = targetZ,
            out = projection,
            shiftX = shiftX, shiftY = shiftY,
            galaxiesOnly = scene.mode == UniverseSceneMode.OVERVIEW && passage == null,
            phenomenaStarIndices = phenomenaStarIndices,
        )
        passage?.project(scene, width, height, projection)
        hitIndex.rebuild(
            width = width,
            height = height,
            cellSizePx = cellSizePx,
            projection = projection,
            shiftX = shiftX, shiftY = shiftY,
            allowStars = scene.mode == UniverseSceneMode.FOCUSED,
            minimumStarRadius = if (scene.localDisc) cellSizePx * .5f else 18f,
        )
        return projection
    }
}
